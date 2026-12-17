package dev.doc2tex.team;

import static dev.doc2tex.team.OrbitActionController.*;
import static dev.doc2tex.team.OrbitActionPlanner.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import javax.crypto.spec.SecretKeySpec;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

@EnabledIfEnvironmentVariable(named = "TEAM_TEST_DATABASE_URL", matches = "jdbc:postgresql:.*")
class OrbitActionDatabaseTest {
    private final UUID workspace = UUID.randomUUID();
    private final UUID project = UUID.randomUUID();
    private final UUID other = UUID.randomUUID();
    private final UUID user = UUID.randomUUID();
    private final JsonMapper json = new JsonMapper();
    private final WorkspaceAccess login = mock(WorkspaceAccess.class);
    private final DriverManagerDataSource database = new DriverManagerDataSource(System.getenv("TEAM_TEST_DATABASE_URL"),
            System.getenv().getOrDefault("TEAM_TEST_DATABASE_USER", "postgres"), System.getenv("TEAM_TEST_DATABASE_PASSWORD"));
    private final JdbcClient db = JdbcClient.create(database);
    private final ProjectAccess access = new ProjectAccess(login, db);
    private final OrbitActionReview reviews = new OrbitActionReview(new SecretKeySpec(new byte[32], "HmacSHA256"), json);
    private final OrbitActionController actions = new OrbitActionController(access, db, json, reviews, false, "", "");
    private final OrbitWorkController work = new OrbitWorkController(db, access);
    private final DataSourceTransactionManager manager = new DataSourceTransactionManager(database);
    private TransactionStatus transaction;

    @BeforeEach
    void project() {
        Flyway.configure().dataSource(database).load().migrate();
        transaction = manager.getTransaction(TransactionDefinition.withDefaults());
        String email = user + "@example.org";
        when(login.require(workspace)).thenReturn(new Member(user, "Minh", email, "OWNER"));
        db.sql("INSERT INTO team_user(id,name,email,password_hash) VALUES (?,'Minh',?,'unused')").params(user, email).update();
        db.sql("INSERT INTO workspace(id,name) VALUES (?,'Team')").param(workspace).update();
        db.sql("INSERT INTO workspace_member(workspace_id,user_id,role) VALUES (?,?,'OWNER')").params(workspace, user).update();
        for (UUID id : List.of(project, other)) {
            db.sql("""
                    INSERT INTO orbit_project(id,workspace_id,name,goal,currency,budget,start_date,end_date,created_by)
                    VALUES (?,?,'Project','Goal','USD',0,'2027-01-01','2027-02-01',?)
                    """).params(id, workspace, user).update();
        }
    }

    @AfterEach
    void rollback() {
        if (transaction != null) manager.rollback(transaction);
    }

    private Result apply(Apply request) {
        var tx = new TransactionTemplate(manager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
        return tx.execute(status -> actions.apply(workspace, project, request));
    }

    private static Selection select(Preview preview, int index) {
        var item = preview.items().get(index);
        return new Selection(index, item.title(), item.dueDate(), item.assigneeId());
    }

    @Test
    void httpRequiresExplicitSelectionAndTheOriginalReviewer() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(actions).setControllerAdvice(new TeamErrors()).build();
        String path = "/api/workspaces/" + workspace + "/projects/" + project + "/actions/";
        mvc.perform(post(path + "preview").contentType("application/json").content("""
                {"kind":"INVALID","text":"An unsupported task"}
                """)).andExpect(status().isBadRequest());
        var response = mvc.perform(post(path + "preview").contentType("application/json").content("""
                {"kind":"MEETING","text":"Minh will prepare slides by 2027-01-19"}
                """)).andExpect(status().isOk()).andReturn().getResponse();
        var preview = json.readValue(response.getContentAsByteArray(), Preview.class);
        assertThat(preview.items().getFirst().assigneeId()).isEqualTo(user);
        for (var bad : List.of(new Apply(preview.review(), List.of()),
                new Apply(preview.review(), List.of(new Selection(0, "  ", null, null))))) {
            mvc.perform(post(path + "apply").contentType("application/json").content(json.writeValueAsBytes(bad)))
                    .andExpect(status().isBadRequest());
        }
        var valid = json.writeValueAsBytes(new Apply(preview.review(), List.of(select(preview, 0))));
        var reviewer = login.require(workspace);
        when(login.require(workspace)).thenReturn(new Member(UUID.randomUUID(), "Other", "other@example.org", "OWNER"));
        mvc.perform(post(path + "apply").contentType("application/json").content(valid)).andExpect(status().isConflict());
        assertThat(work.tasks(workspace, project)).isEmpty();
        when(login.require(workspace)).thenReturn(reviewer);
        mvc.perform(post(path + "apply").contentType("application/json").content(valid)).andExpect(status().isOk());
        assertThat(work.tasks(workspace, project)).hasSize(1);
    }

    @Test
    void previewIsReadOnlyAndOnlyCorrectedSelectionsCreateLinkedTasksOnce() {
        var knowledge = new OrbitKnowledge(access, db);
        UUID note = knowledge.create(workspace, project, new OrbitKnowledge.Draft("Minutes",
                "Task: Send the contract\nMinh sẽ gửi báo cáo trước ngày 15/01/2027", null)).id();
        var request = new Request(Kind.MEETING, "", "note", note, true);
        assertThatThrownBy(() -> actions.preview(workspace, other, request)).isInstanceOf(ResponseStatusException.class);
        var preview = actions.preview(workspace, project, request);
        assertThat(preview.mode()).isEqualTo("disabled");
        assertThat(preview.items()).hasSize(2);
        assertThat(work.tasks(workspace, project)).isEmpty();
        var changes = new Apply(preview.review(), List.of(new Selection(1, "Final report", LocalDate.parse("2027-01-17"), user)));
        assertThatThrownBy(() -> actions.apply(workspace, other, changes)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> apply(new Apply("X" + preview.review(), changes.selected()))).isInstanceOf(ResponseStatusException.class);
        var result = apply(changes);
        assertThat(apply(changes)).isEqualTo(result);
        assertThatThrownBy(() -> apply(new Apply(preview.review(), List.of(select(preview, 0)))))
                .isInstanceOf(ResponseStatusException.class);
        var task = work.tasks(workspace, project).getFirst();
        assertThat(result.taskIds()).containsExactly(task.id());
        assertThat(task.title()).isEqualTo("Final report");
        assertThat(task.dueDate()).isEqualTo("2027-01-17");
        assertThat(task.description()).contains("Minh sẽ gửi").endsWith("[note:" + note + "]");
        assertThat(knowledge.links(workspace, project, "note", note)).hasSize(1);
        assertThat(db.sql("SELECT count(*) FROM orbit_activity WHERE project_id=? AND kind='TASK_CREATED'")
                .param(project).query(Integer.class).single()).isOne();
        var stale = actions.preview(workspace, project, request);
        knowledge.edit(workspace, project, note, new OrbitKnowledge.Draft("New minutes", "No actions", 0L));
        assertThatThrownBy(() -> apply(new Apply(stale.review(), List.of(select(stale, 0)))))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(work.tasks(workspace, project)).hasSize(1);
    }

    @Test
    void filesAreScopedAndAssigneesMustBeMembers() {
        UUID file = UUID.randomUUID();
        db.sql("""
                INSERT INTO orbit_file(id,project_id,filename,content,body,method,author_id)
                VALUES (?,?,'contract.txt',?,'The supplier shall deliver by 2027-01-31.','TEXT',?)
                """).params(file, project, new byte[]{1}, user).update();
        var request = new Request(Kind.DOCUMENT, "", "file", file, false);
        assertThatThrownBy(() -> actions.preview(workspace, other, request)).isInstanceOf(ResponseStatusException.class);
        var preview = actions.preview(workspace, project, request);
        assertThatThrownBy(() -> apply(new Apply(preview.review(), List.of(new Selection(0, "Review", null, UUID.randomUUID())))))
                .isInstanceOf(ResponseStatusException.class);
        apply(new Apply(preview.review(), List.of(select(preview, 0))));
        assertThat(work.tasks(workspace, project).getFirst().description()).endsWith("[file:" + file + "]");
    }

    @Test
    void staleSecondMoveRollsBackTheWholeBatchAndRetryCannotShiftTwice() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        db.sql("""
                INSERT INTO orbit_task(id,project_id,title,due_date,status,assignee_id,depends_on) VALUES
                (?,?,'First','2027-01-31','DOING',?,null), (?,?,'Next','2027-02-01','TODO',?,?),
                (gen_random_uuid(),?,'Done','2027-01-31','DONE',?,null), (gen_random_uuid(),?,'Later',null,'TODO',?,null),
                (gen_random_uuid(),?,'Other project','2027-01-21','TODO',?,null)
                """).params(first,project,user,second,project,user,first,project,user,project,user,other,user).update();
        var request = new Request(Kind.RESCHEDULE, "Move Minh’s unfinished tasks to next week", null, null, false);
        var preview = actions.preview(workspace, project, request);
        assertThat(preview.items()).extracting(Item::taskId).containsExactly(first, second);
        assertThat(preview.items().getFirst().warnings()).anyMatch(w -> w.contains("Next"));
        var selection = new Apply(preview.review(), List.of(select(preview, 0), select(preview, 1)));
        db.sql("UPDATE orbit_task SET revision=revision+1 WHERE id=?").param(second).update();
        assertThatThrownBy(() -> apply(selection)).isInstanceOf(ResponseStatusException.class);
        assertThat(db.sql("SELECT revision FROM orbit_task WHERE id=?").param(first).query(Long.class).single()).isZero();
        var move = new Apply(preview.review(), List.of(select(preview, 0)));
        assertThat(apply(move).taskIds()).containsExactly(first);
        assertThat(apply(move).taskIds()).containsExactly(first);
        assertThat(db.sql("SELECT due_date FROM orbit_task WHERE id=?").param(first).query(LocalDate.class).single())
                .isEqualTo("2027-02-07");
        assertThat(db.sql("SELECT count(*) FROM orbit_message WHERE project_id=?").param(project).query(Integer.class).single()).isZero();
    }

    @Test
    void localExtractionRequiresOptInAndVerbatimEvidence() throws Exception {
        var calls = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/generate", exchange -> {
            try (exchange) {
                exchange.getRequestBody().readAllBytes();
                String text = calls.getAndIncrement() == 0 ? "Bring snacks." : "Invented deadline.";
                var claim = Map.of("text", "snacks", "quote", text, "source", 1);
                var body = json.writeValueAsBytes(Map.of("response", json.writeValueAsString(Map.of("claims", List.of(claim)))));
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        try {
            var local = new OrbitActionController(access, db, json, reviews, true,
                    "http://127.0.0.1:" + server.getAddress().getPort(), "test");
            String text = "Bring snacks.\nTask: Arrange transport";
            local.preview(workspace, project, new Request(Kind.MEETING, text, null, null, false));
            assertThat(calls.get()).isZero();
            var request = new Request(Kind.MEETING, text, null, null, true);
            assertThat(local.preview(workspace, project, request).items()).extracting(Item::evidence)
                    .containsExactly("Bring snacks.", "Task: Arrange transport");
            var fallback = local.preview(workspace, project, request);
            assertThat(fallback.mode()).isEqualTo("fallback");
            assertThat(fallback.items()).extracting(Item::evidence).containsExactly("Task: Arrange transport");
        } finally {
            server.stop(0);
        }
    }
}
