package dev.doc2tex.team;

import static dev.doc2tex.team.OrbitWorkController.Task;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.regex.Pattern;

final class OrbitActionPlanner {
    enum Kind { MEETING, DOCUMENT, RESCHEDULE }
    record Person(UUID id, String name) {}
    record Item(String title, LocalDate dueDate, UUID assigneeId, String assigneeName, String evidence,
                UUID taskId, Long revision, LocalDate previousDate, List<String> warnings) {}
    record Plan(List<Item> items, List<String> warnings, List<String> decisions) {
        Plan(List<Item> items, List<String> warnings) {
            this(items, warnings, List.of());
        }
        String draft() {
            if (items.isEmpty()) return "";
            var lines = new StringJoiner("\n", "Team, please review these proposed changes.\n", "");
            for (var item : items) {
                lines.add("• " + item.title + " · " + (item.assigneeName == null ? "Unassigned" : item.assigneeName)
                        + " · " + (item.previousDate == null ? "" : item.previousDate + " → ")
                        + (item.dueDate == null ? "No due date" : item.dueDate));
            }
            return lines.toString();
        }
    }

    static final int LIMIT = 30;
    private static final Pattern DECISION = Pattern.compile(
            "(?iU)^(?:decision|approved|quyết định|đã chốt|thống nhất)\\s*[:–-]|"
            + "\\b(?:we decided|we agreed on|the team chose|we approved|đã quyết định|đã thống nhất|đã chọn)\\b");
    private static final Pattern NOTICE = Pattern.compile(
            "(?iU)\\b(\\d{1,3})\\s+(?:calendar )?(?:days? before|ngày trước)\\s+(?:(?:renewal|expiry|gia hạn)\\s+)?(?:on |ngày )?\\d{4}-\\d\\d-\\d\\d\\b");
    private static final Pattern INTERVAL = Pattern.compile("(?iU)\\b\\d+\\s+(?:(?:business|calendar) )?(?:days?|weeks?|months?|ngày|tuần|tháng)\\b");
    private static final Pattern ACTION = Pattern.compile(
            "(?iU)\\b(action(?: item)?|todo|task|follow[- ]up|will|agreed to|needs? to|việc cần làm|"
            + "hành động|công việc|sẽ|phụ trách|giao cho|đảm nhận|chuẩn bị|gửi|nộp|hoàn thành)\\b");
    private static final Pattern OBLIGATION = Pattern.compile(
            "(?iU)\\b(must|shall|required to|obligat(?:ion|ed)|deliverable|deadline|due|renewal|expires?|"
            + "submit|payment|payable|cancel(?:lation)?|termination|written notice|renew(?:s)?|thông báo|hủy|chấm dứt|phải|cần|nghĩa vụ|thời hạn|hạn chót|hạn nộp|đến hạn|"
            + "thanh toán|gia hạn|hết hạn|bàn giao|chậm nhất|trước ngày)\\b");
    private static final Pattern NEGATIVE = Pattern.compile(
            "(?iU)\\b(won't|will not|must not|shall not|not required|cancelled|canceled|không|đã hủy)\\b");
    private static final Pattern DATE = Pattern.compile("\\b(?:\\d{4}-\\d\\d-\\d\\d|\\d{1,2}/\\d{1,2}/\\d{4})\\b");
    private static final Pattern DEADLINE = Pattern.compile("(?iU)\\s+(?:by|due|trước ngày|hạn|hạn chót|chậm nhất)\\s*:?\\s*"
            + DATE.pattern() + "[.!]?$");
    private static final Pattern PREFIX = Pattern.compile(
            "(?iU)^(?:[-*•]|\\d+[.)]|\\[ \\])?\\s*(?:(?:action(?: item)?|todo|task|việc cần làm|công việc)\\s*[:–-]\\s*)?");
    private static final Pattern MOVE = Pattern.compile(
            "(?iU)^(?:please )?(?:move|shift|delay|postpone|reschedule) (?:all )?(.+?)(?:['’]s)? "
            + "(?:unfinished|open|incomplete|pending) tasks (?:to next week|by (?:one week|1 week|7 days))"
            + "(?:,? check which deadlines are affected and prepare an update for the team)?[.!]?$");
    private static final Pattern SICK = Pattern.compile(
            "(?iU)^(.+?) is (?:sick|away|out) this week[.,] (?:please )?(move|shift|delay|postpone|reschedule) (?:his|her|their) ");
    private static final Pattern MOVE_VI = Pattern.compile(
            "(?iU)^(?:dời|lùi|chuyển) (?:các )?(?:công )?việc chưa (?:hoàn thành|xong) của (.+?) (?:sang tuần sau|thêm 7 ngày)[.!]?$");

    private final Map<Person, Pattern> assignments = new LinkedHashMap<>();
    private final LocalDate end;

    OrbitActionPlanner(List<Person> people, LocalDate end) {
        for (Person person : people) assignments.put(person, assignment(person.name));
        this.end = end;
    }

    Plan reschedule(String request, List<Task> tasks) {
        String text = request.strip().replaceAll("\\s+", " ");
        var english = MOVE.matcher(SICK.matcher(text).replaceFirst("$2 $1 "));
        var vietnamese = MOVE_VI.matcher(text);
        String name = english.matches() ? english.group(1) : vietnamese.matches() ? vietnamese.group(1) : "";
        var matches = assignments.keySet().stream().filter(p -> p.name.equalsIgnoreCase(name)).toList();
        if (name.isBlank() || matches.size() != 1) {
            return new Plan(List.of(), List.of("Name one member exactly and specify a one-week move, "
                    + "for example “Move Minh’s unfinished tasks to next week.”"));
        }
        var owner = matches.getFirst();
        var items = new ArrayList<Item>();
        var warnings = new ArrayList<String>();
        warnings.add("Each selected due date moves forward 7 days, including dates outside this week.");
        int undated = 0;
        var dependents = new HashMap<UUID, List<Task>>();
        for (var task : tasks) {
            if (task.dependsOn() != null && !task.status().equals("DONE")) {
                dependents.computeIfAbsent(task.dependsOn(), id -> new ArrayList<>()).add(task);
            }
        }
        for (var task : tasks) {
            if (!owner.id.equals(task.assigneeId()) || task.status().equals("DONE")) continue;
            if (task.dueDate() == null) {
                undated++;
                continue;
            }
            if (items.size() == LIMIT) {
                warnings.add("Showing the first " + LIMIT + " tasks only.");
                break;
            }
            LocalDate due = task.dueDate().plusWeeks(1);
            if (due.getYear() > 9999 || task.repeatDays() > 0 && due.plusDays(task.repeatDays()).getYear() > 9999) {
                warnings.add("Skipped a date outside the supported range.");
                continue;
            }
            var issues = dateWarnings(due);
            if (task.milestone()) issues.add("This moves a milestone.");
            if (task.repeatDays() > 0) issues.add("Future repeats will follow the new date.");
            for (var child : dependents.getOrDefault(task.id(), List.of())) {
                if (child.dueDate() != null && !due.isBefore(child.dueDate())) {
                    if (issues.size() >= 8) {
                        issues.add("Check additional dependent tasks in Work.");
                        break;
                    }
                    issues.add("Dependent task “" + child.title() + "” is currently due " + child.dueDate() + ".");
                }
            }
            items.add(new Item(task.title(), due, owner.id, owner.name, owner.name + " · " + task.status()
                    + " · due " + task.dueDate(), task.id(), task.revision(), task.dueDate(), issues));
        }
        if (undated > 0) warnings.add("Skipped " + undated + " without a due date.");
        if (items.isEmpty()) warnings.add("No dated unfinished tasks to move for " + owner.name + ".");
        return new Plan(items, warnings);
    }

    Plan extract(Kind kind, List<String> lines, Set<String> suggestions) {
        var items = new ArrayList<Item>();
        var decisions = new ArrayList<String>();
        var warnings = new LinkedHashSet<String>();
        for (String line : lines) {
            if (line.length() > 600) {
                warnings.add("Skipped passages over 600 characters. Paste shorter lines to review them.");
                continue;
            }
            String title = PREFIX.matcher(line).replaceFirst("").strip();
            if (title.isBlank() || title.endsWith("?")) continue;
            if (kind == Kind.MEETING && DECISION.matcher(title).find()) {
                if (decisions.size() < LIMIT) decisions.add(line);
                else warnings.add("Showing the first 30 decisions only.");
                if (!ACTION.matcher(title).find() && !OBLIGATION.matcher(title).find()) continue;
            }
            if (NEGATIVE.matcher(title).find()) continue;
            var owners = assignments.entrySet().stream().filter(e -> e.getValue().matcher(title).find())
                    .map(Map.Entry::getKey).limit(2).toList();
            if (!suggestions.contains(line) && !OBLIGATION.matcher(line).find()
                    && !(kind == Kind.MEETING && (!owners.isEmpty() || ACTION.matcher(line).find()
                    || line.matches("(?iU)^(?:[-*•]|\\[ \\])\\s+.+")))) continue;
            if (items.size() == LIMIT) {
                warnings.add("Showing the first " + LIMIT + " proposals only.");
                break;
            }
            var owner = owners.size() == 1 ? owners.getFirst() : null;
            LocalDate due = date(line);
            String calculation = null;
            if (kind == Kind.DOCUMENT && INTERVAL.matcher(line).find()) {
                var notice = NOTICE.matcher(line);
                if (due != null && notice.find()) {
                    int days = Integer.parseInt(notice.group(1));
                    calculation = "Calculated " + days + " calendar days before " + due + ". Verify the notice period.";
                    due = due.minusDays(days);
                    if (due.getYear() < 1) due = null;
                } else due = null;
            }
            var issues = dateWarnings(due);
            if (calculation != null) issues.add(calculation);
            if (owner == null) issues.add("No unique owner. Choose a member or leave unassigned.");
            if (due == null) issues.add("Confirm the deadline. No single clear date found.");
            String label = taskTitle(title, owner, due);
            if (label.length() > 200) {
                label = label.substring(0, Character.isHighSurrogate(label.charAt(199)) ? 199 : 200);
                issues.add("Title shortened. Review the full passage.");
            }
            items.add(new Item(label, due, owner == null ? null : owner.id, owner == null ? null : owner.name,
                    line, null, null, null, issues));
        }
        if (items.isEmpty() && decisions.isEmpty()) warnings.add("No clear actions found. Try one action per line with an owner and YYYY-MM-DD.");
        return new Plan(items, List.copyOf(warnings), List.copyOf(decisions));
    }

    private static String taskTitle(String title, Person owner, LocalDate due) {
        String label = title.replaceAll("\\p{Cc}", " ");
        String action = due == null ? label : DEADLINE.matcher(label).replaceFirst("");
        if (owner != null) {
            action = action.replaceFirst("(?iU)^@?" + Pattern.quote(owner.name)
                    + "(?:\\s*[:–-]\\s*|\\s+(?:will|to|sẽ|phải|cần)\\s+)", "");
        }
        return action.isBlank() ? label : action.strip();
    }

    private static Pattern assignment(String name) {
        String person = "@?" + Pattern.quote(name);
        return Pattern.compile("(?iU)(?:^" + person + "(?:\\s*[:–]|\\s+-\\s+|\\s+(?:will|must|shall|to|needs to|"
                + "sẽ|phải|cần|phụ trách|gửi|nộp|chuẩn bị|hoàn thành)\\b)|"
                + "\\b(?:owner|assignee|assigned to|giao cho|phụ trách)\\s*:?\\s*" + person
                + "(?=$|[.,;:–-]|\\s+(?:by|due|trước|hạn)\\b))");
    }

    private ArrayList<String> dateWarnings(LocalDate due) {
        var warnings = new ArrayList<String>();
        if (due != null && due.isAfter(end)) warnings.add("After the project deadline of " + end + ".");
        return warnings;
    }

    private static LocalDate date(String line) {
        var match = DATE.matcher(line);
        if (!match.find()) return null;
        String value = match.group();
        if (match.find()) return null;
        try {
            if (value.contains("/")) {
                var parts = value.split("/");
                int day = Integer.parseInt(parts[0]);
                if (day <= 12 && !line.matches("(?iU).*\\b(?:ngày|hạn|trước|thanh toán|phải|sẽ)\\b.*")) return null;
                value = "%s-%02d-%02d".formatted(parts[2], Integer.parseInt(parts[1]), day);
            }
            var date = LocalDate.parse(value);
            return date.getYear() == 0 ? null : date;
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
