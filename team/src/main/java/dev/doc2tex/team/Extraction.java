package dev.doc2tex.team;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;

public record Extraction(String text, String method, String vendor, String invoiceNumber, BigDecimal amount,
                         String currency, LocalDate dueDate, Map<String, String> evidence) {
    public Extraction {
        evidence = Map.copyOf(evidence);
    }
}
