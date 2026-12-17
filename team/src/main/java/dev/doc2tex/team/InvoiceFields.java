package dev.doc2tex.team;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.Currency;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

final class InvoiceFields {
    private static final Pattern VENDOR = label("(?:vendor|supplier|seller)(?:\\s+name)?|issued by|from");
    private static final Pattern NUMBER = label("invoice\\s*(?:number|no\\.?|id|#)|inv\\.?\\s*(?:no\\.?|#)|invoice(?=\\s*:)");
    private static final Pattern DUE = label("(?:payment\\s+)?due(?:\\s+date|\\s+on)?|pay by");
    private static final Pattern TOTAL = label("(?:grand\\s+|invoice\\s+)?total(?:\\s+(?:amount|due))?"
            + "|(?:amount|balance)\\s+due|amount payable");
    private static final Pattern IDENTIFIER = Pattern.compile("[\\p{L}\\d][\\p{L}\\d._/-]{0,79}");
    private static final Pattern PRICE = Pattern.compile(
            "(?i)([a-z]{3}|[$€£])?\\s*(\\d{1,15}(?:[.,]\\d{1,2})?"
            + "|\\d{1,3}(?:,\\d{3}){1,4}\\.\\d{2}|\\d{1,3}(?:\\.\\d{3}){1,4},\\d{2})\\s*([a-z]{3}|[$€£])?");

    private final Field<String> vendor = new Field<>();
    private final Field<String> number = new Field<>();
    private final Field<LocalDate> due = new Field<>();
    private final Field<Money> total = new Field<>();

    private static Pattern label(String names) {
        return Pattern.compile("(?i)^(?:" + names + ")(?:\\s*[:：]\\s*|\\s+|(?<=#))(.+)$");
    }

    void read(String source) {
        if (source.length() > 512) {
            return;
        }
        String line = source.strip().replaceFirst("^\\*\\*([^*]+)\\*\\*", "$1");
        var seller = VENDOR.matcher(line);
        var id = NUMBER.matcher(line);
        var date = DUE.matcher(line);
        var price = TOTAL.matcher(line);
        if (seller.matches()) {
            vendor.add(vendorName(seller.group(1)), source);
        } else if (id.matches()) {
            number.add(invoiceId(id.group(1)), source);
        } else if (date.matches()) {
            try {
                due.add(LocalDate.parse(date.group(1)), source);
            } catch (DateTimeException e) {
                due.add(null, source);
            }
        } else if (price.matches()) {
            total.add(money(price.group(1)), source);
        }
    }

    boolean needsIdentity() {
        return vendor.source == null || number.source == null;
    }

    record Candidate(String value, String evidence) {
        String prefix() {
            String line = evidence.strip();
            return line.substring(0, line.length() - value.length()).strip();
        }
    }

    boolean enrich(Candidate seller, Candidate id) {
        boolean changed = false;
        if (vendor.source == null && seller != null && vendorName(seller.value()) != null
                && seller.prefix().matches("(?i)(?:bill(?:ed)? from|company|issuer|merchant|sold by)?\\s*:?")
                && !seller.value().contains(":")) {
            vendor.add(seller.value(), seller.evidence());
            changed = true;
        }
        if (number.source == null && id != null && invoiceId(id.value()) != null
                && id.prefix().matches("(?i)(?:invoice|bill|inv\\.?)(?:\\s+(?:ref(?:erence)?|id|number|no\\.?))?\\s*[:#]?")) {
            number.add(id.value(), id.evidence());
            changed = true;
        }
        return changed;
    }

    private static String vendorName(String value) {
        return value.length() <= 200 && value.codePoints().anyMatch(Character::isLetter) ? value : null;
    }

    private static String invoiceId(String value) {
        return IDENTIFIER.matcher(value).matches() && value.chars().anyMatch(Character::isDigit) ? value : null;
    }

    private record Money(BigDecimal amount, String currency) {}

    private static Money money(String raw) {
        var price = PRICE.matcher(raw);
        if (!price.matches() || price.group(1) != null && price.group(3) != null) {
            return null;
        }
        String unit = price.group(1) != null ? price.group(1) : price.group(3);
        String currency;
        try {
            currency = switch (unit) {
                case null -> null;
                case "$" -> null;
                case "€" -> "EUR";
                case "£" -> "GBP";
                default -> Currency.getInstance(unit.toUpperCase(Locale.ROOT)).getCurrencyCode();
            };
        } catch (IllegalArgumentException e) {
            return null;
        }
        String value = price.group(2);
        String decimal = value.lastIndexOf(',') > value.lastIndexOf('.')
                ? value.replace(".", "").replace(',', '.') : value.replace(",", "");
        return new Money(new BigDecimal(decimal).setScale(2), currency);
    }

    Extraction result(String text, String method) {
        Map<String, String> evidence = new HashMap<>();
        String name = vendor.value("vendor", evidence);
        String id = number.value("invoiceNumber", evidence);
        LocalDate date = due.value("dueDate", evidence);
        Money money = total.value("amount", evidence);
        if (money != null && money.currency() != null) {
            evidence.put("currency", evidence.get("amount"));
        }
        return new Extraction(text, method, name, id, money == null ? null : money.amount(),
                money == null ? null : money.currency(), date, evidence);
    }

    private static final class Field<T> {
        private T value;
        private String source;

        void add(T candidate, String line) {
            if (source == null) {
                value = candidate;
                source = line;
            } else if (value != null && !value.equals(candidate)) {
                value = null;
            }
        }

        T value(String key, Map<String, String> evidence) {
            if (value != null) {
                evidence.put(key, source);
            }
            return value;
        }
    }
}
