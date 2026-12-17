package dev.doc2tex.team;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

@RestController
public class OrbitForms {
    private static final String FORMS = "/api/workspaces/{workspaceId}/projects/{projectId}/forms";
    private static final String PUBLIC = "/api/public/forms/{token}";
    private static final SecureRandom RANDOM = new SecureRandom();
    private final ProjectAccess access;
    private final JdbcClient db;
    private final JsonMapper json;
    private final OrbitFormLimit limit = new OrbitFormLimit();

    OrbitForms(ProjectAccess access, JdbcClient db, JsonMapper json) {
        this.access = access;
        this.db = db;
        this.json = json;
    }

    record Form(UUID id, String title, List<String> questions, boolean open, boolean shared, long responses) {}
    record Questions(String title, List<String> questions) {}
    record State(Boolean open) {}
    record Submission(List<String> answers) {}
    record Decision(String status) {}
    record Response(UUID id, String author, List<String> answers, String status, String reviewer,
                    OffsetDateTime createdAt) {}
    private record Target(UUID id, UUID projectId, String title, List<String> questions, boolean open) {}

    @GetMapping(FORMS)
    List<Form> list(@PathVariable UUID workspaceId, @PathVariable UUID projectId) {
        var actor = access.require(workspaceId, projectId);
        return db.sql("""
                SELECT f.id, f.title, f.questions, f.open, f.link_hash IS NOT NULL AS shared,
                    (SELECT count(*) FROM orbit_response r WHERE r.project_id=f.project_id AND r.form_id=f.id
                        AND (? OR r.author_id=?)) AS responses
                FROM orbit_form f WHERE f.project_id=? ORDER BY f.created_at DESC, f.id
                """).params(!actor.role().equals("SUBMITTER"), actor.id(), projectId)
                .query((rs, i) -> new Form(rs.getObject("id", UUID.class), rs.getString("title"),
                        strings(rs.getString("questions")), rs.getBoolean("open"), rs.getBoolean("shared"),
                        rs.getLong("responses"))).list();
    }

    @PostMapping(FORMS)
    @Transactional
    OrbitCollab.Id create(@PathVariable UUID workspaceId, @PathVariable UUID projectId, @RequestBody Questions draft) {
        var actor = access.require(workspaceId, projectId);
        String title = OrbitCollab.text(draft.title, 120, "Title");
        if (draft.questions == null || draft.questions.isEmpty() || draft.questions.size() > 20) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Add 1 to 20 questions.");
        }
        var questions = draft.questions.stream().map(q -> OrbitCollab.text(q, 180, "Question")).toList();
        UUID id = UUID.randomUUID();
        db.sql("INSERT INTO orbit_form(id,project_id,title,questions) VALUES (?,?,?,?::jsonb)")
                .params(id, projectId, title, json.writeValueAsString(questions)).update();
        access.activity(projectId, actor.id(), "FORM_CREATED", "Created form " + title);
        return new OrbitCollab.Id(id);
    }

    @PutMapping(FORMS + "/{id}")
    @Transactional
    OrbitCollab.Id open(@PathVariable UUID workspaceId, @PathVariable UUID projectId, @PathVariable UUID id,
                        @RequestBody State state) {
        var actor = OrbitCollab.manager(access.require(workspaceId, projectId));
        if (state.open == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a form state.");
        int count = db.sql("UPDATE orbit_form SET open=? WHERE project_id=? AND id=?")
                .params(state.open, projectId, id).update();
        if (count == 0) throw missing();
        access.activity(projectId, actor.id(), "FORM_UPDATED", state.open ? "Reopened a form" : "Closed a form");
        return new OrbitCollab.Id(id);
    }

    @PostMapping(FORMS + "/{id}/link")
    @Transactional
    Map<String, String> share(@PathVariable UUID workspaceId, @PathVariable UUID projectId, @PathVariable UUID id) {
        var actor = OrbitCollab.manager(access.require(workspaceId, projectId));
        byte[] secret = new byte[32];
        RANDOM.nextBytes(secret);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
        int count = db.sql("UPDATE orbit_form SET link_hash=? WHERE project_id=? AND id=? AND open")
                .params(hash(token), projectId, id).update();
        if (count == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "Choose an open form in this project.");
        access.activity(projectId, actor.id(), "FORM_SHARED", "Issued a private form link");
        return Map.of("token", token);
    }

    @DeleteMapping(FORMS + "/{id}/link")
    @Transactional
    OrbitCollab.Id revoke(@PathVariable UUID workspaceId, @PathVariable UUID projectId, @PathVariable UUID id) {
        var actor = OrbitCollab.manager(access.require(workspaceId, projectId));
        int count = db.sql("UPDATE orbit_form SET link_hash=null WHERE project_id=? AND id=?")
                .params(projectId, id).update();
        if (count == 0) throw missing();
        access.activity(projectId, actor.id(), "FORM_REVOKED", "Revoked a private form link");
        return new OrbitCollab.Id(id);
    }

    @GetMapping(PUBLIC)
    Questions read(@PathVariable String token, HttpServletRequest request) {
        limit.check(request.getRemoteAddr(), false);
        Target form = byLink(token);
        return new Questions(form.title, form.questions);
    }

    @PostMapping(PUBLIC)
    @Transactional
    Map<String, Boolean> submitByLink(@PathVariable String token, HttpServletRequest request) throws IOException {
        limit.check(request.getRemoteAddr(), true);
        byte[] input = request.getInputStream().readNBytes(131073);
        if (input.length > 131072 || request.getContentType() == null ||
                !request.getContentType().split(";", 2)[0].trim().equalsIgnoreCase("application/json")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Send a JSON response up to 128 KB.");
        }
        Submission submission;
        try {
            submission = json.readValue(input, Submission.class);
        } catch (tools.jackson.core.JacksonException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Check your response.");
        }
        save(byLink(token), null, submission);
        return Map.of("submitted", true);
    }

    private Target byLink(String token) {
        if (!token.matches("[A-Za-z0-9_-]{43}")) throw missing();
        return target("link_hash=? AND open", hash(token));
    }

    private static String hash(String token) {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
            return Base64.getEncoder().encodeToString(bytes);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "This form is unavailable or the link has expired.");
    }

    private Target target(String condition, Object... params) {
        return db.sql("SELECT id, project_id, title, questions, open FROM orbit_form WHERE " + condition + " FOR SHARE")
                .params(params).query((rs, i) -> new Target(rs.getObject("id", UUID.class),
                        rs.getObject("project_id", UUID.class), rs.getString("title"),
                        strings(rs.getString("questions")), rs.getBoolean("open"))).optional().orElseThrow(this::missing);
    }

    private List<String> strings(String value) {
        return List.of(json.readValue(value, String[].class));
    }

    @PostMapping(FORMS + "/{id}/responses")
    @Transactional
    OrbitCollab.Id submit(@PathVariable UUID workspaceId, @PathVariable UUID projectId, @PathVariable UUID id,
                          @RequestBody Submission submission) {
        var actor = access.require(workspaceId, projectId);
        return save(target("project_id=? AND id=?", projectId, id), actor.id(), submission);
    }

    private OrbitCollab.Id save(Target form, UUID actor, Submission submission) {
        if (!form.open) throw new ResponseStatusException(HttpStatus.CONFLICT, "This form is closed.");
        if (submission == null || submission.answers == null || submission.answers.size() != form.questions.size()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Answer every question.");
        }
        var answers = submission.answers.stream().map(a -> OrbitCollab.text(a, 1000, "Answer")).toList();
        UUID id = UUID.randomUUID();
        db.sql("INSERT INTO orbit_response(id, project_id, form_id, author_id, answers) VALUES (?,?,?,?,?::jsonb)")
                .params(id, form.projectId, form.id, actor, json.writeValueAsString(answers)).update();
        access.activity(form.projectId, actor, "FORM_RESPONSE", "New response to " + form.title
                + " (#" + id.toString().substring(0, 8) + ") [form:" + form.id + "]");
        return new OrbitCollab.Id(id);
    }

    @PutMapping(FORMS + "/{id}/responses/{responseId}")
    @Transactional
    OrbitCollab.Id review(@PathVariable UUID workspaceId, @PathVariable UUID projectId, @PathVariable UUID id,
                          @PathVariable UUID responseId, @RequestBody Decision decision) {
        var actor = OrbitCollab.manager(access.require(workspaceId, projectId));
        if (!"APPROVED".equals(decision.status) && !"REJECTED".equals(decision.status)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Approve or reject the response.");
        }
        int count = db.sql("""
                UPDATE orbit_response SET status=?, reviewer_id=?
                WHERE project_id=? AND form_id=? AND id=? AND status='PENDING'
                """).params(decision.status, actor.id(), projectId, id, responseId).update();
        if (count == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "This response is no longer pending.");
        access.activity(projectId, actor.id(), "FORM_REVIEWED", "Reviewed a form response");
        return new OrbitCollab.Id(responseId);
    }

    private static final String RESPONSES = """
            SELECT r.id, coalesce(a.name, 'Guest') AS author, r.answers, r.status, v.name AS reviewer, r.created_at
            FROM orbit_response r LEFT JOIN team_user a ON a.id=r.author_id
            LEFT JOIN team_user v ON v.id=r.reviewer_id WHERE r.project_id=? AND r.form_id=?
            """;

    @GetMapping(FORMS + "/{id}/responses")
    List<Response> responses(@PathVariable UUID workspaceId, @PathVariable UUID projectId, @PathVariable UUID id,
                             @RequestParam(defaultValue = "0") int offset) {
        var actor = access.require(workspaceId, projectId);
        if (offset < 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a valid page.");
        return db.sql(RESPONSES + " AND (? OR author_id=?) ORDER BY r.created_at DESC, r.id LIMIT 20 OFFSET ?")
                .params(projectId, id, !actor.role().equals("SUBMITTER"), actor.id(), offset)
                .query((rs, i) -> new Response(rs.getObject("id", UUID.class), rs.getString("author"),
                        strings(rs.getString("answers")), rs.getString("status"), rs.getString("reviewer"),
                        rs.getObject("created_at", OffsetDateTime.class))).list();
    }

    @GetMapping(FORMS + "/{id}/responses.csv")
    @Transactional
    void export(@PathVariable UUID workspaceId, @PathVariable UUID projectId, @PathVariable UUID id,
                HttpServletResponse response) throws IOException {
        OrbitCollab.manager(access.require(workspaceId, projectId));
        Target form = target("project_id=? AND id=?", projectId, id);
        response.setContentType("text/csv;charset=UTF-8");
        response.setHeader("Content-Disposition", "attachment; filename=\"responses.csv\"");
        PrintWriter out = response.getWriter();
        out.write(csv(Stream.of("Response", "Submitted", "Author", "Status", "Reviewer"), form.questions));
        db.sql(RESPONSES + " ORDER BY r.created_at DESC, r.id").params(projectId, id)
                .query(rs -> {
                    out.write(csv(Stream.of(rs.getString("id"), rs.getString("created_at"), rs.getString("author"),
                            rs.getString("status"), rs.getString("reviewer")), strings(rs.getString("answers"))));
                });
    }

    static String csv(Stream<String> metadata, List<String> fields) {
        return Stream.concat(metadata, fields.stream()).map(item -> {
            String value = item == null ? "" : item;
            if (value.stripLeading().matches("(?s)^[=+@-].*")) value = "'" + value;
            return "\"" + value.replace("\"", "\"\"") + "\"";
        }).collect(Collectors.joining(",")) + "\r\n";
    }
}
