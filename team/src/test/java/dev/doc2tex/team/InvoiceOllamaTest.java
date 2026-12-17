package dev.doc2tex.team;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InvoiceOllamaTest {
    private final JsonMapper json = new JsonMapper();
    private final AtomicReference<String> request = new AtomicReference<>();
    private final String invoice = "Northwind Supplies\nBill ref: A-2048\nTotal: USD 10.00\nDue: 02/03/2027";
    private HttpServer server;
    private String origin;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        origin = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private void respond(String result) {
        server.createContext("/api/generate", exchange -> {
            try (exchange) {
                request.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                byte[] response = json.writeValueAsBytes(Map.of("response", result));
                exchange.sendResponseHeaders(200, response.length);
                exchange.getResponseBody().write(response);
            }
        });
        server.start();
    }

    private Extraction extract(String text) throws IOException {
        return new InvoiceExtractor(true, origin, "local-model").extract("bill.txt", text.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void acceptsOnlyMissingIdentityFieldsAndKeepsVerbatimEvidence() throws IOException {
        respond("""
                {"vendor":{"value":"Northwind Supplies","evidence":"Northwind Supplies"},
                 "invoiceNumber":{"value":"A-2048","evidence":"Bill ref: A-2048"},
                 "amount":999,"dueDate":"2027-03-02"}
                """);
        Extraction result = extract(invoice);
        var body = json.readTree(request.get());
        assertThat(body.path("model").asString()).isEqualTo("local-model");
        assertThat(body.path("think").isBoolean()).isTrue();
        assertThat(body.path("think").asBoolean()).isFalse();
        assertThat(body.path("prompt").asString()).isEqualTo(invoice);
        assertThat(body.has("tools")).isFalse();
        assertThat(result.method()).isEqualTo("TEXT+AI");
        assertThat(result.vendor()).isEqualTo("Northwind Supplies");
        assertThat(result.invoiceNumber()).isEqualTo("A-2048");
        assertThat(result.evidence()).containsEntry("vendor", "Northwind Supplies")
                .containsEntry("invoiceNumber", "Bill ref: A-2048");
        assertThat(result.amount()).isEqualByComparingTo("10");
        assertThat(result.dueDate()).isNull();
        assertThat(extract("Vendor: Original\n" + invoice).vendor()).isEqualTo("Original");
        assertThat(extract("Vendor: A\nVendor: B\n" + invoice).vendor()).isNull();
    }

    @Test
    void usesOriginalEvidenceEvenIfModelMisattributesItAndRejectsAmbiguousMatches() throws IOException {
        respond("""
                {"vendor":{"value":"Alpine Studio","evidence":"Bill ref: A-2048"}}
                """);
        var item = extract("Company: Alpine Studio\nBill ref: A-2048");
        assertThat(item.vendor()).isEqualTo("Alpine Studio");
        assertThat(item.evidence()).containsEntry("vendor", "Company: Alpine Studio");
        assertThat(extract("Company: Alpine Studio\nBill to: Alpine Studio").vendor()).isNull();
    }

    @Test
    void rejectsHallucinationsAndPartialLines() throws IOException {
        respond("""
                {"vendor":{"value":"Supplies","evidence":"Supplies"},
                 "invoiceNumber":{"value":"FAKE-1","evidence":"Bill ref: A-2048"}}
                """);
        Extraction result = extract(invoice);
        assertThat(result.method()).isEqualTo("TEXT");
        assertThat(result.vendor()).isNull();
        assertThat(result.invoiceNumber()).isNull();
    }

    @Test
    void fallsBackOnInvalidResponseAndSkipsCompleteOrDisabledRequests() throws IOException {
        respond("not json");
        new InvoiceExtractor(false, origin, "test").extract("bill.md", invoice.getBytes(StandardCharsets.UTF_8));
        extract("Vendor: One\nInvoice number: A12");
        assertThat(request.get()).isNull();
        Extraction result = extract(invoice);
        assertThat(request.get()).isNotNull();
        assertThat(result.method()).isEqualTo("TEXT");
        assertThat(result.amount()).isEqualByComparingTo("10");
    }

    @Test
    void rejectsExternalOriginsAndDoesNotFollowRedirects() throws IOException {
        assertThatThrownBy(() -> new InvoiceExtractor(true, "http://localhost@example.com", "test"))
                .isInstanceOf(IllegalArgumentException.class);
        server.createContext("/api/generate", exchange -> {
            try (exchange) {
                exchange.getResponseHeaders().set("Location", origin + "/redirect");
                exchange.sendResponseHeaders(307, -1);
            }
        });
        server.createContext("/redirect", exchange -> {
            request.set("followed redirect");
            exchange.close();
        });
        server.start();
        assertThat(extract(invoice).method()).isEqualTo("TEXT");
        assertThat(request.get()).isNull();
    }
}
