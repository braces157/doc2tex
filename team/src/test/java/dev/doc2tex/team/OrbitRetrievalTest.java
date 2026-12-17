package dev.doc2tex.team;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.doc2tex.team.OrbitSearch.Source;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.IntStream;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

class OrbitRetrievalTest {
    private static final JsonMapper JSON = new JsonMapper();
    private static final String QUESTION = "Địa điểm tổ chức ở đâu?";
    private final UUID workspace = UUID.randomUUID();
    private final UUID project = UUID.randomUUID();
    private final ProjectAccess access = mock(ProjectAccess.class);
    private final OrbitSearch search = mock(OrbitSearch.class);
    private final Source file = new Source("file", UUID.randomUUID(), "Agenda.pdf", "Meet in Birch Pavilion.");
    private final Source note = new Source("note", UUID.randomUUID(), "Booking", "Venue reserved for Friday.");
    private final List<List<String>> requests = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private String origin;
    private OrbitAssistant assistant;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        origin = "http://127.0.0.1:" + server.getAddress().getPort();
        assistant = new OrbitAssistant(access, search, true, origin, "chat", "qwen3-embedding:0.6b");
        when(search.candidates(workspace, project)).thenReturn(List.of(file, note));
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private static void respond(HttpExchange exchange, Object body) throws IOException {
        try (exchange) {
            byte[] bytes = JSON.writeValueAsBytes(body);
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
        }
    }

    private void embeddings() {
        server.createContext("/api/embed", exchange -> {
            var request = JSON.readTree(exchange.getRequestBody().readAllBytes());
            var input = new ArrayList<String>();
            for (var text : request.path("input")) input.add(text.asString());
            requests.add(input);
            if (!"qwen3-embedding:0.6b".equals(request.path("model").asString(""))) {
                respond(exchange, Map.of());
                return;
            }
            var vectors = input.stream().map(text -> {
                if (text.equals(QUESTION) || text.contains("Birch Pavilion")) return List.of(2, 0);
                if (text.contains("Venue")) return List.of(4, 3);
                return List.of(0, 1);
            }).toList();
            respond(exchange, Map.of("embeddings", vectors));
        });
    }

    private OrbitAssistant.Answer ask(UUID id) {
        return assistant.ask(workspace, id, new OrbitAssistant.Question(QUESTION, true));
    }

    @Test
    void findsTheBestFilePassageAndANoteWithoutKeywordOverlapEvenIfExpansionFails() {
        embeddings();
        var first = new Source("file", file.id(), file.title(), "Venue selection underway.");
        when(search.candidates(workspace, project)).thenReturn(List.of(first, note, file));
        server.createContext("/api/generate", exchange -> {
            var request = JSON.readTree(exchange.getRequestBody().readAllBytes());
            String result = request.path("format").isObject() ? """
                    {"claims":[{"source":1,"quote":"Meet in Birch Pavilion.","text":"Birch Pavilion"}]}
                    """ : "{}";
            respond(exchange, Map.of("response", result));
        });
        var answer = ask(project);
        assertThat(answer.semantic()).isTrue();
        assertThat(answer.mode()).isEqualTo("local");
        assertThat(answer.expanded()).isEmpty();
        assertThat(answer.sources()).containsExactly(file, note);
        assertThat(answer.claims()).containsExactly(new OrbitAssistant.Claim("Birch Pavilion", 1));
        var result = JSON.readTree(JSON.writeValueAsBytes(answer));
        assertThat(result.path("semantic").asBoolean()).isTrue();
        assertThat(result.path("sources").get(0).propertyNames()).containsExactlyInAnyOrder("kind", "id", "title", "snippet");
    }

    @Test
    void retainsDirectMatchesAndRejectsInventedSemanticClaims() {
        embeddings();
        var direct = new Source("task", file.id(), "Địa điểm", "Địa điểm tổ chức đã được xác nhận.");
        var other = new Source("event", UUID.randomUUID(), "Lịch", "Tổ chức cuộc họp.");
        when(search.search(eq(workspace), eq(project), anyList(), anyList())).thenReturn(List.of(direct, other, note));
        server.createContext("/api/generate", exchange -> respond(exchange, Map.of("response", """
                {"keywords":[],"claims":[{"source":2,"text":"Oak Hall","quote":"Meet in Oak Hall."}]}
                """)));
        var answer = ask(project);
        assertThat(answer.semantic()).isTrue();
        assertThat(answer.mode()).isEqualTo("fallback");
        assertThat(answer.sources()).containsExactly(direct, file, note, other);
        assertThat(answer.claims().get(1)).isEqualTo(new OrbitAssistant.Claim("Agenda.pdf · Meet in Birch Pavilion.", 2));
    }

    @Test
    void cachesOnlyUnchangedPassagesWithinTheProjectAndNeverReturnsDeletedText() {
        embeddings();
        var edited = new Source("file", file.id(), file.title(), "Cancelled.");
        var other = UUID.randomUUID();
        when(search.candidates(workspace, other)).thenReturn(List.of(file));
        assertThat(ask(project).sources()).containsExactly(file, note);
        assertThat(ask(project).sources()).containsExactly(file, note);
        when(search.candidates(workspace, project)).thenReturn(List.of(edited));
        var noMatch = ask(project);
        assertThat(noMatch.sources()).isEmpty();
        assertThat(noMatch.mode()).isEqualTo("no_matches");
        assertThat(noMatch.semantic()).isTrue();
        assertThat(ask(other).sources()).containsExactly(file);
        assertThat(requests).containsExactly(
                List.of(QUESTION, "Agenda.pdf\nMeet in Birch Pavilion.", "Booking\nVenue reserved for Friday."),
                List.of(QUESTION), List.of(QUESTION, "Agenda.pdf\nCancelled."),
                List.of(QUESTION, "Agenda.pdf\nMeet in Birch Pavilion."));
    }

    @Test
    void missingEmbeddingEndpointDoesNotPreventVerifiedKeywordAnswers() {
        when(search.search(eq(workspace), eq(project), anyList(), anyList())).thenReturn(List.of(file));
        server.createContext("/api/generate", exchange -> respond(exchange, Map.of("response", """
                {"keywords":["meet"],"claims":[{"source":1,"quote":"Meet in Birch Pavilion.","text":"Birch Pavilion"}]}
                """)));
        var answer = ask(project);
        assertThat(answer.mode()).isEqualTo("local");
        assertThat(answer.semantic()).isFalse();
        assertThat(answer.sources()).containsExactly(file);
        assertThat(answer.expanded()).containsExactly("meet");
        assertThat(answer.claims()).containsExactly(new OrbitAssistant.Claim("Birch Pavilion", 1));
    }

    @Test
    void capsBatchesAndFindsLatePassages() {
        embeddings();
        var candidates = new ArrayList<>(IntStream.range(0, 47)
                .mapToObj(i -> new Source("note", UUID.randomUUID(), "Other", "Unrelated " + i)).toList());
        candidates.add(file);
        when(search.candidates(workspace, project)).thenReturn(candidates);
        assertThat(ask(project).sources()).containsExactly(file);
        assertThat(requests).allSatisfy(batch -> assertThat(batch).hasSizeLessThanOrEqualTo(16));
    }

    @ParameterizedTest
    @ValueSource(strings = {"[]", "[[1,0],[1,0],[0,0]]", "[[1,0],[1,0],[1]]", "[[1,0],[1,0],[1,\"0\"]]"})
    void malformedBatchesLeaveKeywordSearchIntact(String rows) {
        when(search.search(eq(workspace), eq(project), anyList(), anyList())).thenReturn(List.of(note));
        server.createContext("/api/embed", exchange -> respond(exchange, Map.of("embeddings", JSON.readTree(rows))));
        var answer = ask(project);
        assertThat(answer.mode()).isEqualTo("fallback");
        assertThat(answer.semantic()).isFalse();
        assertThat(answer.sources()).containsExactly(note);
    }

    @Test
    void requiresLocalOptInConfiguredModelAndProjectAccess() {
        embeddings();
        var plain = assistant.ask(workspace, project, new OrbitAssistant.Question(QUESTION, false));
        assertThat(plain.semantic()).isFalse();
        assistant = new OrbitAssistant(access, search, true, origin, "chat", "  ");
        assertThat(ask(project).semantic()).isFalse();
        assistant = new OrbitAssistant(access, search, false, origin, "chat", "qwen3-embedding:0.6b");
        assertThat(ask(project).mode()).isEqualTo("disabled");
        assistant = new OrbitAssistant(access, search, true, origin, "chat", "qwen3-embedding:0.6b");
        when(access.require(workspace, project)).thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND));
        assertThatThrownBy(() -> ask(project)).isInstanceOf(ResponseStatusException.class);
        assertThat(requests).isEmpty();
        assertThatThrownBy(() -> new OrbitEmbeddings("http://127.0.0.1@example.com", "test"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
