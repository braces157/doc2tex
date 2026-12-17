package dev.doc2tex.team;

import static dev.doc2tex.team.OrbitWorkController.*;
import static org.assertj.core.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class OrbitWorkTest {
    private final UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID();
    private final LocalDate day = LocalDate.of(2028, 2, 28);

    private Task task(UUID id, UUID parent, String status) {
        return new Task(id, "Review", "", null, day, status, false, parent, 0, 4);
    }

    @Test
    void dependencyMustStayInProjectAndCannotCloseALoop() {
        var tasks = Map.of(a, task(a, null, "TODO"), b, task(b, a, "TODO"), c, task(c, b, "TODO"));
        checkDependency(tasks, c, a, "TODO");
        for (UUID invalid : List.of(a, c, UUID.randomUUID())) {
            assertThatThrownBy(() -> checkDependency(tasks, a, invalid, "TODO"))
                    .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        }
    }

    @Test
    void completionAndReopeningRespectPrerequisites() {
        assertThatThrownBy(() -> checkDependency(Map.of(a, task(a, null, "DOING")), b, a, "DONE"))
                .isInstanceOf(ResponseStatusException.class);
        checkDependency(Map.of(a, task(a, null, "DONE")), b, a, "DONE");
        assertThatThrownBy(() -> checkDependency(Map.of(b, task(b, a, "DONE")), a, null, "DOING"))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void nextOccurrenceUsesDueDateAndRequiresOne() {
        assertThat(new TaskInput("Check", "", null, day, "DONE", false, null, 1, 0L).nextDue())
                .isEqualTo("2028-02-29");
        assertThat(new TaskInput("Check", "", null, null, "DONE", false, null, 0, 0L).nextDue()).isNull();
        assertThatThrownBy(() -> new TaskInput("Check", "", null, null, "DONE", false, null, 7, 0L).nextDue())
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void calendarEscapesTextFoldsUtf8AndSkipsUndatedTasks() {
        String summary = "ส่งงาน🌱".repeat(10);
        String ics = OrbitWorkCalendar.export(List.of(task(a, null, "TODO"),
                        new Task(b, "Undated", "", null, null, "TODO", false, null, 0, 0)),
                List.of(new Event(c, summary, day, "1,2;3\\4\r\nEND:VEVENT", 0)));
        for (String line : ics.split("\r\n")) assertThat(line.getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(75);
        assertThat(ics.replace("\r\n ", "")).contains("SUMMARY:" + summary, "DTSTART;VALUE=DATE:20280228",
                "SUMMARY:Due: Review", "DESCRIPTION:1\\,2\\;3\\\\4\\nEND:VEVENT").doesNotContain("Undated");
        assertThat(ics).endsWith("END:VCALENDAR\r\n");
    }
}
