package dev.doc2tex.team;

import static dev.doc2tex.team.Invoice.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Repository
class InvoiceStore {
    private static final String COLUMNS = """
            SELECT i.id, i.filename, i.created_at, i.updated_at, i.submitted_by, u.name AS submitter_name,
                   i.status, i.revision, i.vendor, i.invoice_number, i.amount, i.currency, i.due_date, i.method, i.error,
                   i.extracted_amount, i.extracted_currency,
                   NOT EXISTS (SELECT 1 FROM workspace_member m WHERE m.workspace_id = i.workspace_id
                               AND m.user_id = i.submitted_by) AS uploader_removed,
                   (SELECT other.id FROM invoice other
                    WHERE other.workspace_id = i.workspace_id AND other.id <> i.id
                      AND other.vendor_key = i.vendor_key AND other.number_key = i.number_key
                      AND other.status IN ('IN_REVIEW','APPROVED')) AS duplicate_id
            """;
    private static final String FROM = """
            FROM invoice i JOIN team_user u ON u.id = i.submitted_by WHERE i.workspace_id = :workspace
            """;
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final ProjectInvoices projects;

    InvoiceStore(JdbcClient jdbc, JsonMapper json, ProjectInvoices projects) {
        this.jdbc = jdbc;
        this.json = json;
        this.projects = projects;
    }

    @Transactional
    Upload create(UUID workspace, Member member, String name, byte[] bytes) {
        String digest;
        try { digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
        UUID id = UUID.randomUUID();
        int created = jdbc.sql("""
                INSERT INTO invoice (id, workspace_id, submitted_by, filename, content, digest)
                VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT (workspace_id, digest) DO NOTHING
                """).params(id, workspace, member.id(), name, bytes, digest).update();
        if (created == 1) event(id, 0, member.id(), "UPLOADED", "");
        Invoice item = jdbc.sql(COLUMNS + FROM + " AND i.digest = :digest")
                .param("workspace", workspace).param("digest", digest).query(InvoiceStore::row).single();
        return new Upload(item, created == 0);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    Page list(UUID workspace, String query, String status, int page, int size) {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (Status value : Status.values()) counts.put(value.name(), 0L);
        jdbc.sql("SELECT status, count(*) FROM invoice WHERE workspace_id = ? GROUP BY status")
                .param(workspace).query((rs, n) -> Map.entry(rs.getString(1), rs.getLong(2)))
                .list().forEach(pair -> counts.put(pair.getKey(), pair.getValue()));

        String match = FROM + """
                AND (:status = 'ALL' OR i.status = :status)
                AND (:q = '' OR strpos(lower(i.filename), lower(:q)) > 0
                    OR strpos(lower(i.vendor), lower(:q)) > 0 OR strpos(lower(i.invoice_number), lower(:q)) > 0
                    OR to_tsvector('simple', i.body) @@ plainto_tsquery('simple', :q))
                """;
        var params = Map.of("workspace", workspace, "status", status, "q", query.strip());
        long total = jdbc.sql("SELECT count(*) " + match).params(params).query(Long.class).single();
        var items = jdbc.sql(COLUMNS + match + " ORDER BY i.updated_at DESC, i.id LIMIT :size OFFSET :offset")
                .params(params).param("size", size).param("offset", (long) page * size).query(InvoiceStore::row).list();
        return new Page(items, total, counts);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    Detail detail(UUID workspace, UUID id) {
        var document = jdbc.sql(COLUMNS + ", i.body, i.evidence " + FROM + " AND i.id = :id")
                .param("workspace", workspace).param("id", id)
                .query((rs, n) -> new Document(row(rs, n), rs.getString("body"), rs.getString("evidence")))
                .optional().orElseThrow(InvoiceStore::missing);
        var events = jdbc.sql("""
                SELECT e.action, coalesce(u.name, 'Extraction worker'), e.actor_id, e.revision, e.at, e.comment, e.fields
                FROM invoice_event e LEFT JOIN team_user u ON e.actor_id = u.id
                WHERE e.invoice_id = ? ORDER BY e.revision
                """).param(id).query((rs, n) -> new Event(rs.getString(1), rs.getString(2),
                        rs.getObject(3, UUID.class), rs.getLong(4), rs.getTimestamp(5).toInstant(), rs.getString(6),
                        rs.getString(7) == null ? Map.of() : json.readValue(rs.getString(7), new TypeReference<Map<String, String>>() {}))).list();
        return new Detail(document.item(), document.text(),
                json.readValue(document.evidence(), new TypeReference<Map<String, String>>() {}), events);
    }

    private record Document(Invoice item, String text, String evidence) {}

    record Audit(UUID workspaceId, String sha256, Detail invoice) {}

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    Audit audit(UUID workspace, UUID id) {
        var details = detail(workspace, id);
        String digest = jdbc.sql("SELECT digest FROM invoice WHERE workspace_id = ? AND id = ?")
                .params(workspace, id).query(String.class).single();
        return new Audit(workspace, digest, details);
    }

    Original original(UUID workspace, UUID id) {
        return jdbc.sql("SELECT filename, content FROM invoice WHERE workspace_id = ? AND id = ?")
                .params(workspace, id).query((rs, n) -> new Original(rs.getString(1), rs.getBytes(2)))
                .optional().orElseThrow(InvoiceStore::missing);
    }

    @Transactional
    Detail edit(UUID workspace, UUID id, Member actor, Edit edit) {
        var item = lock(workspace, id);
        var next = item.transition(Action.EDIT, actor, edit.revision(), "");
        String currency = currencyCode(edit.currency());
        if (edit.currency() != null && currency == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a valid three-letter currency code.");
        }
        if (edit.dueDate() != null && (edit.dueDate().getYear() < 1 || edit.dueDate().getYear() > 9999)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a four-digit year.");
        }
        jdbc.sql("""
                UPDATE invoice SET vendor = ?, invoice_number = ?, vendor_key = ?, number_key = ?,
                    amount = ?, currency = ?, due_date = ?, status = ?, revision = revision + 1, updated_at = now()
                WHERE workspace_id = ? AND id = ?
                """).params(clean(edit.vendor()), clean(edit.invoiceNumber()), key(edit.vendor()), key(edit.invoiceNumber()),
                        edit.amount(), currency, edit.dueDate(), next.name(), workspace, id).update();
        event(id, item.revision() + 1, actor.id(), "EDITED", "Updated invoice details");
        return detail(workspace, id);
    }

    @Transactional
    Detail claim(UUID workspace, UUID id, Member actor, Decision decision) {
        var item = lock(workspace, id);
        if (!"OWNER".equals(actor.role())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the workspace owner can take over.");
        }
        if (!item.uploaderRemoved() || item.revision() != decision.revision() ||
                (item.status() != Status.DRAFT && item.status() != Status.REJECTED && item.status() != Status.FAILED)) {
            throw conflict();
        }
        jdbc.sql("""
                UPDATE invoice SET submitted_by = ?, revision = revision + 1, updated_at = now()
                WHERE workspace_id = ? AND id = ?
                """).params(actor.id(), workspace, id).update();
        event(id, item.revision() + 1, actor.id(), "REASSIGNED", "Owner took over after member removal");
        return detail(workspace, id);
    }

    @Transactional
    Detail decide(UUID workspace, UUID id, Member actor, Action action, Decision decision) {
        var item = lock(workspace, id);
        var next = item.transition(action, actor, decision.revision(), decision.reason());
        if (action == Action.APPROVE || action == Action.REJECT) {
            boolean contributed = jdbc.sql("""
                    SELECT EXISTS(SELECT 1 FROM invoice_event WHERE invoice_id = ? AND actor_id = ?
                                  AND action IN ('UPLOADED','EDITED','SUBMITTED','REASSIGNED'))
                    """).params(id, actor.id()).query(Boolean.class).single();
            if (contributed) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "A different reviewer must decide this invoice.");
        }
        try {
            jdbc.sql("""
                    UPDATE invoice SET status = ?, revision = revision + 1, updated_at = now(), error = NULL,
                        dispatch_at = CASE WHEN ? THEN now() END, attempts = 0
                    WHERE workspace_id = ? AND id = ?
                    """).params(next.name(), next == Status.QUEUED, workspace, id).update();
        } catch (DuplicateKeyException race) {
            throw duplicate();
        }
        event(id, item.revision() + 1, actor.id(), action == Action.RETRY ? "RETRIED"
                : action == Action.SUBMIT ? "SUBMITTED" : next.name(), decision.reason());
        if (next == Status.APPROVED) projects.approved(workspace, id, actor.id());
        return detail(workspace, id);
    }

    private Invoice lock(UUID workspace, UUID id) {
        return jdbc.sql(COLUMNS + FROM + " AND i.id = :id FOR UPDATE OF i")
                .param("workspace", workspace).param("id", id).query(InvoiceStore::row)
                .optional().orElseThrow(InvoiceStore::missing);
    }

    void event(UUID id, long revision, UUID actor, String action, String comment) {
        int inserted = jdbc.sql("""
                INSERT INTO invoice_event(invoice_id, revision, actor_id, action, comment, fields)
                SELECT id, revision, ?, ?, ?, jsonb_strip_nulls(jsonb_build_object(
                    'vendor', vendor, 'invoiceNumber', invoice_number, 'amount', CAST(amount AS text),
                    'currency', currency, 'dueDate', due_date))
                FROM invoice WHERE id = ? AND revision = ?
                """).params(actor, action, comment, id, revision).update();
        if (inserted != 1) throw new IllegalStateException("Missing invoice revision for activity");
    }

    byte[] approved(UUID workspace) {
        var lines = jdbc.sql("""
                SELECT vendor, invoice_number, amount, currency, due_date, id
                FROM invoice WHERE workspace_id = ? AND status = 'APPROVED'
                ORDER BY due_date, id LIMIT 10001
                """).param(workspace).query((rs, n) -> String.join(",", cell(rs.getString(1)), cell(rs.getString(2)),
                        rs.getBigDecimal(3).toPlainString(), rs.getString(4), rs.getString(5), rs.getString(6))).list();
        if (lines.size() > 10000) throw new ResponseStatusException(HttpStatus.CONFLICT, "Export limit is 10,000 invoices.");
        return ("Vendor,Invoice number,Amount,Currency,Due date,Record ID\r\n" +
                String.join("\r\n", lines) + "\r\n").getBytes(StandardCharsets.UTF_8);
    }

    private static String cell(String text) {
        String safe = text.replaceAll("[\\p{Cc}\\p{Cf}]", " ").strip();
        if (!safe.isEmpty() && "=+-@".indexOf(safe.charAt(0)) >= 0) safe = "'" + safe;
        return "\"" + safe.replace("\"", "\"\"") + "\"";
    }

    private static Invoice row(ResultSet rs, int n) throws SQLException {
        return new Invoice(rs.getObject("id", UUID.class), rs.getString("filename"),
                rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("updated_at").toInstant(),
                rs.getObject("submitted_by", UUID.class), rs.getString("submitter_name"),
                Status.valueOf(rs.getString("status")), rs.getLong("revision"), rs.getString("vendor"),
                rs.getString("invoice_number"), rs.getBigDecimal("amount"), rs.getString("currency"),
                rs.getObject("due_date", LocalDate.class), rs.getString("method"), rs.getString("error"),
                rs.getObject("duplicate_id", UUID.class), rs.getBigDecimal("extracted_amount"), rs.getString("extracted_currency"),
                rs.getBoolean("uploader_removed"));
    }

    private static ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Invoice not found.");
    }
}
