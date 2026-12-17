package dev.doc2tex;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "doc2tex.hosting.demo-mode=true")
class DemoInboxTest extends InboxIsolationTest {}

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "doc2tex.hosting.allowed-hosts=docs.example")
class HostedInboxTest extends InboxIsolationTest {}

abstract class InboxIsolationTest {
    @TempDir static Path storage;
    @LocalServerPort int port;

    @DynamicPropertySource static void properties(DynamicPropertyRegistry properties) {
        properties.add("doc2tex.data-dir", storage::toString);
    }

    @Test void rejectsEveryOperationBeforeOpeningStorage() {
        var client = RestClient.create("http://127.0.0.1:" + port + "/api");
        assertEquals(false, client.get().uri("/system").retrieve().body(Map.class).get("inboxEnabled"));
        for (var request : List.of(client.get().uri("/inbox"), client.get().uri("/inbox/deadlines.ics"), client.post().uri("/inbox"),
                client.get().uri("/inbox/one/original"), client.put().uri("/inbox/one"),
                client.delete().uri("/inbox/one?revision=0"))) {
            int status = request.exchange((req, res) -> res.getStatusCode().value());
            assertEquals(403, status, request.toString());
        }
        assertFalse(Files.exists(storage.resolve("inbox.mv.db")));
    }
}
