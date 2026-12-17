package dev.doc2tex.team;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Profile;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@EnabledIfEnvironmentVariable(named = "TEAM_TEST_DATABASE_URL", matches = "jdbc:postgresql:.*")
@ActiveProfiles("identity-test")
@SpringBootTest(classes = IdentityHttpTest.IdentityApp.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.config.name=identity-test",
                "spring.datasource.url=${TEAM_TEST_DATABASE_URL}",
                "spring.datasource.username=${TEAM_TEST_DATABASE_USER:postgres}",
                "spring.datasource.password=${TEAM_TEST_DATABASE_PASSWORD}",
                "team.jwt-secret=${random.uuid}",
                "management.health.rabbit.enabled=false"
        })
class IdentityHttpTest {
    @Configuration
    @Profile("identity-test")
    @EnableAutoConfiguration
    @Import({TeamSecurity.class, AuthController.class, AuthRateLimit.class, WorkspaceAccess.class, WorkspaceController.class})
    static class IdentityApp {}

    @LocalServerPort int port;
    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private final String password = UUID.randomUUID().toString();

    @Test
    void securityFiltersReturnJsonAndDenyOtherRoutes() throws Exception {
        get("/actuator/health", null, 200);
        assertThat(get("/api/me", null, 401).path("message").asString()).isNotBlank();
        assertThat(get("/api/workspaces", "invalid", 401).path("message").asString()).isNotBlank();
        call("POST", "/api/workspaces", null, Map.of("name", "private"), 401);
        get("/api/auth/other", null, 401);
        get("/actuator/env", null, 401);
    }

    @Test
    void normalizesEmailAndReturnsOnlyPublicFields() throws Exception {
        String email = UUID.randomUUID() + "@example.org";
        var session = register(email.toUpperCase(java.util.Locale.ROOT));
        var user = session.path("user");
        assertThat(user.propertyNames()).containsExactlyInAnyOrder("name", "email", "id");
        assertThat(user.path("email").asString()).isEqualTo(email);
        var login = call("POST", "/api/auth/login", null, Map.of("email", email, "password", password), 200);
        assertThat(get("/api/me", login.path("token").asString(), 200)).isEqualTo(user);
        String token = login.path("token").asString();
        int signature = token.lastIndexOf('.') + 1;
        String forged = token.substring(0, signature) + (token.charAt(signature) == 'A' ? 'B' : 'A')
                + token.substring(signature + 1);
        get("/api/me", forged, 401);
        call("POST", "/api/auth/register", null, Map.of("email", email, "name", "Duplicate", "password", password), 400);
        call("POST", "/api/auth/register", null, Map.of("email", "new@example.org", "name", "New",
                "password", "é".repeat(37)), 400);
        for (String address : new String[] {email, "unknown@example.org"}) {
            call("POST", "/api/auth/login", null, Map.of("email", address, "password", UUID.randomUUID().toString()), 401);
        }
    }

    @Test
    void membershipAndRevocationApplyToAlreadyIssuedTokens() throws Exception {
        var owner = register(UUID.randomUUID() + "@example.org");
        var other = register(UUID.randomUUID() + "@example.org");
        String ownerToken = owner.path("token").asString();
        String otherToken = other.path("token").asString();
        String otherId = other.at("/user/id").asString();
        String email = other.at("/user/email").asString();
        var workspace = call("POST", "/api/workspaces", ownerToken, Map.of("name", "Accounts"), 200);
        assertThat(workspace.path("role").asString()).isEqualTo("OWNER");
        String members = "/api/workspaces/" + workspace.path("id").asString() + "/members";
        assertThat(get("/api/workspaces", otherToken, 200).size()).isZero();
        get(members, otherToken, 403);
        call("POST", members, ownerToken, Map.of("email", email, "role", "OWNER"), 400);
        var invite = Map.of("email", email, "role", "REVIEWER");
        var added = call("POST", members, ownerToken, invite, 200);
        assertThat(added.path("id").asString()).isEqualTo(otherId);
        assertThat(get("/api/workspaces", otherToken, 200).at("/0/role").asString()).isEqualTo("REVIEWER");
        assertThat(get(members, otherToken, 200).size()).isEqualTo(2);
        call("POST", members, otherToken, invite, 403);
        call("DELETE", members + "/" + otherId, otherToken, null, 403);
        call("DELETE", members + "/" + owner.at("/user/id").asString(), ownerToken, null, 409);
        call("DELETE", members + "/" + otherId, ownerToken, null, 204);
        get(members, otherToken, 403);
        assertThat(get("/api/workspaces", otherToken, 200).size()).isZero();
        call("POST", members, ownerToken, Map.of("email", email, "role", "SUBMITTER"), 200);
        assertThat(get("/api/workspaces", otherToken, 200).at("/0/role").asString()).isEqualTo("SUBMITTER");
    }

    private JsonNode register(String email) throws Exception {
        return call("POST", "/api/auth/register", null, Map.of("email", email, "name", "Sam", "password", password), 200);
    }

    private JsonNode get(String path, String token, int status) throws Exception {
        return call("GET", path, token, null, status);
    }

    private JsonNode call(String method, String path, String token, Object body, int status) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        if (token != null) request.header("Authorization", "Bearer " + token);
        var response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as("%s %s", method, path).isEqualTo(status);
        assertThat(response.body()).doesNotContain(password, "password_hash");
        return response.body().isEmpty() ? null : json.readTree(response.body());
    }
}
