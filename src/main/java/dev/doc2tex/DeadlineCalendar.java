package dev.doc2tex;

import java.nio.charset.StandardCharsets;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;

final class DeadlineCalendar {
    private static final DateTimeFormatter UTC = DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss'Z'")
            .withZone(ZoneOffset.UTC);

    static byte[] export(List<InboxStore.Deadline> deadlines) {
        var out = new StringBuilder("BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//doc2TeX//Document Inbox//EN\r\n");
        for (var deadline : deadlines) {
            out.append("BEGIN:VEVENT\r\nUID:").append(deadline.id()).append("@doc2tex.local\r\n")
                    .append("DTSTAMP:").append(UTC.format(deadline.updatedAt())).append("\r\n")
                    .append("SEQUENCE:").append(deadline.revision()).append("\r\n")
                    .append("DTSTART;VALUE=DATE:").append(DateTimeFormatter.BASIC_ISO_DATE.format(deadline.date()))
                    .append("\r\nTRANSP:TRANSPARENT\r\n");
            summary(out, deadline.title());
            out.append("END:VEVENT\r\n");
        }
        return out.append("END:VCALENDAR\r\n").toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void summary(StringBuilder out, String title) {
        String line = "SUMMARY:" + title.replace("\\", "\\\\").replace(",", "\\,").replace(";", "\\;")
                .replaceAll("\\R", "\\\\n").replaceAll("\\p{Cc}", " ");
        // Fold at 75 UTF-8 octets, keeping each code point intact.
        int width = 0;
        for (int i = 0; i < line.length();) {
            int point = line.codePointAt(i);
            int bytes = point < 0x80 ? 1 : point < 0x800 ? 2 : point < 0x10000 ? 3 : 4;
            if (width + bytes > 75) {
                out.append("\r\n ");
                width = 1;
            }
            out.appendCodePoint(point);
            width += bytes;
            i += Character.charCount(point);
        }
        out.append("\r\n");
    }
}
