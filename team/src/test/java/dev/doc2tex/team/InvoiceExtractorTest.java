package dev.doc2tex.team;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InvoiceExtractorTest {
    private final InvoiceExtractor extractor = new InvoiceExtractor(false, "", "");

    private Extraction extract(String text) throws IOException {
        return extractor.extract("bill.txt", text.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void extractsTypedFieldsWithSourceLines() throws IOException {
        String source = """
                Vendor: Northwind Supplies
                Invoice number: INV-2048
                Due date: 2027-01-15
                Subtotal: USD 1,000.00
                Total: USD 1,250.00
                """;
        Extraction result = extract(source);
        assertThat(result.method()).isEqualTo("TEXT");
        assertThat(result.text()).isEqualTo(source);
        assertThat(result.vendor()).isEqualTo("Northwind Supplies");
        assertThat(result.invoiceNumber()).isEqualTo("INV-2048");
        assertThat(result.dueDate()).isEqualTo(LocalDate.of(2027, 1, 15));
        assertThat(result.amount()).isEqualByComparingTo("1250.00");
        assertThat(result.currency()).isEqualTo("USD");
        assertThat(result.evidence()).hasSize(5)
                .containsEntry("vendor", "Vendor: Northwind Supplies")
                .containsEntry("invoiceNumber", "Invoice number: INV-2048")
                .containsEntry("amount", "Total: USD 1,250.00")
                .containsEntry("currency", "Total: USD 1,250.00")
                .containsEntry("dueDate", "Due date: 2027-01-15");
    }

    @Test
    void readsUtf8MarkdownAndDecimalCommas() throws IOException {
        String source = "\uFEFF**Supplier:** Café AG\r\nInvoice #A-004\r\nAmount Due: 1.234,50 EUR";
        Extraction result = extractor.extract("bill.MD", source.getBytes(StandardCharsets.UTF_8));
        assertThat(result.vendor()).isEqualTo("Café AG");
        assertThat(result.invoiceNumber()).isEqualTo("A-004");
        assertThat(result.amount()).isEqualByComparingTo("1234.50");
        assertThat(result.currency()).isEqualTo("EUR");
        assertThat(result.dueDate()).isNull();
        assertThat(result.evidence().values()).allMatch(source::contains);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Subtotal: 123.00\nTax: 1.00", "Total: 100.00\nTotal: 200.00",
            "Total: USD 5.00\nBalance due: EUR 5.00", "Total: 1,250", "Total: 1.2.3",
            "Total: 123.45 or 98.76", "Total: $12,34.00", "Total: USD 2.00 EUR", "Total: 12**34"})
    void leavesUncertainAmountsForReview(String source) throws IOException {
        Extraction result = extract(source);
        assertThat(result.text()).isEqualTo(source);
        assertThat(result.amount()).isNull();
        assertThat(result.currency()).isNull();
        assertThat(result.evidence()).isEmpty();
    }

    @Test
    void doesNotGuessDollarCurrencyOrReadOtherDates() throws IOException {
        Extraction result = extract("Total: $50.00\nInvoice date: 2027-01-01\nDue date: 03/04/2027");
        assertThat(result.amount()).isEqualByComparingTo("50");
        assertThat(result.currency()).isNull();
        assertThat(result.dueDate()).isNull();
        assertThat(result.evidence()).containsOnlyKeys("amount");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Due date: 2027-02-29", "Due: 2027-02-10\nDue: 2027-03-10"})
    void rejectsInvalidOrConflictingDates(String text) throws IOException {
        assertThat(extract(text).dueDate()).isNull();
    }

    @Test
    void limitsTextWithoutInventingAFieldAtTheCutoff() throws IOException {
        String source = "Vendor: Café\n" + "a".repeat(99_976) + "\nTotal: 12345678.90";
        Extraction result = extract(source);
        assertThat(result.text()).hasSize(100_000).isEqualTo(source.substring(0, 100_000));
        assertThat(result.vendor()).isEqualTo("Café");
        assertThat(result.amount()).isNull();
    }

    @Test
    void rejectsUnreadableInput() {
        assertThatThrownBy(() -> extractor.extract("bill.txt", new byte[]{(byte) 0xff}))
                .isInstanceOf(IOException.class);
        assertThatThrownBy(() -> extract("Test\0bad")).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> extractor.extract("bill.zip", new byte[1])).isInstanceOf(IOException.class);
    }
}
