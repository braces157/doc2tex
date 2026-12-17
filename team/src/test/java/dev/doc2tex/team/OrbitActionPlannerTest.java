package dev.doc2tex.team;

import static dev.doc2tex.team.OrbitActionPlanner.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.*;
import org.junit.jupiter.api.Test;

class OrbitActionPlannerTest {
    private final Person minh = new Person(UUID.randomUUID(), "Minh");
    private final LocalDate end = LocalDate.parse("2027-01-31");
    private final OrbitActionPlanner planner = new OrbitActionPlanner(List.of(minh), end);

    @Test
    void keepsDecisionsSeparateAndComputesOnlyUnambiguousNoticeDates() {
        var minutes = planner.extract(Kind.MEETING, List.of("Decision: Book the blue room.",
                "Quyết định: Chọn nhà cung cấp mới.", "Minh will arrange transport."), Set.of());
        assertThat(minutes.decisions()).hasSize(2);
        assertThat(minutes.items()).hasSize(1);
        var contract = planner.extract(Kind.DOCUMENT, List.of(
                "Cancel in writing 30 days before renewal on 2027-04-01.",
                "Gửi thông báo hủy 10 ngày trước ngày 2027-05-11.",
                "Give written notice 5 business days before 2027-03-12."), Set.of());
        assertThat(contract.items()).extracting(Item::dueDate)
                .containsExactly(LocalDate.parse("2027-03-02"), LocalDate.parse("2027-05-01"), null);
    }

    @Test
    void matchesVietnameseWordBoundariesForKnownOwners() {
        var plan = planner.extract(Kind.MEETING, List.of("Minh sẽ gửi báo cáo trước ngày 2027-01-30."), Set.of());
        assertThat(plan.items()).extracting(Item::assigneeId).containsExactly(minh.id());
    }

    @Test
    void extractsOnlySupportedAssignmentsAndDates() {
        String action = "Action: Minh will send the contract by 2027-01-30.";
        var plan = planner.extract(Kind.MEETING, List.of("Welcome!", action, "Lan sẽ gửi báo cáo trước ngày 15/01/2027",
                "Minh will not submit the proposal.", "Task: Review with Minh by 2027-02-30"), Set.of());
        assertThat(plan.items()).hasSize(3);
        assertThat(plan.items()).extracting(Item::assigneeId).containsExactly(minh.id(), null, null);
        assertThat(plan.items()).extracting(Item::dueDate).containsExactly(end.minusDays(1), end.minusDays(16), null);
        assertThat(plan.items().getFirst().evidence()).isEqualTo(action);
        assertThat(plan.items().getFirst().title()).isEqualTo("send the contract");
        assertThat(plan.items().getLast().warnings()).isNotEmpty();
        assertThat(plan.draft()).contains("Minh", "2027-01-30");
    }

    @Test
    void recognizesObligationsAndLeavesAmbiguousDeadlinesOpen() {
        var plan = planner.extract(Kind.DOCUMENT, List.of("Unrelated", "Supplier shall pay by 01/03/2027",
                "Minh phải bàn giao trước ngày 05/02/2027", "Payment due 2027-01-30 or 2027-01-31"), Set.of());
        assertThat(plan.items()).extracting(Item::dueDate).containsExactly(null, end.plusDays(5), null);
        assertThat(plan.items().get(1).warnings()).anyMatch(w -> w.contains("project deadline"));
    }

    @Test
    void requiresOneExactOwnerAndAnUnambiguousShift() {
        var task = new OrbitWorkController.Task(UUID.randomUUID(), "Review", "", minh.id(), end, "DOING", true, null, 0, 2);
        for (String request : List.of("Move Minh and Ada's unfinished tasks to next week",
                "Don't move Minh's unfinished tasks to next week", "Move Minh's unfinished tasks by 2 weeks",
                "Move M's unfinished tasks to next week", "Move Minh's unfinished tasks to next week except Review")) {
            assertThat(planner.reschedule(request, List.of(task)).items()).isEmpty();
        }
        var ambiguous = new OrbitActionPlanner(List.of(minh, new Person(UUID.randomUUID(), "MINH")), end);
        assertThat(ambiguous.reschedule("Move Minh's unfinished tasks to next week", List.of(task)).items()).isEmpty();
        assertThat(planner.reschedule("Dời các công việc chưa hoàn thành của Minh sang tuần sau.", List.of(task))
                .items()).extracting(Item::dueDate).containsExactly(end.plusDays(7));
        var plan = planner.reschedule("Minh is sick this week. Move his unfinished tasks to next week, "
                + "check which deadlines are affected and prepare an update for the team.", List.of(task));
        assertThat(plan.items()).extracting(Item::dueDate).containsExactly(end.plusDays(7));
        assertThat(plan.items().getFirst().warnings()).hasSize(2);
        assertThat(plan.draft()).doesNotContain("sick");
    }
}
