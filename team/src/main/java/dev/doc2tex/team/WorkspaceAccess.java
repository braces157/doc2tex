package dev.doc2tex.team;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class WorkspaceAccess {
    private final JdbcClient db;

    public WorkspaceAccess(JdbcClient db) {
        this.db = db;
    }

    static UUID userId() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken jwt) || !jwt.isAuthenticated()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required");
        }
        return UUID.fromString(jwt.getToken().getSubject());
    }

    public Member require(UUID workspaceId) {
        return db.sql("""
                SELECT u.id, u.name, u.email, m.role
                FROM workspace_member m JOIN team_user u ON u.id = m.user_id
                WHERE m.workspace_id = ? AND m.user_id = ?
                """).params(workspaceId, userId()).query(Member.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Workspace access denied"));
    }

    void requireOwner(UUID workspaceId) {
        if (!"OWNER".equals(require(workspaceId).role())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Workspace owner access required");
        }
    }
}
