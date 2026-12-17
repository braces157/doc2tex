package dev.doc2tex.team;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;

final class OrbitWorkCalendar {
    private final StringBuilder out = new StringBuilder();
    private final String stamp = DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss'Z'")
            .format(java.time.ZonedDateTime.now(ZoneOffset.UTC));

    static String export(List<OrbitWorkController.Task> tasks, List<OrbitWorkController.Event> events) {
        var calendar = new OrbitWorkCalendar();
        calendar.out.append("BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//doc2TeX//Orbit//EN\r\n");
        for (var task : tasks) {
            if (task.dueDate() == null) continue;
            String prefix = task.status().equals("DONE") ? "Done: " : task.milestone() ? "Milestone: " : "Due: ";
            calendar.event(task.id(), task.revision(), task.dueDate(), prefix + task.title(), task.description());
        }
        for (var event : events) {
            calendar.event(event.id(), event.revision(), event.eventDate(), event.title(), event.details());
        }
        return calendar.out.append("END:VCALENDAR\r\n").toString();
    }

    private void event(UUID id, long revision, LocalDate day, String title, String details) {
        out.append("BEGIN:VEVENT\r\nUID:").append(id).append("@orbit.doc2tex\r\n")
                .append("DTSTAMP:").append(stamp).append("\r\nSEQUENCE:").append(revision)
                .append("\r\nDTSTART;VALUE=DATE:").append(day.format(DateTimeFormatter.BASIC_ISO_DATE)).append("\r\n");
        text("SUMMARY", title);
        if (!details.isEmpty()) text("DESCRIPTION", details);
        out.append("END:VEVENT\r\n");
    }

    private void text(String key, String value) {
        String line = key + ":" + value.replace("\\", "\\\\").replace(",", "\\,").replace(";", "\\;")
                .replace("\r\n", "\n").replace('\r', '\n').replace("\n", "\\n");
        int bytes = 0;
        for (int i = 0; i < line.length();) {
            int cp = line.codePointAt(i);
            int width = Character.toString(cp).getBytes(StandardCharsets.UTF_8).length;
            if (bytes + width > 75) {
                out.append("\r\n ");
                bytes = 1;
            }
            out.appendCodePoint(cp);
            bytes += width;
            i += Character.charCount(cp);
        }
        out.append("\r\n");
    }
}
