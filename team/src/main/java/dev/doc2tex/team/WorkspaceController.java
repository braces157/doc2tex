package dev.doc2tex.team;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/workspaces")
public class WorkspaceController {
    public record Workspace(UUID id, String name, String role) {}
    public record CreateWorkspace(@NotBlank @Size(max = 100) @Pattern(regexp = "[^\\p{Cc}]*") String name) {}
    public record AddMember(
            @NotBlank @Email @Size(max = 254) @Pattern(regexp = "\\p{Graph}+") String email,
            @NotBlank @Pattern(regexp = "REVIEWER|SUBMITTER") String role) {
        public AddMember {
            if (email != null) email = email.strip().toLowerCase(Locale.ROOT);
        }
    }

    private final JdbcClient db;
    private final WorkspaceAccess access;

    WorkspaceController(JdbcClient db, WorkspaceAccess access) {
        this.db = db;
        this.access = access;
    }

    @PostMapping
    @Transactional
    public Workspace create(@Valid @RequestBody CreateWorkspace input) {
        var workspace = new Workspace(UUID.randomUUID(), input.name().strip(), "OWNER");
        db.sql("INSERT INTO workspace (id, name) VALUES (?, ?)").params(workspace.id(), workspace.name()).update();
        db.sql("INSERT INTO workspace_member (workspace_id, user_id, role) VALUES (?, ?, ?)")
                .params(workspace.id(), WorkspaceAccess.userId(), workspace.role()).update();
        return workspace;
    }

    @GetMapping
    public List<Workspace> list() {
        return db.sql("""
                SELECT w.id, w.name, m.role
                FROM workspace w JOIN workspace_member m ON m.workspace_id = w.id
                WHERE m.user_id = ? ORDER BY w.created_at, w.id
                """).param(WorkspaceAccess.userId()).query(Workspace.class).list();
    }

    @GetMapping("/{workspaceId}/members")
    public List<Member> members(@PathVariable UUID workspaceId) {
        access.require(workspaceId);
        return db.sql("""
                SELECT u.id, u.name, u.email, m.role
                FROM workspace_member m JOIN team_user u ON u.id = m.user_id
                WHERE m.workspace_id = ? ORDER BY m.created_at, u.id
                """).param(workspaceId).query(Member.class).list();
    }

    @PostMapping("/{workspaceId}/members")
    public Member add(@PathVariable UUID workspaceId, @Valid @RequestBody AddMember input) {
        access.requireOwner(workspaceId);
        return db.sql("""
                WITH added AS (
                    INSERT INTO workspace_member (workspace_id, user_id, role)
                    SELECT ?, id, ? FROM team_user WHERE email = ?
                    ON CONFLICT DO NOTHING RETURNING user_id, role
                )
                SELECT u.id, u.name, u.email, a.role FROM added a JOIN team_user u ON u.id = a.user_id
                """).params(workspaceId, input.role(), input.email()).query(Member.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "Unable to add this member"));
    }

    @DeleteMapping("/{workspaceId}/members/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(@PathVariable UUID workspaceId, @PathVariable UUID userId) {
        access.requireOwner(workspaceId);
        int removed = db.sql("""
                DELETE FROM workspace_member WHERE workspace_id = ? AND user_id = ? AND role <> 'OWNER'
                """).params(workspaceId, userId).update();
        if (removed == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Unable to remove this member");
        }
    }
}
