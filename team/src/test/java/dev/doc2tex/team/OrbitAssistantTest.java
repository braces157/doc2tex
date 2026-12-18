package dev.doc2tex.team;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

class OrbitAssistantTest {
    private final UUID workspace = UUID.randomUUID();
    private final UUID project = UUID.randomUUID();
    private final ProjectAccess access = mock(ProjectAccess.class);
    private final OrbitSearch search = mock(OrbitSearch.class);
    private final OrbitSearch.Source source = new OrbitSearch.Source("note", UUID.randomUUID(),
            "Launch brief", "Delivery on Friday");
    private final AtomicInteger calls = new AtomicInteger();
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

    private OrbitAssistant local(String claim) {
        server.createContext("/api/generate", exchange -> {
            try (exchange) {
                exchange.getRequestBody().readAllBytes();
                String result = calls.getAndIncrement() % 2 == 0
                        ? "{\"keywords\":[\"delivery\",\"https://invalid\",\"launch\"]}" : claim;
                byte[] bytes = new JsonMapper().writeValueAsBytes(Map.of("response", result));
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        when(search.search(workspace, project, List.of("launch"), List.of("delivery"))).thenReturn(List.of(source));
        return new OrbitAssistant(access, search, true, origin, "test", "");
    }

    private OrbitAssistant.Answer ask(OrbitAssistant assistant, boolean local) {
        return assistant.ask(workspace, project, new OrbitAssistant.Question("When is the launch?", local));
    }

    @Test
    void fallsBackForAnIdentifierInsteadOfAPerson() {
        var assistant = local("""
                {"claims":[{"text":"PO-872","source":1,"quote":"Refer to PO-872."}]}
                """);
        var receipt = new OrbitSearch.Source("file", source.id(), "Freight", "Refer to PO-872.");
        when(search.search(eq(workspace), eq(project), anyList(), anyList())).thenReturn(List.of(receipt));
        var result = assistant.ask(workspace, project, new OrbitAssistant.Question("Who approved this order?", true));
        assertThat(result.mode()).isEqualTo("fallback");
        assertThat(result.sources()).containsExactly(receipt);
    }

    @Test
    void checksExpectedTypesInBothLanguagesWithoutBlockingNormalValues() {
        assertThat(OrbitAssistantModel.mismatchedAnswer("Ai quản lý phòng họp?", "R-91")).isTrue();
        assertThat(OrbitAssistantModel.mismatchedAnswer("Who runs the event?", "Mai Phan")).isFalse();
        assertThat(OrbitAssistantModel.mismatchedAnswer("How long is the lease?", "12/04/2027")).isTrue();
        assertThat(OrbitAssistantModel.mismatchedAnswer("Bảo hành bao lâu?", "2028-04-01")).isTrue();
        assertThat(OrbitAssistantModel.mismatchedAnswer("Bảo hành bao lâu?", "12 tháng")).isFalse();
        assertThat(OrbitAssistantModel.mismatchedAnswer("When is the payment due?", "2028-04-01")).isFalse();
        assertThat(OrbitAssistantModel.mismatchedAnswer("What is the door code?", "door code")).isTrue();
        assertThat(OrbitAssistantModel.mismatchedAnswer("What is the door code?", "provided at reception")).isTrue();
        assertThat(OrbitAssistantModel.mismatchedAnswer("What is the door code?", "3542")).isFalse();
        assertThat(OrbitAssistantModel.mismatchedAnswer("Mã nhận đồ là gì?", "XQ-71")).isFalse();
    }

    @Test
    void expandsQueriesAndCitesOnlyRealPassages() {
        var result = ask(local("""
                {"claims":[{"text":"Friday.","source":1,"quote":"on Friday"}]}
                """), true);
        assertThat(result.expanded()).containsExactly("delivery");
        assertThat(result.sources()).containsExactly(source);
        assertThat(result.claims()).containsExactly(new OrbitAssistant.Claim("Friday.", 1));
        assertThat(result.mode()).isEqualTo("local");
    }

    @Test
    void keepsSupersededDatesInContextInsteadOfPresentingThemAsCurrent() {
        var assistant = local("""
                {"claims":[{"text":"Friday","source":1,"quote":"Delivery on Friday"}]}
                """);
        for (String change : List.of("Delivery on Friday was rescheduled to Monday.",
                "Delivery on Friday. Đính chính ngày giao hàng là thứ Hai.")) {
            var updated = new OrbitSearch.Source("note", source.id(), source.title(), change);
            when(search.search(workspace, project, List.of("launch"), List.of("delivery"))).thenReturn(List.of(updated));
            var result = ask(assistant, true);
            assertThat(result.mode()).isEqualTo("review");
            assertThat(result.claims()).containsExactly(new OrbitAssistant.Claim(change, 1));
        }
    }

    @Test
    void rejectsNoteHeadingsAsEvidence() {
        var result = ask(local("""
                {"claims":[{"text":"Launch brief","source":1,"quote":"Launch brief"}]}
                """), true);
        assertThat(result.mode()).isEqualTo("fallback");
    }

    @Test
    void anUnrelatedAnswerCannotBorrowTheCredibilityOfARealQuote() {
        var result = ask(local("""
                {"claims":[{"text":"Sunday.","source":1,"quote":"Delivery on Friday"}]}
                """), true);
        assertThat(result.claims().getFirst().text()).isEqualTo("Delivery on Friday");
    }

    @Test
    void fallsBackForInventedEvidenceAndLinks() {
        var result = ask(local("""
                {"claims":[{"text":"Sunday","source":1,"quote":"on Sunday"},
                           {"text":"https://invalid","source":99,"quote":"on Friday"}]}
                """), true);
        assertThat(result.mode()).isEqualTo("fallback");
        assertThat(result.claims().getFirst().text()).contains("Friday").doesNotContain("Sunday", "https");
    }

    @Test
    void rejectsModelSuppliedNavigationEvenWithARealQuote() {
        var result = ask(local("""
                {"claims":[{"text":"https://invalid","source":1,"quote":"on Friday"}]}
                """), true);
        assertThat(result.mode()).isEqualTo("fallback");
    }

    @Test
    void searchWorksWithoutOptInOrModelAndRejectsForeignProjectsFirst() {
        var assistant = local("");
        when(search.search(workspace, project, List.of("launch"), List.of())).thenReturn(List.of(source));
        assertThat(ask(assistant, false).sources()).containsExactly(source);
        var disabled = new OrbitAssistant(access, search, false, origin, "test", "");
        assertThat(ask(disabled, true).mode()).isEqualTo("disabled");
        when(access.require(workspace, project)).thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND));
        assertThatThrownBy(() -> ask(assistant, true)).isInstanceOf(ResponseStatusException.class);
        assertThat(calls.get()).isZero();
    }

    @Test
    void rejectsNonLocalOriginAndUsesKeywordResultsAfterModelFailure() {
        assertThatThrownBy(() -> new OrbitAssistantModel("http://localhost@example.com", "test"))
                .isInstanceOf(IllegalArgumentException.class);
        when(search.search(workspace, project, List.of("launch"), List.of())).thenReturn(List.of(source));
        server.start();
        var result = ask(new OrbitAssistant(access, search, true, origin, "test", ""), true);
        assertThat(result.mode()).isEqualTo("fallback");
        assertThat(result.sources()).containsExactly(source);
    }
}
