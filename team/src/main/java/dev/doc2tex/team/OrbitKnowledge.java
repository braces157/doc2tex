package dev.doc2tex.team;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.io.IOException;
import java.time.OffsetDateTime;
import org.springframework.http.ResponseEntity;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/workspaces/{workspaceId}/projects/{projectId}")
class OrbitKnowledge {
    private final ProjectAccess access;
    private final JdbcClient db;

    OrbitKnowledge(ProjectAccess access, JdbcClient db) {
        this.access = access;
        this.db = db;
    }

    record Item(UUID id, String kind, String title, String author, OffsetDateTime updatedAt, String excerpt) {}
    record Page(List<Item> items, boolean more) {}
    record Note(UUID id, String title, String body, long revision, String author, OffsetDateTime updatedAt) {}
    record Draft(@NotBlank @Size(max = 160) @Pattern(regexp = "[^\\p{Cc}]+") String title,
                 @NotBlank @Size(max = 50000) @Pattern(regexp = "[^\\x00]+") String body,
                 @PositiveOrZero Long revision) {}
    record Revision(@NotNull @PositiveOrZero Long revision) {}
    record Id(UUID id) {}
    record LinkedTask(UUID id, String title, String status) {}

    @GetMapping("/knowledge/{kind:note|file}/{id}/tasks")
    List<LinkedTask> links(@PathVariable UUID workspaceId, @PathVariable UUID projectId,
                           @PathVariable String kind, @PathVariable UUID id) {
        access.require(workspaceId, projectId);
        return db.sql("""
                SELECT id, title, status FROM orbit_task
                WHERE project_id=? AND strpos(description,?)>0 ORDER BY created_at DESC LIMIT 50
                """).params(projectId, "[" + kind + ":" + id + "]").query(LinkedTask.class).list();
    }

    @GetMapping("/knowledge/{kind:note|file}/{id}/text.docx")
    ResponseEntity<byte[]> word(@PathVariable UUID workspaceId, @PathVariable UUID projectId,
                                @PathVariable String kind, @PathVariable UUID id) throws IOException {
        access.require(workspaceId, projectId);
        String body = db.sql(kind.equals("note")
                        ? "SELECT body FROM orbit_note WHERE project_id=? AND id=?"
                        : "SELECT body FROM orbit_file WHERE project_id=? AND id=?")
                .params(projectId, id).query(String.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Document not found."));
        return ResponseEntity.ok().header("Content-Disposition", "attachment; filename=text.docx")
                .header("Content-Type", "application/vnd.openxmlformats-officedocument.wordprocessingml.document")
                .body(ProjectDocuments.word(body));
    }

    @GetMapping("/knowledge")
    Page library(@PathVariable UUID workspaceId, @PathVariable UUID projectId,
                 @RequestParam(defaultValue = "") String query, @RequestParam(defaultValue = "0") int page) {
        access.require(workspaceId, projectId);
        if (query.length() > 160 || query.contains("\0") || page < 0 || page > 1000000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Check the search and page number.");
        }
        var items = db.sql("""
                WITH library AS (
                  SELECT id, 'note' AS kind, title, author_id, updated_at, body
                  FROM orbit_note WHERE project_id = :project
                  UNION ALL
                  SELECT id, 'file', filename, author_id, created_at, body
                  FROM orbit_file WHERE project_id = :project
                )
                SELECT l.id, kind, title, u.name AS author, updated_at,
                    substr(body, greatest(1, strpos(lower(body),lower(:query)) - 30), 110) AS excerpt
                FROM library l JOIN team_user u ON u.id=l.author_id
                WHERE :query = '' OR strpos(lower(title),lower(:query)) > 0 OR strpos(lower(body),lower(:query)) > 0
                ORDER BY updated_at DESC, l.id LIMIT 21 OFFSET :offset
                """).param("project", projectId).param("query", query.strip()).param("offset", page * 20)
                .query(Item.class).list();
        return new Page(items.stream().limit(20).toList(), items.size() > 20);
    }

    @GetMapping("/notes/{id}")
    Note read(@PathVariable UUID workspaceId, @PathVariable UUID projectId, @PathVariable UUID id) {
        access.require(workspaceId, projectId);
        return db.sql("""
                SELECT n.id, title, body, revision, u.name AS author, updated_at
                FROM orbit_note n JOIN team_user u ON u.id=n.author_id WHERE project_id=? AND n.id=?
                """).params(projectId, id).query(Note.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Note not found."));
    }

    @PostMapping("/notes")
    @Transactional
    Id create(@PathVariable UUID workspaceId, @PathVariable UUID projectId, @Valid @RequestBody Draft draft) {
        Member actor = access.require(workspaceId, projectId);
        UUID id = UUID.randomUUID();
        db.sql("INSERT INTO orbit_note (id,project_id,title,body,author_id) VALUES (?,?,?,?,?)")
                .params(id, projectId, draft.title().strip(), draft.body(), actor.id()).update();
        access.activity(projectId, actor.id(), "NOTE_CREATED", "Created " + draft.title().strip());
        return new Id(id);
    }

    @PutMapping("/notes/{id}")
    @Transactional
    Id edit(@PathVariable UUID workspaceId, @PathVariable UUID projectId, @PathVariable UUID id,
            @Valid @RequestBody Draft draft) {
        Member actor = access.require(workspaceId, projectId);
        if (draft.revision() == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Include the revision.");
        checkChanged(db.sql("""
                UPDATE orbit_note SET title=?, body=?, revision=revision+1, updated_at=now()
                WHERE project_id=? AND id=? AND revision=?
                """).params(draft.title().strip(), draft.body(), projectId, id, draft.revision()).update());
        access.activity(projectId, actor.id(), "NOTE_UPDATED", "Edited " + draft.title().strip());
        return new Id(id);
    }

    @DeleteMapping("/notes/{id}")
    @Transactional
    Id delete(@PathVariable UUID workspaceId, @PathVariable UUID projectId, @PathVariable UUID id,
              @Valid @RequestBody Revision expected) {
        Member actor = access.require(workspaceId, projectId);
        checkChanged(db.sql("DELETE FROM orbit_note WHERE project_id=? AND id=? AND revision=?")
                .params(projectId, id, expected.revision()).update());
        access.activity(projectId, actor.id(), "NOTE_DELETED", "Deleted a note");
        return new Id(id);
    }

    private static void checkChanged(int changes) {
        if (changes == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "This note changed or was deleted. Copy your edits before reopening it.");
        }
    }
}
