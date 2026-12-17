package dev.doc2tex.team;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

@RestController
@RequestMapping("/api/workspaces/{workspaceId}/projects/{projectId}/integrations")
class ProjectIntegrations {
    record Issue(String repository, long number, String title) {}
    record Import(@NotBlank @Pattern(regexp="[a-zA-Z0-9_-][a-zA-Z0-9_.-]{0,99}/[a-zA-Z0-9_-][a-zA-Z0-9_.-]{0,99}") String repository,
                  @Min(1) long number, @NotBlank @Size(max=160) String title) {}
    record Post(@NotBlank @Size(max=1800) String text) {}

    private final ProjectAccess access;
    private final JdbcClient db;
    private final JsonMapper json;
    private final URI webhook;
    private final UUID discordWorkspace;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();

    ProjectIntegrations(ProjectAccess access, JdbcClient db, JsonMapper json,
                        @Value("${orbit.discord-webhook:}") String hook, @Value("${orbit.discord-workspace:}") String workspace) {
        this.access = access;
        this.db = db;
        this.json = json;
        this.webhook = hook.matches("https://discord\\.com/api/webhooks/[0-9]+/[\\w.-]+") ? URI.create(hook) : null;
        this.discordWorkspace = workspace.isBlank() ? null : UUID.fromString(workspace);
    }

    @GetMapping
    Map<String, Boolean> enabled(@PathVariable UUID workspaceId, @PathVariable UUID projectId) {
        return Map.of("discord", discordAllowed(workspaceId, access.require(workspaceId, projectId)));
    }

    private boolean discordAllowed(UUID workspaceId, Member actor) {
        return webhook != null && workspaceId.equals(discordWorkspace) && actor.role().equals("OWNER");
    }

    @PostMapping("/discord")
    Map<String,Boolean> send(@PathVariable UUID workspaceId, @PathVariable UUID projectId, @Valid @RequestBody Post post) {
        var member = access.require(workspaceId, projectId);
        if (!discordAllowed(workspaceId, member)) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Discord is not configured for this owner.");
        var data = json.writeValueAsBytes(Map.of("content", post.text(), "allowed_mentions", Map.of("parse", List.of())));
        var req = HttpRequest.newBuilder(webhook).timeout(Duration.ofSeconds(12))
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofByteArray(data)).build();
        try {
            var result = http.send(req, HttpResponse.BodyHandlers.discarding());
            if (result.statusCode() / 100 == 2) {
                access.activity(projectId, member.id(), "DISCORD_SENT", "Shared a project update to Discord");
                return Map.of("sent", true);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (IOException failure) {
            throw unavailable("Discord delivery was not confirmed. Check the channel before retrying.");
        }
        throw unavailable("Check the Discord webhook and try again.");
    }

    @GetMapping("/github")
    List<Issue> issues(@PathVariable UUID workspaceId, @PathVariable UUID projectId, @RequestParam String repository) {
        access.require(workspaceId, projectId);
        if (!repository.matches("[a-zA-Z0-9_-][a-zA-Z0-9_.-]{0,99}/[a-zA-Z0-9_-][a-zA-Z0-9_.-]{0,99}")) {
            throw ProjectController.invalid("Enter a public repository as owner/repository.");
        }
        var request = HttpRequest.newBuilder(URI.create("https://api.github.com/repos/" + repository + "/issues?state=open&per_page=20"))
                .timeout(Duration.ofSeconds(12)).header("Accept", "application/vnd.github+json").GET().build();
        var issues = new ArrayList<Issue>();
        try {
            var result = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (var input = result.body()) {
                if (result.statusCode() != 200) throw unavailable("Check the public repository name or GitHub rate limit.");
                byte[] bytes = input.readNBytes(2_000_001);
                if (bytes.length > 2_000_000) throw unavailable("This issue list is too large to preview.");
                for (var item : json.readTree(bytes)) {
                    if (item.has("pull_request")) continue;
                    String title = item.path("title").asString("").strip();
                    if (!title.isBlank()) issues.add(new Issue(repository, item.path("number").asLong(), title.substring(0, Math.min(160, title.length()))));
                }
            }
            return issues;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (IOException | tools.jackson.core.JacksonException failure) {
            throw unavailable("GitHub could not return issues. Check your connection and try again.");
        }
        throw unavailable("The request was interrupted.");
    }

    @Transactional
    @PostMapping("/github")
    Map<String, UUID> importIssue(@PathVariable UUID workspaceId, @PathVariable UUID projectId, @Valid @RequestBody Import issue) {
        var actor = access.require(workspaceId, projectId);
        String url = "https://github.com/" + issue.repository().toLowerCase(Locale.ROOT) + "/issues/" + issue.number();
        UUID task = UUID.randomUUID();
        db.sql("INSERT INTO orbit_task(id,project_id,title,description,assignee_id) VALUES (?,?,?,?,?)")
                .params(task, projectId, issue.title(), url, actor.id()).update();
        int inserted = db.sql("INSERT INTO orbit_github_import VALUES (?,?,?) ON CONFLICT DO NOTHING")
                .params(projectId, url, task).update();
        if (inserted == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "This GitHub issue is already a task.");
        access.activity(projectId, actor.id(), "TASK_CREATED", "Imported issue #" + issue.number() + " from " + issue.repository());
        return Map.of("id", task);
    }

    private static ResponseStatusException unavailable(String text) {
        return new ResponseStatusException(HttpStatus.BAD_GATEWAY, text);
    }
}
