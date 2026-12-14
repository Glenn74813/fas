package ph.gov.pcso.fas.assistant.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.anthropic.core.ObjectMappers;
import com.anthropic.models.beta.messages.BetaMessage;
import com.anthropic.models.beta.messages.BetaMessageParam;
import com.anthropic.models.beta.messages.MessageCreateParams;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/** The assistant's question loop against a scripted model: nothing is sent to a provider. */
class AssistantServiceTest {

    /** Replies in order, and keeps every request it was sent. */
    static final class ScriptedModel implements ModelGateway {
        final Deque<BetaMessage> replies = new ArrayDeque<>();
        final List<MessageCreateParams> sent = new ArrayList<>();
        BetaMessage repeat;

        public boolean available() {
            return true;
        }

        public BetaMessage send(MessageCreateParams params) {
            sent.add(params);
            return replies.isEmpty() ? repeat : replies.poll();
        }
    }

    static BetaMessage reply(String stopReason, String contentJson) {
        var json = """
                {"id":"msg_test","type":"message","role":"assistant","model":"claude-opus-5-5","stop_reason":"%s","stop_sequence":null,
                 "content":%s,"usage":{"input_tokens":10,"output_tokens":5,"cache_read_input_tokens":100,"cache_creation_input_tokens":0}}
                """.formatted(stopReason, contentJson);
        try {
            return ObjectMappers.jsonMapper().readValue(json, BetaMessage.class);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static BetaMessage toolCall(String id, String name, String inputJson) {
        return reply("tool_use", """
                [{"type":"text","text":"Let me look."},{"type":"tool_use","id":"%s","name":"%s","input":%s}]""".formatted(id, name, inputJson));
    }

    static BetaMessage text(String text) {
        return reply("end_turn", "[{\"type\":\"text\",\"text\":\"" + text + "\"}]");
    }

    final ScriptedModel model = new ScriptedModel();
    final AssistantTools tools = mock(AssistantTools.class);

    AssistantService service(boolean dataTools, int maxRounds) {
        var clock = new BusinessClock(Clock.fixed(Instant.parse("2026-12-14T02:00:00Z"), ZoneOffset.UTC));
        when(tools.definitions()).thenReturn(new AssistantTools(null, null, null).definitions());
        when(tools.run(any())).thenReturn(new AssistantTools.Outcome("{\"rows\":[[\"2026-11\",1500.00]]}", false));
        return new AssistantService(model, new AssistantPrompt(), tools, mock(Conversations.class), mock(AccessGuard.class), mock(CurrentUser.class),
                mock(AuditTrail.class), clock, mock(TransactionTemplate.class), "claude-opus-5-5", dataTools, maxRounds, 4000);
    }

    static JsonNode json(Object value) {
        return ObjectMappers.jsonMapper().valueToTree(value);
    }

    @Test
    void aLookupIsRunAndItsResultGoesBackBeforeTheAnswer() {
        var s = service(true, 8);
        model.replies.add(toolCall("toolu_1", AssistantTools.RUN_REPORT, "{\"dataset\":\"GL_LINES\",\"columns\":[{\"field\":\"amount\",\"aggregate\":\"SUM\"}],\"from\":\"2026-11-01\",\"to\":\"2026-11-30\"}"));
        model.replies.add(text("Posted lines in November total PHP 1,500.00."));

        var x = s.converse(List.of(), "How much did we post in November?");

        assertThat(x.answer()).isEqualTo("Posted lines in November total PHP 1,500.00.");
        assertThat(x.tools()).containsExactly(AssistantTools.RUN_REPORT);
        verify(tools, times(1)).run(any());
        // user question, assistant tool call, user tool result, assistant answer: kept as sent, for the next question
        assertThat(x.messages()).extracting(m -> m.role().asString()).containsExactly("user", "assistant", "user", "assistant");
        var result = json(x.messages().get(2)).path("content").get(0);
        assertThat(result.path("type").asText()).isEqualTo("tool_result");
        assertThat(result.path("tool_use_id").asText()).isEqualTo("toolu_1");
        assertThat(x.inputTokens()).isEqualTo(220);
        assertThat(x.outputTokens()).isEqualTo(10);

        var request = json(model.sent.get(1)._body());
        assertThat(request.path("model").asText()).isEqualTo("claude-opus-5-5");
        assertThat(request.path("tools")).hasSize(3);
        assertThat(request.path("system").get(0).path("cache_control").path("ttl").asText()).isEqualTo("1h");
        assertThat(request.path("system").get(0).path("text").asText()).contains("<user_manual>");
        assertThat(request.path("system").get(1).path("text").asText()).contains("2026-12-14");
        assertThat(request.path("fallbacks").asText()).isEqualTo("default");
        assertThat(request.path("output_config").path("effort").asText()).isEqualTo("medium");
    }

    @Test
    void pastTheLimitEveryToolCallStillGetsAResultAndTheUserIsTold() {
        var s = service(true, 2);
        model.repeat = toolCall("toolu_x", AssistantTools.MY_DASHBOARD, "{}");

        var x = s.converse(List.of(), "Keep looking");

        verify(tools, times(2)).run(any());
        assertThat(model.sent).hasSize(3);
        assertThat(x.answer()).contains("stopped after 2 lookups");
        // every assistant tool call is followed by its result, so the next question can continue the conversation
        for (int i = 0; i < x.messages().size(); i++) {
            if (x.messages().get(i).role().asString().equals("assistant")) {
                assertThat(json(x.messages().get(i + 1)).path("content").get(0).path("type").asText()).isEqualTo("tool_result");
            }
        }
        var last = json(x.messages().get(x.messages().size() - 1)).path("content");
        assertThat(last.get(0).path("is_error").asBoolean()).isTrue();
        assertThat(json(x.messages().get(4)).path("content").get(1).path("text").asText()).contains("last lookup allowed");
    }

    @Test
    void withoutDataToolsNoToolIsOfferedOrRun() {
        var s = service(false, 8);
        model.replies.add(text("Open Accounting > Journal entries and choose New."));

        var x = s.converse(List.of(), "How do I make a journal entry?");

        assertThat(x.answer()).startsWith("Open Accounting");
        assertThat(json(model.sent.get(0)._body()).path("tools").isMissingNode()).isTrue();
        assertThat(json(model.sent.get(0)._body()).path("system").get(0).path("text").asText()).contains("cannot look up records");
        verify(tools, never()).run(any());
    }

    @Test
    void aDeclinedRequestGetsAPlainAnswer() {
        var s = service(true, 8);
        model.replies.add(reply("refusal", "[]"));

        assertThat(s.converse(List.of(), "something declined").answer()).startsWith("I can't help with that request");
    }

    @Test
    void theNextQuestionResendsTheStoredConversationUnchanged() {
        var s = service(true, 8);
        model.replies.add(toolCall("toolu_1", AssistantTools.MY_DASHBOARD, "{}"));
        model.replies.add(text("You have 3 vouchers to pay."));
        var first = s.converse(List.of(), "What needs my attention?");

        List<BetaMessageParam> stored = Conversations.read(Conversations.write(first.messages()));
        model.replies.add(text("They total PHP 12,000.00."));
        s.converse(stored, "How much are they?");

        var resent = json(model.sent.get(2)._body()).path("messages");
        assertThat(resent).hasSize(5);
        for (int i = 0; i < 4; i++) {
            assertThat(resent.get(i)).isEqualTo(json(first.messages().get(i)));
        }
        assertThat(resent.get(4).path("content").asText()).isEqualTo("How much are they?");
    }

    @Test
    void aLongQuestionMakesAShortTitle() {
        assertThat(AssistantService.title("  How   do I\nreverse a journal?  ")).isEqualTo("How do I reverse a journal?");
        assertThat(AssistantService.title("x".repeat(200))).hasSize(AssistantService.TITLE_LENGTH).endsWith("…");
    }
}
