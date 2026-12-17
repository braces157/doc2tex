package dev.doc2tex.team;

import static dev.doc2tex.team.ProjectPlan.*;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

@RestController
@RequestMapping("/api/workspaces/{workspaceId}/projects")
class ProjectController {
    private final WorkspaceAccess workspaces;
    private final ProjectAccess access;
    private final JdbcClient db;
    private final ProjectPlanner planner;
    private final JsonMapper json;
    private final OrbitRules rules;

    ProjectController(WorkspaceAccess workspaces, ProjectAccess access, JdbcClient db,
                      ProjectPlanner planner, JsonMapper json, OrbitRules rules) {
        this.workspaces = workspaces;
        this.access = access;
        this.db = db;
        this.planner = planner;
        this.json = json;
        this.rules = rules;
    }

    record Project(UUID id, String name, String goal, String budget, String currency,
                   LocalDate startDate, LocalDate endDate, long revision) {}
    record Template(UUID id, String name) {}
    record PersonalItem(UUID projectId, String project, UUID id, String title, LocalDate due, String kind) {}
    record Catalog(List<Project> projects, List<Template> templates, boolean ai) {}
    record Changes(@NotBlank @Size(max=100) String name, @NotBlank @Size(max=2000) String goal,
                   @NotNull @PositiveOrZero @Digits(integer=12,fraction=2) BigDecimal budget,
                   @NotNull LocalDate startDate, @NotNull LocalDate endDate, @NotNull Long revision) {}
    record QuickTask(@NotBlank @Size(max=180) String title, @Size(max=4000) String description,
                     LocalDate dueDate, UUID assigneeId) {}
    record Create(@NotNull UUID requestId, @Valid @NotNull ProjectPlan plan) {}

    @GetMapping("/agenda")
    List<PersonalItem> agenda(@PathVariable UUID workspaceId, @RequestParam LocalDate day) {
        Member actor = workspaces.require(workspaceId);
        return db.sql("""
                SELECT p.id AS project_id,p.name AS project,t.id,t.title,t.due_date AS due,'Task' AS kind
                FROM orbit_project p JOIN orbit_task t ON t.project_id=p.id
                WHERE p.workspace_id=:workspace AND t.assignee_id=:actor AND t.status<>'DONE'
                UNION ALL
                SELECT p.id,p.name,e.id,e.title,e.event_date,'Event' FROM orbit_project p
                    JOIN orbit_event e ON e.project_id=p.id WHERE p.workspace_id=:workspace
                    AND e.event_date BETWEEN :today AND :week
                UNION ALL
                SELECT p.id,p.name,c.id,c.title,c.due_date,'Renewal' FROM orbit_project p
                    JOIN orbit_cost c ON c.project_id=p.id WHERE p.workspace_id=:workspace
                    AND c.kind='SUBSCRIPTION' AND c.due_date<=:week
                ORDER BY due NULLS LAST,project,title LIMIT 100
                """).param("workspace",workspaceId).param("actor",actor.id()).param("today",day)
                .param("week",day.plusDays(6)).query(PersonalItem.class).list();
    }

    @GetMapping
    Catalog list(@PathVariable UUID workspaceId) {
        workspaces.require(workspaceId);
        var items = db.sql("""
                SELECT id, name, goal, CAST(budget AS text) AS budget, currency, start_date, end_date, revision
                FROM orbit_project WHERE workspace_id=? ORDER BY created_at DESC
                """).param(workspaceId).query(Project.class).list();
        var templates = db.sql("SELECT id,name FROM orbit_template WHERE workspace_id=? ORDER BY created_at DESC")
                .param(workspaceId).query(Template.class).list();
        return new Catalog(items, templates, planner.available());
    }

    @PostMapping("/preview")
    ProjectPlan preview(@PathVariable UUID workspaceId, @RequestBody @Valid ProjectPlanner.Request input) {
        workspaces.require(workspaceId);
        var people = db.sql("SELECT user_id FROM workspace_member WHERE workspace_id=? ORDER BY created_at,user_id")
                .param(workspaceId).query(UUID.class).list();
        return planner.preview(input, people);
    }

    @PostMapping("/schedule")
    List<Task> schedule(@PathVariable UUID workspaceId, @RequestBody @Valid ProjectPlan plan) {
        workspaces.require(workspaceId);
        ProjectPlanner.checkDates(plan.startDate(), plan.endDate());
        return ProjectPlanner.schedule(plan.tasks(), plan.startDate(), plan.endDate(), Boolean.TRUE.equals(plan.weekdaysOnly()));
    }

    @GetMapping("/templates/{id}")
    ProjectPlan template(@PathVariable UUID workspaceId, @PathVariable UUID id) {
        workspaces.require(workspaceId);
        String data = db.sql("SELECT plan FROM orbit_template WHERE workspace_id=? AND id=?")
                .params(workspaceId, id).query(String.class).optional().orElseThrow(() ->
                        new ResponseStatusException(HttpStatus.NOT_FOUND, "Template not found."));
        return json.readValue(data, ProjectPlan.class);
    }

    @PostMapping("/templates")
    Template save(@PathVariable UUID workspaceId, @RequestBody @Valid ProjectPlan plan) {
        var member = workspaces.require(workspaceId);
        validate(plan);
        var template = new Template(UUID.randomUUID(), plan.name().strip());
        var snapshot = new ProjectPlan(template.name(), plan.goal(), plan.currency(), plan.budget(),
                plan.startDate(), plan.endDate(), plan.tasks().stream()
                .map(t -> new Task(t.title(), t.dueDate(), null, t.milestone(), t.dependsOn())).toList(), plan.events(),
                plan.allocations(), plan.channels(), plan.formTitle(), plan.questions(), plan.followUp(),
                plan.brief(), "Workspace template", plan.weekdaysOnly());
        db.sql("INSERT INTO orbit_template(id,workspace_id,name,plan,author_id) VALUES (?,?,?,CAST(? AS jsonb),?)")
                .params(template.id(), workspaceId, template.name(), json.writeValueAsString(snapshot), member.id()).update();
        return template;
    }

    @Transactional
    @PostMapping
    Map<String,UUID> create(@PathVariable UUID workspaceId, @Valid @RequestBody Create request) {
        var member = workspaces.require(workspaceId);
        var plan = request.plan();
        var order = validate(plan);
        if (plan.followUp() && member.role().equals("SUBMITTER")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Owners and reviewers can enable automations.");
        }
        UUID id = request.requestId();
        int added = db.sql("""
                INSERT INTO orbit_project(id, workspace_id, name, goal, currency, budget, start_date, end_date, created_by)
                VALUES (?,?,?,?,?,?,?,?,?) ON CONFLICT(id) DO NOTHING
                """).params(id, workspaceId, plan.name().strip(), plan.goal().strip(), plan.currency(), plan.budget(),
                        plan.startDate(), plan.endDate(), member.id()).update();
        if (added == 0) {
            if (!db.sql("SELECT EXISTS (SELECT 1 FROM orbit_project WHERE id=? AND workspace_id=? AND created_by=?)")
                    .params(id, workspaceId, member.id()).query(Boolean.class).single()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Start a new preview and retry.");
            }
            return Map.of("id", id);
        }
        var taskIds = new HashMap<Integer, UUID>();
        for (int number : order) {
            Task task = plan.tasks().get(number - 1);
            access.checkAssignee(workspaceId, task.assigneeId());
            taskIds.put(number, UUID.randomUUID());
            db.sql("""
                    INSERT INTO orbit_task(id,project_id,title,assignee_id,due_date,milestone,depends_on) VALUES (?,?,?,?,?,?,?)
                    """).params(taskIds.get(number), id, task.title().strip(), task.assigneeId(), task.dueDate(),
                    task.milestone(), taskIds.get(task.dependsOn())).update();
        }
        for (Event event : plan.events()) {
            db.sql("INSERT INTO orbit_event(id,project_id,title,event_date) VALUES (?,?,?,?)")
                    .params(UUID.randomUUID(), id, event.title().strip(), event.date()).update();
        }
        for (Allocation cost : plan.allocations()) {
            db.sql("INSERT INTO orbit_cost(id,project_id,title,category,amount,kind) VALUES (?,?,?,?,?,'ALLOCATION')")
                    .params(UUID.randomUUID(), id, cost.category(), cost.category(), cost.amount()).update();
        }
        for (String channel : plan.channels()) {
            db.sql("INSERT INTO orbit_channel(id,project_id,name) VALUES (?,?,?) ON CONFLICT DO NOTHING")
                    .params(UUID.randomUUID(), id, channel).update();
        }
        if (!plan.brief().isBlank()) {
            db.sql("INSERT INTO orbit_note(id,project_id,title,body,author_id) VALUES (?,?,?,?,?)")
                    .params(UUID.randomUUID(), id, "Project brief", plan.brief(), member.id()).update();
        }
        if (!plan.formTitle().isBlank()) {
            db.sql("INSERT INTO orbit_form(id,project_id,title,questions) VALUES (?,?,?,CAST(? AS jsonb))")
                    .params(UUID.randomUUID(), id, plan.formTitle(), json.writeValueAsString(plan.questions())).update();
            if (plan.followUp()) rules.seed(id);
        }
        access.activity(id, member.id(), "PROJECT_CREATED", "Created " + plan.name().strip());
        return Map.of("id", id);
    }

    private static List<Integer> validate(ProjectPlan plan) {
        ProjectPlanner.checkDates(plan.startDate(), plan.endDate());
        if (Invoice.currencyCode(plan.currency()) == null) throw invalid("Enter a valid currency code.");
        if (!plan.formTitle().isBlank() && plan.questions().isEmpty()) throw invalid("Add a question or remove the form.");
        if (plan.allocations().stream().map(Allocation::amount).reduce(BigDecimal.ZERO, BigDecimal::add).compareTo(plan.budget()) > 0) {
            throw invalid("The allocations exceed the project budget.");
        }
        return ProjectPlan.prerequisiteOrder(plan.tasks());
    }

    static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    @Transactional
    @PutMapping("/{projectId}")
    Map<String,UUID> edit(@PathVariable UUID workspaceId, @PathVariable UUID projectId, @Valid @RequestBody Changes changes) {
        Member actor = access.require(workspaceId, projectId);
        ProjectPlanner.checkDates(changes.startDate(), changes.endDate());
        int updated = db.sql("""
                UPDATE orbit_project SET name=?,goal=?,budget=?,start_date=?,end_date=?,revision=revision+1
                WHERE id=? AND workspace_id=? AND revision=? AND (created_by=? OR ?='OWNER')
                """).params(changes.name().strip(), changes.goal().strip(), changes.budget(), changes.startDate(),
                        changes.endDate(), projectId, workspaceId, changes.revision(), actor.id(), actor.role()).update();
        if (updated == 0) throw new ResponseStatusException(HttpStatus.CONFLICT,
                "Only the project creator or owner can edit the latest version. Refresh and try again.");
        access.activity(projectId, actor.id(), "PROJECT_UPDATED", "Updated project details");
        return Map.of("id", projectId);
    }

    @Transactional
    @PostMapping("/{projectId}/tasks/quick")
    Map<String,UUID> quick(@PathVariable UUID workspaceId, @PathVariable UUID projectId, @Valid @RequestBody QuickTask input) {
        var actor = access.require(workspaceId, projectId);
        access.checkAssignee(workspaceId, input.assigneeId());
        UUID id = UUID.randomUUID();
        db.sql("INSERT INTO orbit_task(id,project_id,title,description,due_date,assignee_id) VALUES (?,?,?,?,?,?)")
                .params(id, projectId, input.title().strip(), input.description() == null ? "" : input.description(),
                        input.dueDate(), input.assigneeId()).update();
        access.activity(projectId, actor.id(), "TASK_CREATED", "Added task “" + input.title().strip() + "”");
        return Map.of("id", id);
    }
}
