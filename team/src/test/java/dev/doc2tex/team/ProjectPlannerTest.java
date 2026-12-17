package dev.doc2tex.team;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.*;

class ProjectPlannerTest {
    private final ProjectPlanner planner = new ProjectPlanner(new JsonMapper(), false, "", "");
    private final LocalDate start = LocalDate.of(2027, 4, 1);
    private final List<UUID> people = List.of(UUID.randomUUID(), UUID.randomUUID());

    @Test void buildsAnEditableHackathonWithoutAServiceOrRoundingLoss() {
        var plan = planner.preview(new ProjectPlanner.Request("Host a three-day hackathon for 200 with $5,000.01",
                ProjectPlanner.Kind.AUTO, start, start.plusDays(14), null, null, true), people);
        assertThat(plan.budget()).isEqualByComparingTo("5000.01");
        assertThat(plan.allocations().stream().map(ProjectPlan.Allocation::amount).reduce(BigDecimal.ZERO, BigDecimal::add))
                .isEqualByComparingTo(plan.budget());
        assertThat(plan.tasks()).extracting(ProjectPlan.Task::assigneeId).containsAll(people);
        assertThat(plan.tasks()).allMatch(t -> !t.dueDate().isBefore(start) && !t.dueDate().isAfter(start.plusDays(14)));
        assertThat(plan.tasks()).anyMatch(ProjectPlan.Task::milestone);
        assertThat(plan.formTitle()).isEqualTo("Participant registration");
        assertThat(plan.events()).extracting(ProjectPlan.Event::date).containsExactly(start, start.plusDays(12), start.plusDays(13), start.plusDays(14));
        assertThat(plan.brief()).contains("Sponsorship proposal");
    }

    @Test void respectsExplicitSettingsAndRejectsInvalidRanges() {
        var plan = planner.preview(new ProjectPlanner.Request("Group trip with $50",
                ProjectPlanner.Kind.AUTO, start, start, "EUR", new BigDecimal("0.03"), false), people);
        assertThat(plan.currency()).isEqualTo("EUR");
        assertThat(plan.allocations()).allMatch(a -> a.amount().signum() > 0);
        assertThat(plan.channels()).contains("itinerary");
        assertThatThrownBy(() -> ProjectPlanner.checkDates(start, start.minusDays(1))).isInstanceOf(ResponseStatusException.class);
    }
}
