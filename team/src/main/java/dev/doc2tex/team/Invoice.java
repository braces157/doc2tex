package dev.doc2tex.team;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Currency;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

record Invoice(UUID id, String filename, Instant createdAt, Instant updatedAt, UUID submittedBy,
               String submitterName, Status status, long revision, String vendor, String invoiceNumber,
               @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal amount, String currency,
               LocalDate dueDate, String method, String error, UUID duplicateId,
               @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal extractedAmount, String extractedCurrency,
               boolean uploaderRemoved) {
    enum Status { QUEUED, PROCESSING, DRAFT, IN_REVIEW, APPROVED, REJECTED, FAILED }
    enum Action { EDIT, SUBMIT, APPROVE, REJECT, RETRY }
    record Upload(Invoice item, boolean duplicate) {}
    record Event(String action, String actor, UUID actorId, long revision, Instant at, String comment,
                 Map<String, String> fields) {}
    record Page(List<Invoice> items, long total, Map<String, Long> counts) {}
    record Detail(@JsonUnwrapped Invoice item, String text, Map<String,String> evidence, List<Event> events) {}
    record Original(String filename, byte[] bytes) {}
    record Decision(@NotNull @PositiveOrZero Long revision, @Size(max = 1000) String comment) {
        String reason() { return comment == null ? "" : comment.strip(); }
    }
    record Edit(@NotNull @PositiveOrZero Long revision, @Size(max = 160) String vendor,
                @Size(max = 80) String invoiceNumber, @Positive @Digits(integer = 14, fraction = 2) BigDecimal amount,
                @Pattern(regexp = "[a-zA-Z]{3}") String currency, LocalDate dueDate) {}

    static String clean(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    static String key(String value) {
        if (value == null) return null;
        return clean(Normalizer.normalize(value, Normalizer.Form.NFKC)
                .toUpperCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{M}\\p{N}]", ""));
    }

    static String currencyCode(String value) {
        if (clean(value) == null) return null;
        try { return Currency.getInstance(value.toUpperCase(Locale.ROOT)).getCurrencyCode(); }
        catch (IllegalArgumentException invalid) { return null; }
    }

    @JsonProperty("paymentChanged")
    boolean paymentChanged() {
        return (extractedAmount != null && amount != null && extractedAmount.compareTo(amount) != 0)
                || (extractedCurrency != null && currency != null && !extractedCurrency.equals(currency));
    }

    Status transition(Action action, Member actor, long expected, String reason) {
        boolean author = submittedBy.equals(actor.id());
        boolean reviewing = action == Action.APPROVE || action == Action.REJECT;
        if (reviewing && (author || !List.of("OWNER", "REVIEWER").contains(actor.role()))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "A different reviewer or owner must decide this invoice.");
        }
        if (!reviewing && !author) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the uploader can edit or submit this invoice.");
        }
        if (expected != revision) throw conflict();
        return switch (action) {
            case EDIT, SUBMIT -> {
                if (status != Status.DRAFT && status != Status.REJECTED) throw conflict();
                if (action == Action.EDIT) yield Status.DRAFT;
                if (key(vendor) == null || key(invoiceNumber) == null || amount == null || currency == null || dueDate == null) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Confirm all five invoice fields before submitting.");
                }
                if (duplicateId != null) throw duplicate();
                yield Status.IN_REVIEW;
            }
            case APPROVE, REJECT -> {
                if (status != Status.IN_REVIEW) throw conflict();
                if (action == Action.REJECT && reason.isBlank()) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Explain what the uploader needs to correct.");
                }
                if (action == Action.APPROVE && paymentChanged() && reason.isBlank()) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Explain why you accept the changed amount or currency.");
                }
                yield action == Action.APPROVE ? Status.APPROVED : Status.REJECTED;
            }
            case RETRY -> {
                if (status != Status.FAILED) throw conflict();
                yield Status.QUEUED;
            }
        };
    }

    static ResponseStatusException conflict() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "This invoice changed. Reopen it to check its current status.");
    }

    static ResponseStatusException duplicate() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "This vendor and invoice number are already in review or approved.");
    }
}
