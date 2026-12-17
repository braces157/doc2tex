package dev.doc2tex.team;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

class OrbitCollabTest {
    private final UUID workspace = UUID.randomUUID();
    private final UUID project = UUID.randomUUID();
    private final Member member = new Member(UUID.randomUUID(), "Jo (Dev)", "jo+team@work.test", "SUBMITTER");

    @Test
    void matchesExactNamesAndEmailsWithoutPartialMentions() {
        assertThat(OrbitCollab.mentions("Hi @Jo (Dev)!", member)).isTrue();
        assertThat(OrbitCollab.mentions("@JO+team@work.test.", member)).isTrue();
        assertThat(OrbitCollab.mentions("foo@Jo (Dev) @jo+team@work.test.org", member)).isFalse();
    }

    @Test
    void submitterCannotIssueLinksDecideResponsesOrCreateRules() {
        var access = mock(ProjectAccess.class);
        when(access.require(workspace, project)).thenReturn(member);
        var forms = new OrbitForms(access, null, JsonMapper.builder().build());
        var rules = new OrbitRules(access, null);
        UUID id = UUID.randomUUID();
        denied(() -> forms.share(workspace, project, id));
        denied(() -> forms.review(workspace, project, id, UUID.randomUUID(), new OrbitForms.Decision("APPROVED")));
        denied(() -> rules.create(workspace, project, new OrbitRules.Draft("FORM_RESPONSE", "TASK_CREATED", null, "Call")));
    }

    private void denied(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test
    void rejectsBlankOrOversizedFormsAndMessages() {
        var access = mock(ProjectAccess.class);
        when(access.require(workspace, project)).thenReturn(member);
        var forms = new OrbitForms(access, null, JsonMapper.builder().build());
        var chat = new OrbitCollab(access, null);
        assertThatThrownBy(() -> forms.create(workspace, project, new OrbitForms.Questions("RSVP", List.of(" "))))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        assertThatThrownBy(() -> chat.send(workspace, project, new OrbitCollab.Post("x", "x".repeat(2001), null)))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
    }

    @Test
    void exportedHeadersAndValuesCannotBecomeFormulas() {
        assertThat(OrbitForms.csv(Stream.of("=\"A\"", "a,b", null), List.of("\t@x", "one\ntwo", "  +1")))
                .isEqualTo("\"'=\"\"A\"\"\",\"a,b\",\"\",\"'\t@x\",\"one\ntwo\",\"'  +1\"\r\n");
    }

    @Test
    void guestSubmissionBudgetIsSeparateFromReadingAndOtherVisitors() {
        var limit = new OrbitFormLimit(Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
        for (int i = 0; i < 10; i++) limit.check("visitor", true);
        limit.check("visitor", false);
        limit.check("other", true);
        assertThatThrownBy(() -> limit.check("visitor", true)).isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
    }
}
