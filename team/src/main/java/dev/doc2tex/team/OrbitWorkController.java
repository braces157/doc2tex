package dev.doc2tex.team;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/workspaces/{workspaceId}/projects/{projectId}")
public class OrbitWorkController {
    record Task(UUID id, String title, String description, UUID assigneeId, LocalDate dueDate,
                String status, boolean milestone, UUID dependsOn, int repeatDays, long revision) {}
    record TaskInput(
            @NotBlank @Size(max = 200) @Pattern(regexp = "[^\\p{Cc}]*") String title,
            @Size(max = 5000) String description, UUID assigneeId, LocalDate dueDate,
            @NotNull @Pattern(regexp = "TODO|DOING|DONE") String status,
            boolean milestone, UUID dependsOn, @Min(0) @Max(3650) int repeatDays, Long revision) {
        TaskInput {
            if (title != null) title = title.strip();
            description = description == null ? "" : description.strip();
        }

        LocalDate nextDue() {
            if (repeatDays == 0) return null;
            if (dueDate == null) throw invalid("Choose a due date for a repeating task.");
            LocalDate next = dueDate.plusDays(repeatDays);
            checkDate(next);
            return next;
        }
    }
    record Event(UUID id, String title, LocalDate eventDate, String details, long revision) {}
    record EventInput(@NotBlank @Size(max = 200) @Pattern(regexp = "[^\\p{Cc}]*") String title,
                      @NotNull LocalDate eventDate, @Size(max = 5000) String details, Long revision) {
        EventInput {
            if (title != null) title = title.strip();
            details = details == null ? "" : details.strip();
        }
    }
    record Version(@NotNull Long revision) {}
    record Saved(UUID id) {}

    private final JdbcClient db;
    private final ProjectAccess access;

    OrbitWorkController(JdbcClient db, ProjectAccess access) {
        this.db = db;
        this.access = access;
    }

    @GetMapping("/tasks")
    public List<Task> tasks(@PathVariable UUID workspaceId, @PathVariable UUID projectId) {
        access.require(workspaceId, projectId);
        return readTasks(projectId);
    }

    private List<Task> readTasks(UUID projectId) {
        return db.sql("""
                SELECT id, title, description, assignee_id, due_date, status, milestone, depends_on, repeat_days, revision
                FROM orbit_task WHERE project_id = ? ORDER BY due_date NULLS LAST, created_at, id
                """).param(projectId).query(Task.class).list();
    }

    @PostMapping("/tasks")
    @Transactional
    public Saved createTask(@PathVariable UUID workspaceId, @PathVariable UUID projectId,
                            @Valid @RequestBody TaskInput input) {
        return saveTask(workspaceId, projectId, null, input);
    }

    @PutMapping("/tasks/{id}")
    @Transactional
    public Saved updateTask(@PathVariable UUID workspaceId, @PathVariable UUID projectId,
                            @PathVariable UUID id, @Valid @RequestBody TaskInput input) {
        return saveTask(workspaceId, projectId, id, input);
    }

    private Saved saveTask(UUID workspaceId, UUID projectId, UUID existing, TaskInput input) {
        Member actor = access.require(workspaceId, projectId);
        access.checkAssignee(workspaceId, input.assigneeId());
        checkDate(input.dueDate());
        LocalDate next = input.nextDue();
        UUID id = existing == null ? UUID.randomUUID() : existing;
        Map<UUID, Task> graph = lockGraph(projectId);
        Task old = graph.get(id);
        if (existing != null && (old == null || input.revision() == null || old.revision() != input.revision())) {
            throw conflict();
        }
        checkDependency(graph, id, input.dependsOn(), input.status());
        boolean done = input.status().equals("DONE");
        boolean completing = done && (old == null || !old.status().equals("DONE"));
        if (done && !completing && next != null) throw invalid("Reopen this task before setting a repeat interval.");
        if (existing == null) {
            insertTask(projectId, actor.id(), id, input, input.status(), input.dueDate());
        } else {
            int count = db.sql("""
                    UPDATE orbit_task SET title=?, description=?, assignee_id=?, due_date=?, status=?, milestone=?,
                        depends_on=?, repeat_days=?, revision=revision+1
                    WHERE project_id=? AND id=? AND revision=?
                    """).params(input.title(), input.description(), input.assigneeId(), input.dueDate(), input.status(),
                    input.milestone(), input.dependsOn(), done ? 0 : input.repeatDays(), projectId, id, input.revision()).update();
            if (count == 0) throw conflict();
            if (!completing) access.activity(projectId, actor.id(), "TASK_UPDATED", "Updated " + input.title());
        }
        if (completing) {
            access.activity(projectId, actor.id(), "TASK_DONE", "Completed " + input.title());
            if (next != null) insertTask(projectId, actor.id(), UUID.randomUUID(), input, "TODO", next);
        }
        return new Saved(id);
    }

    private void insertTask(UUID projectId, UUID actorId, UUID id, TaskInput input, String status, LocalDate due) {
        db.sql("""
                INSERT INTO orbit_task(id,project_id,title,description,assignee_id,due_date,status,milestone,depends_on,repeat_days)
                VALUES (?,?,?,?,?,?,?,?,?,?)
                """).params(id, projectId, input.title(), input.description(), input.assigneeId(), due, status,
                input.milestone(), input.dependsOn(), status.equals("DONE") ? 0 : input.repeatDays()).update();
        access.activity(projectId, actorId, "TASK_CREATED", "Created " + input.title());
    }

    private Map<UUID, Task> lockGraph(UUID projectId) {
        db.sql("SELECT id FROM orbit_project WHERE id=? FOR NO KEY UPDATE").param(projectId).query(UUID.class).single();
        Map<UUID, Task> graph = new HashMap<>();
        for (Task task : readTasks(projectId)) graph.put(task.id(), task);
        return graph;
    }

    static void checkDependency(Map<UUID, Task> graph, UUID id, UUID parent, String status) {
        var seen = new HashSet<UUID>();
        seen.add(id);
        boolean blocked = false;
        while (parent != null) {
            if (!seen.add(parent)) throw invalid("This dependency would create a cycle.");
            Task dependency = graph.get(parent);
            if (dependency == null) throw invalid("Choose a dependency in this project.");
            if (!dependency.status().equals("DONE")) blocked = true;
            parent = dependency.dependsOn();
        }
        if (blocked && status.equals("DONE")) throw invalid("Finish the prerequisite first.");
        if (!status.equals("DONE") && graph.values().stream()
                .anyMatch(task -> id.equals(task.dependsOn()) && task.status().equals("DONE"))) {
            throw invalid("Reopen completed dependent tasks first.");
        }
    }

    @DeleteMapping("/tasks/{id}")
    @Transactional
    public Saved deleteTask(@PathVariable UUID workspaceId, @PathVariable UUID projectId, @PathVariable UUID id,
                            @Valid @RequestBody Version version) {
        Member actor = access.require(workspaceId, projectId);
        if (lockGraph(projectId).values().stream().anyMatch(task -> id.equals(task.dependsOn()))) {
            throw invalid("Remove this prerequisite from dependent tasks before deleting it.");
        }
        String title = db.sql("DELETE FROM orbit_task WHERE project_id=? AND id=? AND revision=? RETURNING title")
                .params(projectId, id, version.revision()).query(String.class).optional().orElseThrow(OrbitWorkController::conflict);
        access.activity(projectId, actor.id(), "TASK_DELETED", "Deleted " + title);
        return new Saved(id);
    }

    @GetMapping("/events")
    public List<Event> events(@PathVariable UUID workspaceId, @PathVariable UUID projectId) {
        access.require(workspaceId, projectId);
        return readEvents(projectId);
    }

    private List<Event> readEvents(UUID projectId) {
        return db.sql("""
                SELECT id, title, event_date, details, revision FROM orbit_event
                WHERE project_id=? ORDER BY event_date, created_at, id
                """).param(projectId).query(Event.class).list();
    }

    @PostMapping("/events")
    @Transactional
    public Saved createEvent(@PathVariable UUID workspaceId, @PathVariable UUID projectId,
                             @Valid @RequestBody EventInput input) {
        Member actor = access.require(workspaceId, projectId);
        checkDate(input.eventDate());
        UUID id = UUID.randomUUID();
        db.sql("INSERT INTO orbit_event(id,project_id,title,event_date,details) VALUES (?,?,?,?,?)")
                .params(id, projectId, input.title(), input.eventDate(), input.details()).update();
        access.activity(projectId, actor.id(), "EVENT_CREATED", "Scheduled " + input.title());
        return new Saved(id);
    }

    @PutMapping("/events/{id}")
    @Transactional
    public Saved updateEvent(@PathVariable UUID workspaceId, @PathVariable UUID projectId, @PathVariable UUID id,
                             @Valid @RequestBody EventInput input) {
        Member actor = access.require(workspaceId, projectId);
        checkDate(input.eventDate());
        int count = db.sql("""
                UPDATE orbit_event SET title=?, event_date=?, details=?, revision=revision+1
                WHERE project_id=? AND id=? AND revision=?
                """).params(input.title(), input.eventDate(), input.details(), projectId, id, input.revision()).update();
        if (count == 0) throw conflict();
        access.activity(projectId, actor.id(), "EVENT_UPDATED", "Updated " + input.title());
        return new Saved(id);
    }

    @DeleteMapping("/events/{id}")
    @Transactional
    public Saved deleteEvent(@PathVariable UUID workspaceId, @PathVariable UUID projectId, @PathVariable UUID id,
                             @Valid @RequestBody Version version) {
        Member actor = access.require(workspaceId, projectId);
        String title = db.sql("DELETE FROM orbit_event WHERE project_id=? AND id=? AND revision=? RETURNING title")
                .params(projectId, id, version.revision()).query(String.class).optional().orElseThrow(OrbitWorkController::conflict);
        access.activity(projectId, actor.id(), "EVENT_DELETED", "Deleted " + title);
        return new Saved(id);
    }

    @GetMapping("/calendar.ics")
    public ResponseEntity<String> calendar(@PathVariable UUID workspaceId, @PathVariable UUID projectId) {
        access.require(workspaceId, projectId);
        var entries = new ArrayList<>(readEvents(projectId));
        entries.addAll(db.sql("""
                SELECT id, 'Renewal: ' || title AS title, due_date AS event_date, category AS details, revision
                FROM orbit_cost WHERE project_id=? AND kind='SUBSCRIPTION' AND due_date IS NOT NULL
                """).param(projectId).query(Event.class).list());
        return ResponseEntity.ok().header("Content-Type", "text/calendar;charset=UTF-8")
                .header("Content-Disposition", "attachment; filename=\"orbit.ics\"")
                .body(OrbitWorkCalendar.export(readTasks(projectId), entries));
    }

    static void checkDate(LocalDate day) {
        if (day != null && (day.getYear() < 1 || day.getYear() > 9999)) throw invalid("Choose a four-digit year.");
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private static ResponseStatusException conflict() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "This item changed or was deleted. Reopen it and try again.");
    }
}
