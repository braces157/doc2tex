package dev.doc2tex.team;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/workspaces/{workspaceId}/projects/{projectId}/rules")
public class OrbitRules {
    private static final Set<String> EVENTS = Set.of("FORM_RESPONSE", "TASK_DONE", "EXPENSE_ADDED",
            "FILE_ADDED", "NOTE_CREATED", "INVOICE_LINKED");
    private final ProjectAccess access;
    private final JdbcClient db;

    OrbitRules(ProjectAccess access, JdbcClient db) {
        this.access = access;
        this.db = db;
    }

    record Rule(UUID id, String event, String action, UUID channelId, String content,
                boolean enabled, long runs, OffsetDateTime lastRun) {}
    record Draft(String event, String action, UUID channelId, String content) {}
    record Switch(Boolean enabled) {}
    record Board(List<Rule> rules, List<OrbitCollab.Channel> channels) {}

    @Transactional
    public void seed(UUID projectId) {
        insert(projectId, new Draft("FORM_RESPONSE", "TASK_CREATED", null, "Follow up on form response"));
    }

    @GetMapping
    Board list(@PathVariable UUID workspaceId, @PathVariable UUID projectId) {
        access.require(workspaceId, projectId);
        var rules = db.sql("""
                SELECT id, event, action, channel_id, content, enabled, runs, last_run
                FROM orbit_rule WHERE project_id = ? ORDER BY enabled DESC, event, id
                """).param(projectId).query(Rule.class).list();
        return new Board(rules, OrbitCollab.channels(db, projectId));
    }

    @PostMapping
    @Transactional
    OrbitCollab.Id create(@PathVariable UUID workspaceId, @PathVariable UUID projectId, @RequestBody Draft draft) {
        var actor = OrbitCollab.manager(access.require(workspaceId, projectId));
        boolean message = "MESSAGE_POSTED".equals(draft.action);
        if (draft.event == null || !EVENTS.contains(draft.event)
                || (!message && !"TASK_CREATED".equals(draft.action)) || message != (draft.channelId != null)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a trigger and matching action.");
        }
        if (message && !db.sql("SELECT EXISTS(SELECT 1 FROM orbit_channel WHERE project_id=? AND id=?)")
                .params(projectId, draft.channelId).query(Boolean.class).single()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a channel in this project.");
        }
        var id = insert(projectId, draft);
        if (id == null) throw new ResponseStatusException(HttpStatus.CONFLICT, "This rule already exists.");
        access.activity(projectId, actor.id(), "RULE_CREATED", "Created an automation");
        return new OrbitCollab.Id(id);
    }

    private UUID insert(UUID projectId, Draft draft) {
        String content = OrbitCollab.text(draft.content, 120, "Rule text");
        UUID id = UUID.randomUUID();
        int count = db.sql("""
                INSERT INTO orbit_rule(id, project_id, event, action, channel_id, content)
                VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT DO NOTHING
                """).params(id, projectId, draft.event, draft.action, draft.channelId, content).update();
        return count == 1 ? id : null;
    }

    @PutMapping("/{id}")
    @Transactional
    OrbitCollab.Id toggle(@PathVariable UUID workspaceId, @PathVariable UUID projectId, @PathVariable UUID id,
                          @RequestBody Switch update) {
        var actor = OrbitCollab.manager(access.require(workspaceId, projectId));
        if (update.enabled == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a rule state.");
        int count = db.sql("UPDATE orbit_rule SET enabled=? WHERE project_id=? AND id=?")
                .params(update.enabled, projectId, id).update();
        if (count == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Rule not found.");
        access.activity(projectId, actor.id(), "RULE_UPDATED", update.enabled ? "Resumed an automation" : "Paused an automation");
        return new OrbitCollab.Id(id);
    }

    @DeleteMapping("/{id}")
    @Transactional
    OrbitCollab.Id delete(@PathVariable UUID workspaceId, @PathVariable UUID projectId, @PathVariable UUID id) {
        var actor = OrbitCollab.manager(access.require(workspaceId, projectId));
        int count = db.sql("DELETE FROM orbit_rule WHERE project_id=? AND id=?").params(projectId, id).update();
        if (count == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Rule not found.");
        access.activity(projectId, actor.id(), "RULE_DELETED", "Removed an automation");
        return new OrbitCollab.Id(id);
    }
}
