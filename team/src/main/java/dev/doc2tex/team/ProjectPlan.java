package dev.doc2tex.team;

import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

record ProjectPlan(
        @NotBlank @Size(max=100) String name,
        @NotBlank @Size(max=2000) String goal,
        @NotNull @Pattern(regexp="[A-Z]{3}") String currency,
        @NotNull @PositiveOrZero @Digits(integer=12,fraction=2) @JsonFormat(shape=JsonFormat.Shape.STRING) BigDecimal budget,
        @NotNull LocalDate startDate, @NotNull LocalDate endDate,
        @NotNull @Size(max=50) List<@NotNull @Valid Task> tasks,
        @NotNull @Size(max=25) List<@NotNull @Valid Event> events,
        @NotNull @Size(max=25) List<@NotNull @Valid Allocation> allocations,
        @NotNull @Size(max=20) List<@NotBlank @Pattern(regexp="[a-z0-9-]{1,32}") String> channels,
        @NotNull @Size(max=100) String formTitle,
        @NotNull @Size(max=12) List<@NotBlank @Size(max=160) String> questions,
        boolean followUp,
        @NotNull @Size(max=10000) String brief,
        @Size(max=100) String source,
        Boolean weekdaysOnly) {

    record Task(@NotBlank @Size(max=140) String title, LocalDate dueDate, UUID assigneeId, boolean milestone,
                Integer dependsOn) {}

    // Draft references are one-based task numbers. Only creation assigns database IDs.
    static List<Integer> prerequisiteOrder(List<Task> tasks) {
        var ordered = new LinkedHashSet<Integer>();
        for (int number = 1; number <= tasks.size(); number++) {
            var path = new LinkedHashSet<Integer>();
            Integer next = number;
            while (next != null && !ordered.contains(next)) {
                if (next < 1 || next > tasks.size()) throw ProjectController.invalid("Choose a prerequisite in this plan.");
                if (!path.add(next)) throw ProjectController.invalid("Task " + next + " is part of a dependency cycle.");
                next = tasks.get(next - 1).dependsOn();
            }
            ordered.addAll(path.reversed());
        }
        return List.copyOf(ordered);
    }

    record Event(@NotBlank @Size(max=140) String title, @NotNull LocalDate date) {}
    record Allocation(@NotBlank @Size(max=60) String category,
                      @NotNull @Positive @Digits(integer=12,fraction=2) @JsonFormat(shape=JsonFormat.Shape.STRING) BigDecimal amount) {}
}
