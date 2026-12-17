package dev.doc2tex.team;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

record ProjectRisk(Kind kind, Severity severity, String title, String evidence, String action, String section, UUID focusId) {
    enum Kind { OVERDUE, UNASSIGNED, DATE_CONFLICT, DEPENDENCY_CONFLICT, WORKLOAD_COLLISION, BUDGET_OVERRUN, CATEGORY_OVERSPEND }
    enum Severity { HIGH, WARNING }
    record Window(LocalDate today, LocalDate startDate, LocalDate endDate, BigDecimal budget, String currency) {}
    record OpenTask(UUID id, String title, LocalDate dueDate, UUID assigneeId, String person, UUID dependsOn) {}
    record Category(String category, BigDecimal spent, BigDecimal allocated, UUID allocationId) {}
    private record Deadline(UUID person, LocalDate date) {}

    static List<ProjectRisk> detect(Window project, List<OpenTask> tasks, List<Category> categories) {
        var risks = new ArrayList<ProjectRisk>();
        BigDecimal spent = categories.stream().map(Category::spent).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (spent.compareTo(project.budget()) > 0) {
            risks.add(new ProjectRisk(Kind.BUDGET_OVERRUN, Severity.HIGH, "Project over budget",
                    overrun(project.currency(), spent, project.budget()), "Review expenses", "finance", null));
        }
        for (Category category : categories) {
            if (category.allocationId() != null && category.spent().compareTo(category.allocated()) > 0) {
                risks.add(new ProjectRisk(Kind.CATEGORY_OVERSPEND, Severity.WARNING, category.category() + " over allocation",
                        overrun(project.currency(), category.spent(), category.allocated()),
                        "Review allocation", "finance", category.allocationId()));
            }
        }

        var open = new HashMap<UUID, OpenTask>();
        var deadlines = new LinkedHashMap<Deadline, List<OpenTask>>();
        for (var task : tasks) open.put(task.id(), task);
        for (var task : tasks) {
            LocalDate due = task.dueDate();
            if (task.assigneeId() == null) {
                risks.add(new ProjectRisk(Kind.UNASSIGNED, Severity.WARNING, task.title(),
                        due == null ? "No owner or due date." : "No owner for the " + due + " deadline.",
                        "Assign a member", "tasks", task.id()));
            }
            if (due == null) continue;
            if (due.isBefore(project.today())) {
                risks.add(new ProjectRisk(Kind.OVERDUE, Severity.HIGH, task.title(),
                        "Still open after the " + due + " deadline.", "Update status or date", "tasks", task.id()));
            }
            if (due.isBefore(project.startDate()) || due.isAfter(project.endDate())) {
                risks.add(new ProjectRisk(Kind.DATE_CONFLICT, Severity.WARNING, task.title(),
                        "Due " + due + ", outside the project dates of " + project.startDate() + " to " + project.endDate() + ".",
                        "Change due date", "tasks", task.id()));
            }
            OpenTask parent = open.get(task.dependsOn());
            if (parent != null && (parent.dueDate() == null || !parent.dueDate().isBefore(due))) {
                String timing = parent.dueDate() == null ? "has no deadline" : "is due " + parent.dueDate();
                risks.add(new ProjectRisk(Kind.DEPENDENCY_CONFLICT, Severity.HIGH, task.title(),
                        "Due " + due + ", but its open prerequisite “" + parent.title() + "” " + timing + ".",
                        "Reschedule prerequisite", "tasks", parent.id()));
            }
            if (task.assigneeId() != null) {
                deadlines.computeIfAbsent(new Deadline(task.assigneeId(), due), ignored -> new ArrayList<>()).add(task);
            }
        }
        for (var group : deadlines.values()) {
            if (group.size() < 2) continue;
            var first = group.getFirst();
            risks.add(new ProjectRisk(Kind.WORKLOAD_COLLISION, Severity.WARNING, first.person() + " has overlapping deadlines",
                    group.size() + " open tasks due " + first.dueDate() + ", including “" + first.title()
                            + "” and “" + group.get(1).title() + "”.",
                    "Reassign or reschedule", "tasks", first.id()));
        }
        risks.sort(Comparator.comparing(ProjectRisk::severity));
        return risks;
    }

    private static String overrun(String currency, BigDecimal spent, BigDecimal limit) {
        return currency + " " + spent.toPlainString() + " spent against " + limit.toPlainString()
                + ", " + spent.subtract(limit).toPlainString() + " over.";
    }
}
