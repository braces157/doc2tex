package dev.doc2tex.team;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

@EnabledIfEnvironmentVariable(named = "TEAM_TEST_DATABASE_URL", matches = "jdbc:postgresql:.*")
class OrbitRuleDatabaseTest {
    @Test
    void responseRunsSeedOnceInItsOwnProjectAndPausedRulesStop() {
        var source = new DriverManagerDataSource(System.getenv("TEAM_TEST_DATABASE_URL"),
                System.getenv().getOrDefault("TEAM_TEST_DATABASE_USER", "postgres"), System.getenv("TEAM_TEST_DATABASE_PASSWORD"));
        Flyway.configure().dataSource(source).load().migrate();
        var db = JdbcClient.create(source);
        new TransactionTemplate(new DataSourceTransactionManager(source)).executeWithoutResult(transaction -> {
            transaction.setRollbackOnly();
            UUID workspace = UUID.randomUUID();
            UUID project = UUID.randomUUID();
            UUID other = UUID.randomUUID();
            UUID user = UUID.randomUUID();
            var login = mock(WorkspaceAccess.class);
            String email = user + "@example.org";
            when(login.require(workspace)).thenReturn(new Member(user, "Owner", email, "OWNER"));
            var access = new ProjectAccess(login, db);
            var rules = new OrbitRules(access, db);
            var forms = new OrbitForms(access, db, JsonMapper.builder().build());
            var chat = new OrbitCollab(access, db);
            db.sql("INSERT INTO team_user(id,name,email,password_hash) VALUES (?,'Owner',?,'unused')")
                    .params(user, email).update();
            db.sql("INSERT INTO workspace(id,name) VALUES (?,'Team')").param(workspace).update();
            db.sql("INSERT INTO workspace_member(workspace_id,user_id,role) VALUES (?,?,'OWNER')")
                    .params(workspace, user).update();
            for (UUID id : List.of(project, other)) {
                db.sql("""
                        INSERT INTO orbit_project(id,workspace_id,name,goal,currency,budget,start_date,end_date,created_by)
                        VALUES (?,?,'Project','Goal','USD',0,current_date,current_date,?)
                        """).params(id, workspace, user).update();
                rules.seed(id);
            }
            rules.seed(project);
            UUID form = forms.create(workspace, project, new OrbitForms.Questions("RSVP", List.of("Name"))).id();
            var submission = new OrbitForms.Submission(List.of("Guest"));
            assertThatThrownBy(() -> forms.submit(workspace, other, form, submission))
                    .isInstanceOf(ResponseStatusException.class);
            forms.submit(workspace, project, form, submission);
            var board = rules.list(workspace, project);
            assertThat(board.rules()).hasSize(1);
            var rule = board.rules().getFirst();
            assertThat(rule.runs()).isEqualTo(1);
            rules.toggle(workspace, project, rule.id(), new OrbitRules.Switch(false));
            forms.submit(workspace, project, form, submission);
            assertThat(forms.responses(workspace, project, form, 0)).hasSize(2);
            assertThat(db.sql("SELECT project_id FROM orbit_task WHERE project_id IN (?,?)")
                    .params(project, other).query(UUID.class).list()).containsExactly(project);

            String token = forms.share(workspace, project, form).get("token");
            var request = new MockHttpServletRequest();
            assertThat(forms.read(token, request).questions()).containsExactly("Name");
            forms.revoke(workspace, project, form);
            assertThatThrownBy(() -> forms.read(token, request)).isInstanceOf(ResponseStatusException.class);

            UUID channel = chat.channel(workspace, project, new OrbitCollab.NewChannel("updates")).id();
            rules.create(workspace, project, new OrbitRules.Draft("TASK_DONE", "MESSAGE_POSTED", channel, "Finished"));
            access.activity(other, user, "TASK_DONE", "Unrelated");
            access.activity(project, user, "TASK_DONE", "First milestone");
            assertThat(chat.chat(workspace, project, channel.toString(), Long.MAX_VALUE).messages())
                    .extracting(OrbitCollab.Message::body).containsExactly("Finished\nFirst milestone");
        });
    }
}
