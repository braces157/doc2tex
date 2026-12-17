package dev.doc2tex.team;

import static dev.doc2tex.team.OrbitFinanceController.*;
import static dev.doc2tex.team.OrbitFinanceController.Kind.*;
import static org.assertj.core.api.Assertions.*;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class OrbitFinanceTest {
    private final UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID();

    private Cost expense(String amount, UUID payer, UUID... participants) {
        return new Cost(UUID.randomUUID(), "Lunch", "Travel", amount, EXPENSE, payer, List.of(participants), null, null, 0);
    }

    @Test
    void splitsEveryCentInSelectionOrderAndOffsetsPayments() {
        var report = OrbitFinanceReport.of(List.of(expense("10.00", a, a, c, b), expense("0.01", b, c, a)));
        assertThat(report.spent()).isEqualTo("10.01");
        assertThat(report.balances().get(a)).isEqualTo(new OrbitFinanceReport.Balance("10.00", "3.34", "6.66"));
        assertThat(report.balances().get(b)).isEqualTo(new OrbitFinanceReport.Balance("0.01", "3.33", "-3.32"));
        assertThat(report.balances().get(c)).isEqualTo(new OrbitFinanceReport.Balance("0.00", "3.34", "-3.34"));
    }

    @Test
    void commitmentsAndAllocationsStaySeparateFromActualSpending() {
        var report = OrbitFinanceReport.of(List.of(
                new Cost(a, "Plan", "Travel", "75.00", ALLOCATION, null, List.of(), null, null, 0),
                new Cost(b, "Train pass", "travel", "8.00", SUBSCRIPTION, null, List.of(), LocalDate.now(), null, 0),
                new Cost(c, "Invoice", "Travel", "3.50", EXPENSE, null, List.of(), null, a, 0),
                expense("99999999999999.99", null)));
        assertThat(report.allocated()).isEqualTo("75.00");
        assertThat(report.spent()).isEqualTo("100000000000003.49");
        assertThat(report.monthly()).isEqualTo("8.00");
        assertThat(report.categories()).containsOnlyKeys("Travel");
        assertThat(report.categories().get("Travel")).isEqualTo(new OrbitFinanceReport.Totals("75.00", "100000000000003.49", "8.00"));
        assertThat(report.balances()).isEmpty();
    }

    @Test
    void rejectsDuplicateParticipantsIncompleteSplitsAndUndatedSubscriptions() {
        for (Input input : List.of(
                new Input("Fee", "Travel", "1", EXPENSE, a, List.of(b, b), null, null),
                new Input("Fee", "Travel", "1", EXPENSE, null, List.of(b), null, null),
                new Input("Fee", "Travel", "1", EXPENSE, a, List.of(), null, null),
                new Input("Fee", "Travel", "1", SUBSCRIPTION, null, List.of(), null, null),
                new Input("Fee", "Travel", "1", ALLOCATION, a, List.of(b), null, null),
                new Input("Fee", "Travel", "0", EXPENSE, null, List.of(), null, null))) {
            assertThatThrownBy(input::checkedAmount).isInstanceOf(ResponseStatusException.class);
        }
    }
}
