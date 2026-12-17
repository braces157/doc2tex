package dev.doc2tex.team;

import static dev.doc2tex.team.ProjectRisk.*;
import static dev.doc2tex.team.ProjectRisk.Kind.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ProjectRiskTest {
    private final LocalDate today = LocalDate.of(2027, 4, 5);
    private final Window window = new Window(today, today.minusDays(1), today.plusDays(3), new BigDecimal("100.00"), "USD");
    private final UUID owner = UUID.randomUUID();

    @Test void findsOpenDeadlinesAndLinksToTheRecordThatNeedsChanging() {
        var late = new OpenTask(UUID.randomUUID(), "Draft", today.minusDays(1), null, null, null);
        var parent = new OpenTask(UUID.randomUUID(), "Approval", today.plusDays(4), owner, "Mai", null);
        var child = new OpenTask(UUID.randomUUID(), "Print", today, owner, "Mai", parent.id());
        var risks = detect(window, List.of(late, child, parent), List.of());
        assertThat(risks).extracting(ProjectRisk::kind).containsExactly(OVERDUE, DEPENDENCY_CONFLICT, UNASSIGNED, DATE_CONFLICT);
        assertThat(risks.getFirst().focusId()).isEqualTo(late.id());
        assertThat(risks.get(1).focusId()).isEqualTo(parent.id());
        assertThat(risks.get(1).evidence()).contains("Approval", "2027-04-05", "2027-04-09");
        assertThat(risks).allMatch(r -> r.section().equals("tasks") && !r.action().isBlank());
        assertThat(detect(window, List.of(child), List.of())).isEmpty();
    }

    @Test void oneCollisionPerPersonAndDayEvenWhenNamesMatch() {
        var a = new OpenTask(UUID.randomUUID(), "A", today, owner, "Mai", null);
        var b = new OpenTask(UUID.randomUUID(), "B", today, owner, "Mai", null);
        var c = new OpenTask(UUID.randomUUID(), "C", today, owner, "Mai", null);
        var other = new OpenTask(UUID.randomUUID(), "D", today, UUID.randomUUID(), "Mai", null);
        var undated = new OpenTask(UUID.randomUUID(), "E", null, owner, "Mai", null);
        assertThat(detect(window, List.of(a, other, undated), List.of())).isEmpty();
        assertThat(detect(window, List.of(a,b,c,other,undated), List.of())).singleElement().satisfies(risk -> {
            assertThat(risk.kind()).isEqualTo(WORKLOAD_COLLISION);
            assertThat(risk.evidence()).contains("3 open tasks", "2027-04-05", "“A”", "“B”");
            assertThat(risk.focusId()).isEqualTo(a.id());
        });
    }

    @Test void distinguishesCategoryAndOverallOverrunsDownToOneCent() {
        var id = UUID.randomUUID();
        var food = new Category("Food", new BigDecimal("60.01"), new BigDecimal("60.00"), id);
        var other = new Category("Extras", new BigDecimal("40.00"), BigDecimal.ZERO, null);
        var exact = new Category("Food", new BigDecimal("60.00"), new BigDecimal("60.00"), id);
        assertThat(detect(window, List.of(), List.of(exact, other))).isEmpty();
        assertThat(detect(window, List.of(), List.of(food))).extracting(ProjectRisk::kind).containsExactly(CATEGORY_OVERSPEND);
        var risks = detect(window, List.of(), List.of(food, other));
        assertThat(risks).extracting(ProjectRisk::kind).containsExactly(BUDGET_OVERRUN, CATEGORY_OVERSPEND);
        assertThat(risks.getFirst().evidence()).contains("USD 100.01", "100.00", "0.01 over");
        assertThat(risks.getLast().title()).contains("Food");
        assertThat(risks.getLast().focusId()).isEqualTo(id);
        assertThat(risks).allMatch(r -> r.section().equals("finance"));
    }
}
