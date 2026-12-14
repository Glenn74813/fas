package ph.gov.pcso.fas.assistant.internal;

import com.anthropic.errors.AnthropicIoException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.errors.RateLimitException;
import com.anthropic.models.beta.AnthropicBeta;
import com.anthropic.models.beta.messages.BetaCacheControlEphemeral;
import com.anthropic.models.beta.messages.BetaContentBlockParam;
import com.anthropic.models.beta.messages.BetaMessage;
import com.anthropic.models.beta.messages.BetaMessageParam;
import com.anthropic.models.beta.messages.BetaOutputConfig;
import com.anthropic.models.beta.messages.BetaStopReason;
import com.anthropic.models.beta.messages.BetaTextBlockParam;
import com.anthropic.models.beta.messages.BetaToolResultBlockParam;
import com.anthropic.models.beta.messages.BetaToolUseBlock;
import com.anthropic.models.beta.messages.MessageCreateParams;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The AI assistant: answers a user's question from the user manual and, where {@code fas.assistant.data-tools} is on,
 * from the records the user may already see, through read-only tools. Needs {@code ai:assistant:use} for at least one
 * office ({@code requireAny}): conversations are the user's own, and the reporting module scopes the lookups by office.
 * The conversation is kept per user and sent back to the model unchanged on each question. No database transaction is
 * held while the model answers, which can take a minute or more.
 */
@Service
class AssistantService {

    private static final Logger log = LoggerFactory.getLogger(AssistantService.class);

    static final String USE = "ai:assistant:use";
    static final long MAX_TOKENS = 16_000L;
    static final int TITLE_LENGTH = 80;

    /** Models that take the provider's server-side fallback when a request is declined (beta). */
    private static final Set<String> FALLBACK_MODELS = Set.of("claude-opus-5-5", "claude-opus-5", "claude-fable-5-2", "claude-fable-5-1", "claude-sonnet-5-5");

    record Status(boolean enabled, boolean dataTools, String model) {
    }

    record Answer(UUID conversationId, String title, Conversations.Turn turn) {
    }

    record ConversationView(UUID id, String title, List<Conversations.Turn> turns) {
    }

    private final ModelGateway model;
    private final AssistantPrompt prompt;
    private final AssistantTools tools;
    private final Conversations conversations;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final AuditTrail audit;
    private final BusinessClock clock;
    private final TransactionTemplate tx;
    private final String modelId;
    private final boolean dataTools;
    private final int maxToolRounds;
    private final int maxQuestionChars;

    AssistantService(ModelGateway model, AssistantPrompt prompt, AssistantTools tools, Conversations conversations, AccessGuard access,
            CurrentUser currentUser, AuditTrail audit, BusinessClock clock, TransactionTemplate tx,
            @Value("${fas.assistant.model:claude-opus-5-5}") String modelId, @Value("${fas.assistant.data-tools:false}") boolean dataTools,
            @Value("${fas.assistant.max-tool-rounds:8}") int maxToolRounds, @Value("${fas.assistant.max-question-chars:4000}") int maxQuestionChars) {
        this.model = model;
        this.prompt = prompt;
        this.tools = tools;
        this.conversations = conversations;
        this.access = access;
        this.currentUser = currentUser;
        this.audit = audit;
        this.clock = clock;
        this.tx = tx;
        this.modelId = modelId.trim();
        this.dataTools = dataTools;
        this.maxToolRounds = Math.max(1, maxToolRounds);
        this.maxQuestionChars = Math.max(100, maxQuestionChars);
    }

    Status status() {
        currentUser.requireId();
        return new Status(model.available(), model.available() && dataTools, model.available() ? modelId : null);
    }

    List<Conversations.Summary> mine() {
        access.requireAny(USE);
        return conversations.list(currentUser.requireId());
    }

    ConversationView conversation(UUID id) {
        access.requireAny(USE);
        var c = owned(id);
        return new ConversationView(c.publicId(), c.title(), conversations.turns(c.id()));
    }

    void archive(UUID id) {
        access.requireAny(USE);
        var me = currentUser.requireId();
        tx.executeWithoutResult(s -> {
            if (!conversations.archive(me, id)) {
                throw new Errors.NotFound("Conversation");
            }
            audit.record(AuditEntry.of("assistant", "conversation", "AI_CONVERSATION_ARCHIVED").object("AiConversation", id).build());
        });
    }

    /** Answers {@code question}, in the conversation {@code id} or, when it is null, in a new one. */
    Answer ask(UUID id, String question) {
        access.requireAny(USE);
        var me = currentUser.requireId();
        if (!model.available()) {
            throw new Errors.RuleViolation("ASSISTANT_OFF", "The AI assistant is not turned on for this installation.");
        }
        var q = question == null ? "" : question.strip();
        if (q.isEmpty()) {
            throw new Errors.RuleViolation("ASSISTANT_QUESTION", "Type a question.");
        }
        if (q.length() > maxQuestionChars) {
            throw new Errors.RuleViolation("ASSISTANT_QUESTION", "Keep the question under " + maxQuestionChars + " characters.");
        }
        var existing = id == null ? null : owned(id);
        var history = existing == null ? List.<BetaMessageParam>of() : conversations.history(existing.id());

        var exchange = converse(history, q);

        var now = LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC);
        var toolsUsed = exchange.tools().isEmpty() ? null : String.join(", ", exchange.tools());
        var header = tx.execute(s -> {
            var c = existing != null ? existing : conversations.create(me, title(q), now);
            conversations.addTurn(c.id(), q, exchange.answer(), toolsUsed, exchange.messages(), modelId, exchange.inputTokens(), exchange.outputTokens(), now);
            audit.record(AuditEntry.of("assistant", "conversation", "AI_QUESTION_ANSWERED").object("AiConversation", c.publicId())
                    .transactionRef(modelId + (toolsUsed == null ? "" : "; tools: " + toolsUsed)).build());
            return c;
        });
        var turns = conversations.turns(header.id());
        return new Answer(header.publicId(), header.title(), turns.get(turns.size() - 1));
    }

    /** What one question produced: the answer shown, the messages to keep, the tools used and the tokens spent. */
    record Exchange(String answer, List<BetaMessageParam> messages, Set<String> tools, long inputTokens, long outputTokens) {
    }

    Exchange converse(List<BetaMessageParam> history, String question) {
        var added = new ArrayList<BetaMessageParam>();
        added.add(BetaMessageParam.ofUser(question));
        var used = new LinkedHashSet<String>();
        long in = 0;
        long out = 0;
        String answer = null;
        // rounds 0 .. maxToolRounds-1 may run lookups; one more round is allowed for the answer itself
        for (int round = 0; round <= maxToolRounds && answer == null; round++) {
            var all = new ArrayList<>(history);
            all.addAll(added);
            BetaMessage reply = send(all);
            in += reply.usage().inputTokens() + reply.usage().cacheReadInputTokens().orElse(0L) + reply.usage().cacheCreationInputTokens().orElse(0L);
            out += reply.usage().outputTokens();
            added.add(reply.toParam());
            var stop = reply.stopReason().orElse(BetaStopReason.END_TURN);
            if (BetaStopReason.TOOL_USE.equals(stop)) {
                // every tool_use gets its tool_result, even past the limit, so the stored conversation stays valid
                var allowed = dataTools && round < maxToolRounds;
                var results = new ArrayList<BetaContentBlockParam>();
                for (var block : reply.content()) {
                    block.toolUse().ifPresent(call -> {
                        used.add(call.name());
                        results.add(result(call, allowed ? tools.run(call)
                                : new AssistantTools.Outcome(dataTools ? "Not run: the lookups allowed for this question are used up." : "Lookups are turned off.", true)));
                    });
                }
                if (round + 1 == maxToolRounds) {
                    results.add(BetaContentBlockParam.ofText("That was the last lookup allowed for this question. Answer now from what you have."));
                }
                added.add(BetaMessageParam.ofUserOfContentBlockParams(results));
                continue;
            }
            if (BetaStopReason.PAUSE_TURN.equals(stop)) {
                continue;
            }
            if (BetaStopReason.REFUSAL.equals(stop)) {
                answer = "I can't help with that request. For questions about FAS, try asking it another way.";
            } else {
                answer = text(reply);
                if (BetaStopReason.MAX_TOKENS.equals(stop)) {
                    answer = answer + "\n\n(The answer was cut off because it was too long. Ask a narrower question.)";
                }
                if (answer.isBlank()) {
                    answer = "I could not find an answer to that. Try asking it another way.";
                }
            }
        }
        if (answer == null) {
            answer = "I stopped after " + maxToolRounds + " lookups without an answer. Try a narrower question, or use Budget and reports > Ad hoc reports.";
        }
        return new Exchange(answer, added, used, in, out);
    }

    private BetaMessage send(List<BetaMessageParam> messages) {
        var system = List.of(
                BetaTextBlockParam.builder().text(prompt.system(dataTools))
                        .cacheControl(BetaCacheControlEphemeral.builder().ttl(BetaCacheControlEphemeral.Ttl.TTL_1H).build()).build(),
                // after the cached prefix, so a new day does not invalidate the cache
                BetaTextBlockParam.builder().text("Today is " + clock.today() + " (Philippine time).").build());
        var params = MessageCreateParams.builder().model(modelId).maxTokens(MAX_TOKENS).systemOfBetaTextBlockParams(system)
                .outputConfig(BetaOutputConfig.builder().effort(BetaOutputConfig.Effort.MEDIUM).build()).messages(messages);
        if (dataTools) {
            // the tool list stays the same on every request so the cached prefix holds
            tools.definitions().forEach(params::addTool);
        }
        if (FALLBACK_MODELS.contains(modelId)) {
            params.addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01).fallbacksDefault();
        }
        try {
            return model.send(params.build());
        } catch (RateLimitException e) {
            throw new Errors.Conflict("ASSISTANT_BUSY", "The AI assistant is busy. Try again in a minute.");
        } catch (AnthropicServiceException e) {
            log.warn("The model provider refused the assistant's request: status {}", e.statusCode(), e);
            throw new Errors.Conflict("ASSISTANT_UNAVAILABLE", "The AI assistant could not answer just now. Try again later.");
        } catch (AnthropicIoException e) {
            log.warn("The model provider could not be reached", e);
            throw new Errors.Conflict("ASSISTANT_UNAVAILABLE", "The AI assistant could not be reached. Try again later.");
        }
    }

    private static BetaContentBlockParam result(BetaToolUseBlock call, AssistantTools.Outcome outcome) {
        return BetaContentBlockParam.ofToolResult(BetaToolResultBlockParam.builder().toolUseId(call.id()).content(outcome.content())
                .isError(outcome.error()).build());
    }

    private static String text(BetaMessage reply) {
        var out = new StringBuilder();
        reply.content().forEach(b -> b.text().ifPresent(t -> {
            if (!out.isEmpty()) {
                out.append("\n\n");
            }
            out.append(t.text());
        }));
        return out.toString().strip();
    }

    private Conversations.Header owned(UUID id) {
        return conversations.find(currentUser.requireId(), id).orElseThrow(() -> new Errors.NotFound("Conversation"));
    }

    static String title(String question) {
        var oneLine = question.replaceAll("\\s+", " ").strip();
        return oneLine.length() <= TITLE_LENGTH ? oneLine : oneLine.substring(0, TITLE_LENGTH - 1).stripTrailing() + "…";
    }
}
