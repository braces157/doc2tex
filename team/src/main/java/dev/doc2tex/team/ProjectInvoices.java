package dev.doc2tex.team;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/workspaces/{workspaceId}/projects/{projectId}/bills")
class ProjectInvoices {
    private final ProjectAccess access;
    private final JdbcClient db;
    ProjectInvoices(ProjectAccess access, JdbcClient db) {
        this.access = access;
        this.db = db;
    }

    record Bill(UUID id, String title, String status, String currency, String amount, boolean linked) {}

    @GetMapping
    List<Bill> list(@PathVariable UUID workspaceId, @PathVariable UUID projectId) {
        access.require(workspaceId, projectId);
        return db.sql("""
                SELECT i.id, coalesce(i.vendor || ' · ' || i.invoice_number, i.filename) AS title,
                       i.status, i.currency, CAST(i.amount AS text) AS amount, (l.project_id IS NOT NULL) AS linked
                FROM invoice i LEFT JOIN orbit_invoice l ON i.id=l.invoice_id
                WHERE i.workspace_id=? AND (l.project_id=? OR (l.project_id IS NULL AND i.status IN ('IN_REVIEW','APPROVED')))
                ORDER BY linked DESC, i.updated_at DESC LIMIT 500
                """).params(workspaceId, projectId).query(Bill.class).list();
    }

    @Transactional
    @PostMapping("/{id}")
    Map<String,UUID> link(@PathVariable UUID workspaceId, @PathVariable UUID projectId, @PathVariable UUID id) {
        Member actor = finance(workspaceId, projectId);
        String status = db.sql("""
                SELECT i.status FROM invoice i JOIN orbit_project p ON i.workspace_id=p.workspace_id
                WHERE i.id=? AND p.id=? AND i.workspace_id=? AND i.currency=p.currency
                  AND i.status IN ('IN_REVIEW','APPROVED') FOR UPDATE OF i
                """).params(id, projectId, workspaceId).query(String.class).optional()
                .orElseThrow(() -> ProjectController.invalid("Choose a submitted invoice in the project currency."));
        if (db.sql("INSERT INTO orbit_invoice(invoice_id,project_id,linked_by) VALUES (?,?,?) ON CONFLICT DO NOTHING")
                .params(id, projectId, actor.id()).update() != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This invoice already belongs to a project.");
        }
        access.activity(projectId, actor.id(), "INVOICE_LINKED", "Linked a workspace invoice");
        if ("APPROVED".equals(status)) approved(workspaceId, id, actor.id());
        return Map.of("id", id);
    }

    @Transactional
    @DeleteMapping("/{id}")
    Map<String, UUID> detach(@PathVariable UUID workspaceId, @PathVariable UUID projectId, @PathVariable UUID id) {
        Member actor = finance(workspaceId, projectId);
        db.sql("SELECT id FROM invoice WHERE id=? AND workspace_id=? FOR UPDATE").params(id, workspaceId).query(UUID.class).optional();
        if (db.sql("DELETE FROM orbit_invoice WHERE invoice_id=? AND project_id=?").params(id, projectId).update() == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Invoice link not found.");
        }
        db.sql("DELETE FROM orbit_cost WHERE invoice_id=? AND project_id=?").params(id, projectId).update();
        access.activity(projectId, actor.id(), "INVOICE_UNLINKED", "Removed an invoice from project spending");
        return Map.of("id", id);
    }

    private Member finance(UUID workspaceId, UUID projectId) {
        var member = access.require(workspaceId, projectId);
        if (member.role().equals("SUBMITTER")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Ask an owner or reviewer to link invoices.");
        }
        return member;
    }

    void approved(UUID workspaceId, UUID id, UUID actorId) {
        if (db.sql("""
                SELECT EXISTS(SELECT 1 FROM orbit_invoice l JOIN invoice i ON l.invoice_id=i.id
                JOIN orbit_project p ON p.id=l.project_id WHERE i.id=? AND i.workspace_id=? AND i.currency<>p.currency)
                """).params(id, workspaceId).query(Boolean.class).single()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Invoice currency changed. Unlink it from the project before approval.");
        }
        db.sql("""
                INSERT INTO orbit_cost(id,project_id,title,category,amount,kind,invoice_id,due_date)
                SELECT ?,p.id,left(i.vendor || ' · ' || i.invoice_number,120),'Invoices',i.amount,'EXPENSE',i.id,i.due_date
                FROM orbit_invoice l JOIN invoice i ON l.invoice_id=i.id
                  JOIN orbit_project p ON l.project_id=p.id AND p.workspace_id=i.workspace_id
                WHERE i.id=? AND i.workspace_id=? AND i.status='APPROVED' AND p.currency=i.currency
                ON CONFLICT (invoice_id) DO NOTHING RETURNING project_id
                """).params(UUID.randomUUID(), id, workspaceId).query(UUID.class).optional()
                .ifPresent(project -> access.activity(project, actorId, "EXPENSE_ADDED", "Added an approved invoice to spending"));
    }
}
