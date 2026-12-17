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
                ProjectPlanner.Kind.AUTO, start, start.plusDays(14), null, null, true, null, null), people);
        assertThat(plan.tasks()).hasSize(8);
        assertThat(plan.tasks().getFirst().dependsOn()).isNull();
        assertThat(plan.tasks().get(2).dependsOn()).isEqualTo(1);
        assertThat(plan.tasks().getLast().dueDate()).isEqualTo(plan.endDate());
        for (var task : plan.tasks()) {
            if (task.dependsOn() != null) assertThat(plan.tasks().get(task.dependsOn()-1).dueDate()).isBefore(task.dueDate());
        }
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
                ProjectPlanner.Kind.AUTO, start, start, "EUR", new BigDecimal("0.03"), false, false, null), people);
        assertThat(plan.currency()).isEqualTo("EUR");
        assertThat(plan.allocations()).allMatch(a -> a.amount().signum() > 0);
        assertThat(plan.channels()).contains("itinerary");
        assertThatThrownBy(() -> ProjectPlanner.checkDates(start, start.minusDays(1))).isInstanceOf(ResponseStatusException.class);
    }

    @Test void respectsAvailabilityAndShowsOverflowInsteadOfDoubleBooking() {
        var plan = planner.preview(new ProjectPlanner.Request("Tổ chức hackathon 3 ngày với 50.000.000 đồng",
                ProjectPlanner.Kind.AUTO, start, start.plusDays(3), null, null, false, true, List.of(people.getLast())), people);
        assertThat(plan.currency()).isEqualTo("VND");
        assertThat(plan.budget()).isEqualByComparingTo("50000000");
        assertThat(plan.events()).hasSize(4);
        assertThat(plan.tasks().getFirst().title()).contains("địa điểm");
        assertThat(plan.tasks()).allMatch(task -> people.getLast().equals(task.assigneeId()));
        assertThat(plan.tasks()).extracting(ProjectPlan.Task::dueDate)
                .containsExactly(start, start.plusDays(1), start.plusDays(4), start.plusDays(5), start.plusDays(6),
                        start.plusDays(7), start.plusDays(8), start.plusDays(11));
    }

    @Test void legacyRequestsAndTemplatesNeedNoDependencyOrAvailabilityFields() {
        var json = new JsonMapper();
        var request = json.readValue("""
                {"goal":"Lên kế hoạch du lịch với 2 triệu đồng","kind":"AUTO","useAI":false}
                """, ProjectPlanner.Request.class);
        var draft = planner.preview(request, people);
        assertThat(draft.name()).isEqualTo("Chuyến đi nhóm");
        assertThat(draft.budget()).isEqualByComparingTo("2000000");
        var old = json.readValue("""
                {"name":"Study","goal":"Study","currency":"USD","budget":"0","startDate":"2027-04-01",
                 "endDate":"2027-04-02","tasks":[{"title":"Read","milestone":false}],"events":[],"allocations":[],
                 "channels":[],"formTitle":"","questions":[],"followUp":false,"brief":""}
                """, ProjectPlan.class);
        assertThat(old.tasks().getFirst().dependsOn()).isNull();
        assertThat(old.weekdaysOnly()).isNull();
    }

    @Test void rejectsMissingPrerequisitesCyclesAndUnavailableMembers() {
        var a = new ProjectPlan.Task("Review", null, people.getFirst(), false, 2);
        var b = new ProjectPlan.Task("Draft", null, people.getLast(), false, 1);
        assertThatThrownBy(() -> ProjectPlanner.schedule(List.of(a), start, start, false)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> ProjectPlanner.schedule(List.of(b), start, start, false)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> ProjectPlanner.schedule(List.of(a,b), start, start, false)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> planner.preview(new ProjectPlanner.Request("Launch", ProjectPlanner.Kind.AUTO,
                start, start, null, null, false, false, List.of(UUID.randomUUID())), people)).isInstanceOf(ResponseStatusException.class);
    }

    @Test void schedulesForwardReferencesWithoutReorderingOrBlockingParallelWork() {
        var tasks = List.of(new ProjectPlan.Task("Review", null, people.getFirst(), true, 3),
                new ProjectPlan.Task("Set budget", null, people.getFirst(), false, null),
                new ProjectPlan.Task("Draft", null, people.getLast(), false, null));
        var result = ProjectPlanner.schedule(tasks, start, start.plusDays(1), false);
        assertThat(result).extracting(ProjectPlan.Task::title).containsExactly("Review", "Set budget", "Draft");
        assertThat(result).extracting(ProjectPlan.Task::dueDate).containsExactly(start.plusDays(1), start, start);
    }
}
