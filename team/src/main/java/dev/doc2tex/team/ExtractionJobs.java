package dev.doc2tex.team;

import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
class ExtractionJobs {
    record Job(UUID id, long revision, String filename, byte[] bytes) {}
    private final JdbcClient jdbc;
    private final InvoiceStore store;
    private final JsonMapper json;

    ExtractionJobs(JdbcClient jdbc, InvoiceStore store, JsonMapper json) {
        this.jdbc = jdbc;
        this.store = store;
        this.json = json;
    }

    @Transactional
    Job claim(UUID id) {
        var claimed = jdbc.sql("""
                UPDATE invoice SET status = 'PROCESSING', attempts = attempts + 1, revision = revision + 1,
                    updated_at = now(), dispatch_at = now() + interval '5 minutes'
                WHERE id = ? AND (status = 'QUEUED'
                    OR (status = 'PROCESSING' AND updated_at <= now() - interval '5 minutes'))
                RETURNING revision, filename, content, attempts
                """).param(id).query((rs, n) -> new Claim(
                        new Job(id, rs.getLong(1), rs.getString(2), rs.getBytes(3)), rs.getInt(4))).optional();
        if (claimed.isEmpty()) return null;
        var claim = claimed.get();
        var job = claim.job();
        if (claim.attempts() > 3) {
            failed(job, "The worker was interrupted repeatedly. Check the file before retrying.");
            return null;
        }
        store.event(id, job.revision(), null, "PROCESSING", claim.attempts() > 1 ? "Recovered interrupted extraction" : "");
        return job;
    }

    private record Claim(Job job, int attempts) {}

    @Transactional
    void failed(Job job, String message) {
        int changed = jdbc.sql("""
                UPDATE invoice SET status = 'FAILED', revision = revision + 1, error = ?,
                    dispatch_at = NULL, updated_at = now()
                WHERE id = ? AND status = 'PROCESSING' AND revision = ?
                """).params(message, job.id(), job.revision()).update();
        if (changed != 0) store.event(job.id(), job.revision() + 1, null, "FAILED", message);
    }

    @Transactional
    void complete(Job job, Extraction result) {
        String vendor = field(result.vendor(), 160);
        String number = field(result.invoiceNumber(), 80);
        BigDecimal amount = result.amount();
        if (amount != null && (amount.signum() <= 0 || amount.scale() > 2 || amount.precision() - amount.scale() > 14)) {
            amount = null;
        }
        int changed = jdbc.sql("""
                UPDATE invoice SET status = 'DRAFT', revision = revision + 1, dispatch_at = NULL, updated_at = now(),
                    body = ?, method = ?, evidence = CAST(? AS jsonb), vendor = ?, invoice_number = ?,
                    vendor_key = ?, number_key = ?, amount = ?, currency = ?, due_date = ?,
                    extracted_amount = ?, extracted_currency = ?
                WHERE id = ? AND status = 'PROCESSING' AND revision = ?
                """).params(result.text().replace("\0", ""), result.method(), json.writeValueAsString(result.evidence()),
                        vendor, number, Invoice.key(vendor), Invoice.key(number), amount, Invoice.currencyCode(result.currency()),
                        result.dueDate(), amount, Invoice.currencyCode(result.currency()), job.id(), job.revision()).update();
        if (changed != 0) store.event(job.id(), job.revision() + 1, null, "EXTRACTED", result.method());
    }

    private String field(String value, int limit) {
        return value == null || value.length() > limit ? null : Invoice.clean(value);
    }
}
