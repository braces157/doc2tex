package dev.doc2tex;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.annotation.Lazy;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Lazy
@Repository
class InboxStore {
    enum Status { NEW, IN_PROGRESS, DONE }
    enum Filter {
        ALL("TRUE"),
        OPEN("status <> 'DONE'"),
        OVERDUE("status <> 'DONE' AND due_date < :today"),
        DUE_SOON("status <> 'DONE' AND due_date BETWEEN :today AND :lastDay"),
        DONE("status = 'DONE'");

        final String condition;
        Filter(String condition) { this.condition = condition; }
    }

    record Entry(String id, String filename, String title, long size, Instant createdAt, Instant updatedAt,
                 Status status, LocalDate dueDate, String notes, long revision, String snippet, boolean hasText) {}
    record Upload(Entry item, boolean duplicate) {}
    record Counts(long all, long open, long overdue, long dueSoon, long done) {}
    record Page(List<Entry> items, long total, Counts counts, LocalDate today) {}
    record Original(String filename, byte[] bytes) {}
    record Deadline(String id, String title, LocalDate date, Instant updatedAt, long revision) {}
    record Edit(@NotBlank @Size(max = 160) String title, @NotNull @Size(max = 2000) String notes,
                @NotNull Status status, LocalDate dueDate, @NotNull @PositiveOrZero Long revision) {}

    private static final String SELECT = """
            SELECT id, filename, title, byte_size, created_at, updated_at, status, due_date, notes, revision,
                   CHAR_LENGTH(body) > 0 AS has_text,
                   CASE
                     WHEN :q = '' THEN LEFT(body, 240)
                     WHEN LOCATE(:q, LOWER(body)) > 0 THEN SUBSTRING(body, GREATEST(1, LOCATE(:q, LOWER(body)) - 40), 240)
                     WHEN LOCATE(:q, LOWER(notes)) > 0 THEN SUBSTRING(notes, GREATEST(1, LOCATE(:q, LOWER(notes)) - 40), 240)
                     WHEN LOCATE(:q, LOWER(title)) > 0 THEN title
                     ELSE filename
                   END AS snippet
            FROM inbox
            """;
    private static final String SEARCH = """
            AND (:q = '' OR LOCATE(:q, LOWER(filename)) > 0 OR LOCATE(:q, LOWER(title)) > 0
                         OR LOCATE(:q, LOWER(notes)) > 0 OR LOCATE(:q, LOWER(body)) > 0)
            """;
    private final JdbcClient jdbc;

    InboxStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
        jdbc.sql("""
                CREATE TABLE IF NOT EXISTS inbox (
                    id VARCHAR(36) PRIMARY KEY, sha256 CHAR(64) UNIQUE NOT NULL,
                    filename VARCHAR(160) NOT NULL, title VARCHAR(160) NOT NULL,
                    byte_size BIGINT NOT NULL, original BLOB NOT NULL, body CLOB NOT NULL,
                    created_at TIMESTAMP WITH TIME ZONE NOT NULL, updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
                    status VARCHAR(16) NOT NULL DEFAULT 'NEW', due_date DATE, notes VARCHAR(2000) NOT NULL DEFAULT '',
                    revision BIGINT NOT NULL DEFAULT 0
                )
                """).update();
    }

    @Transactional
    Upload add(InboxReader.Document document) {
        String id = UUID.randomUUID().toString();
        try {
            jdbc.sql("""
                    INSERT INTO inbox(id, sha256, filename, title, byte_size, original, body, created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                    """).params(id, document.sha256(), document.filename(), document.title(), document.bytes().length,
                            document.bytes(), document.text()).update();
        } catch (DuplicateKeyException duplicate) {
            Entry existing = jdbc.sql(SELECT + " WHERE sha256 = :hash").param("q", "")
                    .param("hash", document.sha256()).query(InboxStore::entry).optional().orElseThrow(() -> duplicate);
            return new Upload(existing, true);
        }
        return new Upload(get(id), false);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    Page list(String query, Filter filter, int page, int size) {
        LocalDate today = LocalDate.now();
        var params = Map.of("q", query.toLowerCase(Locale.ROOT), "today", today, "lastDay", today.plusDays(6));
        String match = filter.condition + " " + SEARCH;
        var totals = jdbc.sql("""
                SELECT COUNT(*), COUNT(*) FILTER (WHERE %s), COUNT(*) FILTER (WHERE %s),
                       COUNT(*) FILTER (WHERE %s), COUNT(*) FILTER (WHERE %s), COUNT(*) FILTER (WHERE %s)
                FROM inbox
                """.formatted(Filter.OPEN.condition, Filter.OVERDUE.condition, Filter.DUE_SOON.condition,
                        Filter.DONE.condition, match)).params(params).query((rs, row) ->
                new Totals(new Counts(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getLong(5)),
                        rs.getLong(6))).single();
        List<Entry> items = jdbc.sql(SELECT + " WHERE " + match + """
                ORDER BY (status = 'DONE'), due_date ASC NULLS LAST, created_at DESC, id
                LIMIT :size OFFSET :offset
                """).params(params).param("size", size).param("offset", (long) page * size)
                .query(InboxStore::entry).list();
        return new Page(items, totals.total(), totals.counts(), today);
    }

    private record Totals(Counts counts, long total) {}

    List<Deadline> deadlines() {
        var dates = jdbc.sql("""
                SELECT id, title, due_date, updated_at, revision
                FROM inbox WHERE status <> 'DONE' AND due_date IS NOT NULL
                ORDER BY due_date, id LIMIT 5001
                """).query((rs, row) -> new Deadline(rs.getString("id"), rs.getString("title"),
                rs.getObject("due_date", LocalDate.class), rs.getObject("updated_at", Instant.class),
                rs.getLong("revision"))).list();
        if (dates.size() > 5000) {
            throw new ApiException(HttpStatus.CONFLICT, "The calendar can contain up to 5,000 open deadlines.");
        }
        return dates;
    }

    @Transactional
    Entry update(String id, Edit edit) {
        if (edit.dueDate() != null && (edit.dueDate().getYear() < 1 || edit.dueDate().getYear() > 9999)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Choose a due date with a year between 1 and 9999.");
        }
        int changed = jdbc.sql("""
                UPDATE inbox SET title = ?, notes = ?, status = ?, due_date = ?,
                                 revision = revision + 1, updated_at = CURRENT_TIMESTAMP
                WHERE id = ? AND revision = ?
                """).params(edit.title().strip(), edit.notes(), edit.status().name(), edit.dueDate(), id, edit.revision()).update();
        if (changed == 0) throw conflict(id);
        return get(id);
    }

    @Transactional
    void delete(String id, long revision) {
        int changed = jdbc.sql("DELETE FROM inbox WHERE id = ? AND revision = ?").params(id, revision).update();
        if (changed == 0) throw conflict(id);
    }

    Original original(String id) {
        return jdbc.sql("SELECT filename, original FROM inbox WHERE id = ?").param(id)
                .query((rs, row) -> new Original(rs.getString(1), rs.getBytes(2))).optional().orElseThrow(InboxStore::missing);
    }

    private Entry get(String id) {
        return jdbc.sql(SELECT + " WHERE id = :id").param("id", id).param("q", "")
                .query(InboxStore::entry).optional().orElseThrow(InboxStore::missing);
    }

    private static Entry entry(ResultSet rs, int row) throws SQLException {
        return new Entry(rs.getString("id"), rs.getString("filename"), rs.getString("title"), rs.getLong("byte_size"),
                rs.getObject("created_at", Instant.class), rs.getObject("updated_at", Instant.class),
                Status.valueOf(rs.getString("status")), rs.getObject("due_date", LocalDate.class), rs.getString("notes"),
                rs.getLong("revision"), rs.getString("snippet"), rs.getBoolean("has_text"));
    }

    private ApiException conflict(String id) {
        get(id);
        return new ApiException(HttpStatus.CONFLICT, "This document changed. Refresh the inbox and try again.");
    }

    private static ApiException missing() {
        return new ApiException(HttpStatus.NOT_FOUND, "This document could not be found.");
    }
}
