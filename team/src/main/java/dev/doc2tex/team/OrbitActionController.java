package dev.doc2tex.team;

import static dev.doc2tex.team.OrbitActionPlanner.*;
import static dev.doc2tex.team.OrbitActionReview.*;
import static dev.doc2tex.team.ProjectController.invalid;

import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

@RestController
@RequestMapping("/api/workspaces/{workspaceId}/projects/{projectId}/actions")
class OrbitActionController {
    record Request(@NotNull Kind kind, @Size(max = 100000) @Pattern(regexp = "[^\\x00]*") String text,
                   @Pattern(regexp = "note|file") String sourceKind, UUID sourceId, Boolean local) {}
    record Source(String kind, UUID id, String title, long revision) {}
    record Preview(String review, Kind kind, String mode, Source source, List<Item> items,
                   List<String> warnings, String draft, List<String> decisions) {}
    record Selection(@NotNull @Min(0) Integer index,
                     @NotBlank @Size(max = 200) @Pattern(regexp = "[^\\p{Cc}]+") String title,
                     LocalDate dueDate, UUID assigneeId) {}
    record Apply(@NotBlank @Size(max = 180000) String review,
                 @NotEmpty @Size(max = LIMIT) List<@Valid @NotNull Selection> selected) {}
    record Result(List<UUID> taskIds) {}
    private record Document(String title, String body, long revision) {}
    private record Project(LocalDate endDate, long revision) {}
    private record Receipt(byte[] selectionHash, String taskIds) {}

    private final ProjectAccess access;
    private final JdbcClient db;
    private final JsonMapper json;
    private final OrbitActionReview reviews;
    private final OrbitAssistantModel model;

    OrbitActionController(ProjectAccess access, JdbcClient db, JsonMapper json, OrbitActionReview reviews,
                          @Value("${team.ollama.enabled:false}") boolean enabled,
                          @Value("${team.ollama.base-url:http://127.0.0.1:11434}") String origin,
                          @Value("${team.ollama.assistant-model:${team.ollama.model:qwen2.5:3b}}") String model) {
        this.access = access;
        this.db = db;
        this.json = json;
        this.reviews = reviews;
        this.model = enabled ? new OrbitAssistantModel(origin, model) : null;
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    Map<String, String> malformedRequest() {
        return Map.of("message", "Check the action type, identifiers and dates.");
    }

    @PostMapping("/preview")
    Preview preview(@PathVariable UUID workspaceId, @PathVariable UUID projectId, @Valid @RequestBody Request request) {
        Member actor = access.require(workspaceId, projectId);
        String text = Objects.requireNonNullElse(request.text, "").strip();
        Source source = new Source("paste", null, "Pasted text", 0);
        if (request.sourceKind != null || request.sourceId != null) {
            if (request.sourceKind == null || request.sourceId == null || !text.isBlank() || request.kind == Kind.RESCHEDULE) {
                throw invalid("Choose one note or file, or paste text.");
            }
            var doc = db.sql(request.sourceKind.equals("note")
                    ? "SELECT title,body,revision FROM orbit_note WHERE project_id=? AND id=?"
                    : "SELECT filename AS title,body,0 AS revision FROM orbit_file WHERE project_id=? AND id=?")
                    .params(projectId, request.sourceId).query(Document.class).optional().orElseThrow(() ->
                            new ResponseStatusException(HttpStatus.NOT_FOUND, "Source not found in this project."));
            source = new Source(request.sourceKind, request.sourceId, doc.title, doc.revision);
            text = doc.body;
        }
        if (text.isBlank()) throw invalid("No readable text. Paste the relevant text instead.");
        var project = db.sql("SELECT end_date,revision FROM orbit_project WHERE id=?")
                .param(projectId).query(Project.class).single();
        var people = db.sql("""
                SELECT u.id,u.name FROM workspace_member m JOIN team_user u ON u.id=m.user_id WHERE m.workspace_id=?
                """).param(workspaceId).query(Person.class).list();
        var planner = new OrbitActionPlanner(people, project.endDate);
        Plan plan;
        String mode = "rules";
        if (request.kind == Kind.RESCHEDULE) {
            if (text.length() > 500) throw invalid("Describe the schedule change in 500 characters or fewer.");
            var tasks = db.sql("""
                    SELECT id,title,'' AS description,assignee_id,due_date,status,milestone,depends_on,repeat_days,revision
                    FROM orbit_task WHERE project_id=? AND status<>'DONE' ORDER BY due_date NULLS LAST,id
                    """).param(projectId).query(OrbitWorkController.Task.class).list();
            plan = planner.reschedule(text, tasks);
            source = new Source("task", null, "Project tasks", project.revision);
        } else {
            var lines = Arrays.stream(text.split("\\R|(?<=[.!?])\\s+(?=[\\p{Lu}])"))
                    .map(String::strip).filter(s -> !s.isBlank()).distinct().toList();
            Set<String> suggestions = Set.of();
            if (Boolean.TRUE.equals(request.local)) {
                suggestions = suggest(request.kind, lines);
                mode = model == null ? "disabled" : suggestions.isEmpty() ? "fallback" : "local";
            }
            plan = planner.extract(request.kind, lines, suggestions);
        }
        var evidence = plan.items().stream().map(i -> new Evidence(i.taskId(), i.revision(), i.evidence())).toList();
        String review = reviews.sign(new Snapshot(UUID.randomUUID(), actor.id(), projectId, project.revision,
                Instant.now().plusSeconds(1800).getEpochSecond(), request.kind, source, evidence));
        return new Preview(review, request.kind, mode, source, plan.items(), plan.warnings(), plan.draft(), plan.decisions());
    }

    private Set<String> suggest(Kind kind, List<String> lines) {
        if (model == null) return Set.of();
        var excerpts = lines.stream().filter(s -> s.length() <= 600).limit(6)
                .map(line -> new OrbitSearch.Source("excerpt", null, "Passage", line)).toList();
        if (excerpts.isEmpty()) return Set.of();
        String question = kind == Kind.MEETING ? "Which passages record a specific commitment from this meeting?"
                : "Which passages state a contractual obligation or deadline?";
        try {
            var claims = model.summarize(question + " Copy each entire matching passage verbatim as text.", excerpts);
            var matches = new HashSet<String>();
            for (var claim : claims) {
                String line = excerpts.get(claim.source() - 1).snippet();
                if (!line.equals(claim.text())) return Set.of();
                matches.add(line);
            }
            return matches;
        } catch (IOException | JacksonException e) {
            return Set.of();
        }
    }

    @Transactional
    @PostMapping("/apply")
    Result apply(@PathVariable UUID workspaceId, @PathVariable UUID projectId, @Valid @RequestBody Apply input) {
        Member actor = access.require(workspaceId, projectId);
        Snapshot review = reviews.verify(input.review);
        if (!actor.id().equals(review.actorId()) || !projectId.equals(review.projectId())) throw stale();
        long revision = db.sql("SELECT revision FROM orbit_project WHERE workspace_id=? AND id=? FOR NO KEY UPDATE")
                .params(workspaceId, projectId).query(Long.class).optional().orElseThrow(OrbitActionController::stale);
        lockMember(workspaceId, actor.id());
        byte[] hash = reviews.fingerprint(input.selected);
        var saved = db.sql("""
                SELECT selection_hash,task_ids::text AS task_ids FROM orbit_action_receipt
                WHERE id=? AND project_id=? AND actor_id=?
                """).params(review.id(), projectId, actor.id()).query(Receipt.class).optional();
        if (saved.isPresent()) {
            if (!Arrays.equals(saved.get().selectionHash, hash)) throw stale();
            return new Result(List.of(json.readValue(saved.get().taskIds, UUID[].class)));
        }
        if (revision != review.projectRevision() || Instant.now().getEpochSecond() >= review.expiresAt()) throw stale();
        var source = review.source();
        if (source.id != null) {
            db.sql(source.kind.equals("note")
                    ? "SELECT revision FROM orbit_note WHERE project_id=? AND id=? FOR SHARE"
                    : "SELECT 0 FROM orbit_file WHERE project_id=? AND id=? FOR SHARE")
                    .params(projectId, source.id).query(Long.class).optional()
                    .filter(current -> current == source.revision).orElseThrow(OrbitActionController::stale);
        }
        var seen = new HashSet<Integer>();
        var ids = new ArrayList<UUID>();
        for (var selection : input.selected) {
            if (!seen.add(selection.index) || selection.index >= review.evidence().size()) {
                throw invalid("Select each proposal at most once.");
            }
            OrbitWorkController.checkDate(selection.dueDate);
            if (selection.assigneeId != null) lockMember(workspaceId, selection.assigneeId);
            var evidence = review.evidence().get(selection.index);
            if (review.kind() == Kind.RESCHEDULE) {
                int updated = db.sql("""
                        UPDATE orbit_task SET due_date=due_date+7,revision=revision+1
                        WHERE project_id=? AND id=? AND revision=? AND status<>'DONE'
                            AND assignee_id=? AND due_date+7=? AND title=?
                        """).params(projectId, evidence.taskId(), evidence.revision(), selection.assigneeId,
                        selection.dueDate, selection.title).update();
                if (updated != 1) throw stale();
                access.activity(projectId, actor.id(), "TASK_UPDATED", "Moved " + selection.title + " to " + selection.dueDate);
                ids.add(evidence.taskId());
            } else {
                UUID id = UUID.randomUUID();
                String description = evidence.passage().replaceAll("\\[(note|file|form):", "［$1:");
                if (source.id != null) description += "\n[" + source.kind + ":" + source.id + "]";
                db.sql("INSERT INTO orbit_task(id,project_id,title,description,assignee_id,due_date) VALUES (?,?,?,?,?,?)")
                        .params(id, projectId, selection.title.strip(), description, selection.assigneeId, selection.dueDate).update();
                access.activity(projectId, actor.id(), "TASK_CREATED", "Created " + selection.title.strip());
                ids.add(id);
            }
        }
        db.sql("""
                INSERT INTO orbit_action_receipt(id,project_id,actor_id,selection_hash,task_ids) VALUES (?,?,?,?,CAST(? AS jsonb))
                """).params(review.id(), projectId, actor.id(), hash, json.writeValueAsString(ids)).update();
        return new Result(ids);
    }

    private void lockMember(UUID workspaceId, UUID userId) {
        db.sql("SELECT user_id FROM workspace_member WHERE workspace_id=? AND user_id=? FOR KEY SHARE")
                .params(workspaceId, userId).query(UUID.class).optional().orElseThrow(OrbitActionController::stale);
    }

    static ResponseStatusException stale() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "This review expired or changed. Preview the actions again.");
    }
}
