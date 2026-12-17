package dev.doc2tex.team;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/workspaces/{workspaceId}/projects/{projectId}/costs")
public class OrbitFinanceController {
    enum Kind { ALLOCATION, EXPENSE, SUBSCRIPTION }

    record Cost(UUID id, String title, String category, String amount, Kind kind, UUID paidBy,
                List<UUID> splitBetween, LocalDate dueDate, UUID invoiceId, long revision) {}

    record Input(@NotBlank @Size(max = 200) @Pattern(regexp = "[^\\p{Cc}]*") String title,
                 @NotBlank @Size(max = 80) @Pattern(regexp = "[^\\p{Cc}]*") String category,
                 @NotNull @Pattern(regexp = "[0-9]{1,14}(\\.[0-9]{1,2})?") String amount,
                 @NotNull Kind kind, UUID paidBy, @Size(max = 250) List<@NotNull UUID> splitBetween,
                 LocalDate dueDate, Long revision) {
        Input {
            if (title != null) title = title.strip();
            if (category != null) category = category.strip();
            if (splitBetween == null) splitBetween = List.of();
        }

        BigDecimal checkedAmount() {
            BigDecimal value = new BigDecimal(amount);
            if (value.signum() <= 0) throw invalid("Enter an amount greater than zero.");
            OrbitWorkController.checkDate(dueDate);
            if (kind == Kind.SUBSCRIPTION && dueDate == null) throw invalid("Choose the next due date for this monthly expense.");
            if (kind != Kind.EXPENSE && (paidBy != null || !splitBetween.isEmpty())) {
                throw invalid("Only expenses can be split.");
            }
            if ((paidBy == null) != splitBetween.isEmpty()) throw invalid("Choose a payer and at least one participant.");
            if (new HashSet<>(splitBetween).size() != splitBetween.size()) throw invalid("Choose each participant once.");
            return value;
        }

        String participants() {
            return splitBetween.stream().map(UUID::toString).collect(Collectors.joining(",", "{", "}"));
        }
    }
    record Saved(UUID id) {}
    record Version(@NotNull Long revision) {}

    private final JdbcClient db;
    private final ProjectAccess access;

    OrbitFinanceController(JdbcClient db, ProjectAccess access) {
        this.db = db;
        this.access = access;
    }

    @GetMapping
    public OrbitFinanceReport report(@PathVariable UUID workspaceId, @PathVariable UUID projectId) {
        access.require(workspaceId, projectId);
        var costs = db.sql("""
                SELECT id, title, category, amount, kind, paid_by, split_between, due_date, invoice_id, revision
                FROM orbit_cost WHERE project_id=? ORDER BY created_at DESC, id
                """).param(projectId).query((rs, n) -> new Cost(rs.getObject("id", UUID.class),
                rs.getString("title"), rs.getString("category"), rs.getBigDecimal("amount").toPlainString(),
                Kind.valueOf(rs.getString("kind")), rs.getObject("paid_by", UUID.class),
                Arrays.asList((UUID[]) rs.getArray("split_between").getArray()), rs.getObject("due_date", LocalDate.class),
                rs.getObject("invoice_id", UUID.class), rs.getLong("revision"))).list();
        return OrbitFinanceReport.of(costs);
    }

    @PostMapping
    @Transactional
    public Saved create(@PathVariable UUID workspaceId, @PathVariable UUID projectId, @Valid @RequestBody Input input) {
        Member actor = access.require(workspaceId, projectId);
        BigDecimal amount = validate(workspaceId, input);
        UUID id = UUID.randomUUID();
        db.sql("""
                INSERT INTO orbit_cost(id,project_id,title,category,amount,kind,paid_by,split_between,due_date)
                VALUES (?,?,?,?,?,?,?,CAST(? AS uuid[]),?)
                """).params(id, projectId, input.title(), input.category(), amount, input.kind().name(),
                input.paidBy(), input.participants(), input.dueDate()).update();
        access.activity(projectId, actor.id(), input.kind() + "_ADDED", "Added " + input.title());
        return new Saved(id);
    }

    @PutMapping("/{id}")
    @Transactional
    public Saved update(@PathVariable UUID workspaceId, @PathVariable UUID projectId, @PathVariable UUID id,
                        @Valid @RequestBody Input input) {
        Member actor = access.require(workspaceId, projectId);
        BigDecimal amount = validate(workspaceId, input);
        int changed = db.sql("""
                UPDATE orbit_cost SET title=?, category=?, amount=?, paid_by=?, split_between=CAST(? AS uuid[]),
                    due_date=?, revision=revision+1
                WHERE project_id=? AND id=? AND revision=? AND kind=? AND invoice_id IS NULL
                """).params(input.title(), input.category(), amount, input.paidBy(), input.participants(),
                input.dueDate(), projectId, id, input.revision(), input.kind().name()).update();
        if (changed == 0) throw conflict();
        access.activity(projectId, actor.id(), input.kind() + "_UPDATED", "Updated " + input.title());
        return new Saved(id);
    }

    @DeleteMapping("/{id}")
    @Transactional
    public Saved delete(@PathVariable UUID workspaceId, @PathVariable UUID projectId, @PathVariable UUID id,
                        @Valid @RequestBody Version version) {
        Member actor = access.require(workspaceId, projectId);
        String title = db.sql("""
                DELETE FROM orbit_cost WHERE project_id=? AND id=? AND revision=? AND invoice_id IS NULL RETURNING title
                """).params(projectId, id, version.revision()).query(String.class).optional().orElseThrow(OrbitFinanceController::conflict);
        access.activity(projectId, actor.id(), "COST_DELETED", "Deleted " + title);
        return new Saved(id);
    }

    private BigDecimal validate(UUID workspaceId, Input input) {
        BigDecimal amount = input.checkedAmount();
        if (input.paidBy() != null) {
            var participants = new HashSet<>(input.splitBetween());
            participants.add(input.paidBy());
            long members = db.sql("SELECT count(*) FROM workspace_member WHERE workspace_id=:workspace AND user_id IN (:ids)")
                    .param("workspace", workspaceId).param("ids", participants).query(Long.class).single();
            if (members != participants.size()) throw invalid("Choose current workspace members for the split.");
        }
        return amount;
    }

    private static ResponseStatusException invalid(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

    private static ResponseStatusException conflict() {
        return new ResponseStatusException(HttpStatus.CONFLICT,
                "This entry changed, was removed or is linked to an invoice. Reopen the report.");
    }
}
