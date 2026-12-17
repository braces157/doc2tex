package dev.doc2tex.team;

import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class ProjectAccess {
    private final WorkspaceAccess access;
    private final JdbcClient db;

    ProjectAccess(WorkspaceAccess access, JdbcClient db) {
        this.access = access;
        this.db = db;
    }

    public Member require(UUID workspaceId, UUID projectId) {
        Member member = access.require(workspaceId);
        boolean exists = db.sql("SELECT EXISTS(SELECT 1 FROM orbit_project WHERE workspace_id = ? AND id = ?)")
                .params(workspaceId, projectId).query(Boolean.class).single();
        if (!exists) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Project not found in this workspace.");
        return member;
    }

    public void activity(UUID projectId, UUID actorId, String kind, String description) {
        db.sql("INSERT INTO orbit_activity(project_id,actor_id,kind,description) VALUES (?,?,?,?)")
                .params(projectId, actorId, kind, description).update();
    }

    void checkAssignee(UUID workspaceId, UUID userId) {
        if (userId == null) return;
        boolean exists = db.sql("SELECT EXISTS(SELECT 1 FROM workspace_member WHERE workspace_id=? AND user_id=?)")
                .params(workspaceId, userId).query(Boolean.class).single();
        if (!exists) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a current workspace member.");
    }
}
