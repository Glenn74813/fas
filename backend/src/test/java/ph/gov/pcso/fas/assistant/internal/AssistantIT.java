package ph.gov.pcso.fas.assistant.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.anthropic.core.ObjectMappers;
import com.anthropic.models.beta.messages.BetaMessage;
import com.anthropic.models.beta.messages.MessageCreateParams;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;

/**
 * The AI assistant end to end against SQL Server, with a scripted model in place of the provider (nothing leaves the
 * test): who may use it, that its lookups run with the user's own permissions through the ad hoc report builder, that
 * conversations are kept per user and continue unchanged, and that every question and lookup is in the audit trail.
 */
@TestPropertySource(properties = "fas.assistant.data-tools=true")
class AssistantIT extends SqlServerIntegrationTest {

    @Autowired
    ApplicationContext ctx;
    @Autowired
    AssistantService assistant;
    @Autowired
    JdbcClient jdbc;
    @MockitoBean
    ModelGateway model;

    final Deque<BetaMessage> replies = new ArrayDeque<>();
    final List<MessageCreateParams> sent = new ArrayList<>();
    IdentityFixtures fx;

    @BeforeEach
    void setUp() {
        fx = new IdentityFixtures(ctx);
        when(model.available()).thenReturn(true);
        when(model.send(any())).thenAnswer(inv -> {
            sent.add(inv.getArgument(0));
            return replies.poll();
        });
    }

    /** A user holding a fresh role with exactly these permissions. */
    long userWith(String... permissions) {
        var code = "AI_IT_" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        jdbc.sql("INSERT INTO iam.role (public_id, code, name, description, active, row_version) VALUES (NEWID(), :c, :c, N'AI assistant test role', 1, 0)")
                .param("c", code).update();
        for (var p : permissions) {
            jdbc.sql("INSERT INTO iam.role_permission (role_id, permission_code) SELECT id, :p FROM iam.role WHERE code = :c").param("p", p).param("c", code).update();
        }
        var user = fx.user("Assistant Tester " + code);
        fx.activeGrant(user, code);
        return user;
    }

    static BetaMessage message(String stop, String content) {
        try {
            return ObjectMappers.jsonMapper().readValue("""
                    {"id":"msg_it","type":"message","role":"assistant","model":"claude-opus-5-5","stop_reason":"%s","stop_sequence":null,
                     "content":%s,"usage":{"input_tokens":12,"output_tokens":7}}""".formatted(stop, content), BetaMessage.class);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static BetaMessage callReport(String id) {
        return message("tool_use", """
                [{"type":"tool_use","id":"%s","name":"run_report","input":{"dataset":"GL_LINES",
                  "columns":[{"field":"accountType"},{"field":"debit","aggregate":"SUM"}],"from":"2026-01-01","to":"2026-12-31"}}]""".formatted(id));
    }

    static BetaMessage answer(String text) {
        return message("end_turn", "[{\"type\":\"text\",\"text\":\"" + text + "\"}]");
    }

    /** The tool_result the assistant sent back for the last lookup. */
    JsonNode lastToolResult() {
        var messages = ObjectMappers.jsonMapper().valueToTree(sent.get(sent.size() - 1)._body()).path("messages");
        return messages.get(messages.size() - 1).path("content").get(0);
    }

    @Test
    void onlyHoldersOfThePermissionMayAsk() {
        var outsider = userWith("rpt:adhoc:run");
        assertThatThrownBy(() -> Actors.as(outsider, () -> assistant.ask(null, "Hello"))).isInstanceOf(Errors.Forbidden.class);
        assertThat(sent).isEmpty();
    }

    @Test
    void aLookupRunsAsTheUserAndTheConversationContinues() {
        var user = userWith("ai:assistant:use", "rpt:adhoc:run", "acct:report:read");
        replies.add(callReport("toolu_1"));
        replies.add(answer("Debits this year by account type are shown above."));

        var first = Actors.as(user, () -> assistant.ask(null, "What were our debits this year by account type?"));

        assertThat(lastToolResult().path("is_error").asBoolean()).isFalse();
        assertThat(lastToolResult().path("content").toString()).contains("General ledger: posted journal lines", "Account type");
        assertThat(first.turn().answer()).isEqualTo("Debits this year by account type are shown above.");
        assertThat(first.turn().toolsUsed()).isEqualTo("run_report");
        assertThat(first.title()).isEqualTo("What were our debits this year by account type?");

        replies.add(answer("Those are all posted journals."));
        var second = Actors.as(user, () -> assistant.ask(first.conversationId(), "Does that include drafts?"));
        assertThat(second.turn().seq()).isEqualTo(2);
        // the second request carries the first exchange unchanged, then the new question
        var resent = ObjectMappers.jsonMapper().valueToTree(sent.get(2)._body()).path("messages");
        assertThat(resent).hasSize(5);
        assertThat(resent.get(1).path("content").get(0).path("id").asText()).isEqualTo("toolu_1");

        var view = Actors.as(user, () -> assistant.conversation(first.conversationId()));
        assertThat(view.turns()).extracting(Conversations.Turn::question).containsExactly("What were our debits this year by account type?",
                "Does that include drafts?");
        assertThat(Actors.as(user, () -> assistant.mine())).extracting(Conversations.Summary::id).contains(first.conversationId());

        var audited = jdbc.sql("""
                SELECT action FROM aud.audit_event WHERE module = 'assistant' AND actor_user_id = :u ORDER BY seq
                """).param("u", user).query(String.class).list();
        assertThat(audited).containsSubsequence("AI_TOOL_REPORT_RUN", "AI_QUESTION_ANSWERED", "AI_QUESTION_ANSWERED");

        var other = userWith("ai:assistant:use");
        assertThatThrownBy(() -> Actors.as(other, () -> assistant.conversation(first.conversationId()))).isInstanceOf(Errors.NotFound.class);
        assertThatThrownBy(() -> Actors.as(other, () -> assistant.ask(first.conversationId(), "Show me"))).isInstanceOf(Errors.NotFound.class);

        Actors.as(user, () -> assistant.archive(first.conversationId()));
        assertThat(Actors.as(user, () -> assistant.mine())).extracting(Conversations.Summary::id).doesNotContain(first.conversationId());
    }

    @Test
    void aLookupTheUserMayNotRunIsRefusedToTheModel() {
        // may use the assistant, but not read the general ledger
        var user = userWith("ai:assistant:use", "rpt:adhoc:run");
        replies.add(callReport("toolu_2"));
        replies.add(answer("You need access to the ledgers for that."));

        var a = Actors.as(user, () -> assistant.ask(null, "What were our debits?"));

        assertThat(lastToolResult().path("is_error").asBoolean()).isTrue();
        assertThat(lastToolResult().path("content").asText()).contains("roles");
        assertThat(a.turn().answer()).isEqualTo("You need access to the ledgers for that.");
    }

    @Test
    void anEmptyOrOverlongQuestionIsRefusedBeforeAnythingIsSent() {
        var user = userWith("ai:assistant:use");
        assertThatThrownBy(() -> Actors.as(user, () -> assistant.ask(null, "   "))).isInstanceOf(Errors.RuleViolation.class);
        assertThatThrownBy(() -> Actors.as(user, () -> assistant.ask(null, "x".repeat(5000)))).isInstanceOf(Errors.RuleViolation.class);
        assertThat(sent).isEmpty();
    }
}
