package ph.gov.pcso.fas.assistant.internal;

import com.anthropic.core.ObjectMappers;
import com.anthropic.models.beta.messages.BetaMessageParam;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The assistant's conversations ({@code ai.conversation}, {@code ai.conversation_turn}). Every read is by owner. */
@Repository
class Conversations {

    private static final TypeReference<List<BetaMessageParam>> MESSAGES = new TypeReference<>() {
    };

    record Summary(UUID id, String title, LocalDateTime updatedAt) {
    }

    record Turn(int seq, String question, String answer, String toolsUsed, LocalDateTime createdAt) {
    }

    record Header(long id, UUID publicId, String title) {
    }

    private final JdbcClient jdbc;

    Conversations(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    List<Summary> list(long userId) {
        return jdbc.sql("""
                SELECT TOP 100 public_id, title, updated_at FROM ai.conversation
                WHERE user_id = :u AND archived = 0 ORDER BY updated_at DESC
                """).param("u", userId).query((rs, n) -> new Summary(rs.getObject(1, UUID.class), rs.getString(2),
                rs.getTimestamp(3).toLocalDateTime())).list();
    }

    Optional<Header> find(long userId, UUID publicId) {
        return jdbc.sql("SELECT id, public_id, title FROM ai.conversation WHERE public_id = :id AND user_id = :u AND archived = 0")
                .param("id", publicId).param("u", userId)
                .query((rs, n) -> new Header(rs.getLong(1), rs.getObject(2, UUID.class), rs.getString(3))).optional();
    }

    List<Turn> turns(long conversationId) {
        return jdbc.sql("""
                SELECT seq, question, answer, tools_used, created_at FROM ai.conversation_turn
                WHERE conversation_id = :c ORDER BY seq
                """).param("c", conversationId).query((rs, n) -> new Turn(rs.getInt(1), rs.getString(2), rs.getString(3), rs.getString(4),
                rs.getTimestamp(5).toLocalDateTime())).list();
    }

    /** The whole exchange with the model so far, in order, as it was sent and received. */
    List<BetaMessageParam> history(long conversationId) {
        var out = new ArrayList<BetaMessageParam>();
        jdbc.sql("SELECT api_messages FROM ai.conversation_turn WHERE conversation_id = :c ORDER BY seq").param("c", conversationId)
                .query(String.class).list().forEach(j -> out.addAll(read(j)));
        return out;
    }

    Header create(long userId, String title, LocalDateTime now) {
        var publicId = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO ai.conversation (public_id, user_id, title, archived, created_at, updated_at, row_version)
                VALUES (:p, :u, :t, 0, :now, :now, 0)
                """).param("p", publicId).param("u", userId).param("t", title).param("now", now).update();
        var id = jdbc.sql("SELECT id FROM ai.conversation WHERE public_id = :p").param("p", publicId).query(Long.class).single();
        return new Header(id, publicId, title);
    }

    void addTurn(long conversationId, String question, String answer, String toolsUsed, List<BetaMessageParam> messages, String model,
            long inputTokens, long outputTokens, LocalDateTime now) {
        jdbc.sql("""
                INSERT INTO ai.conversation_turn (conversation_id, seq, question, answer, tools_used, api_messages, model, input_tokens,
                                                  output_tokens, created_at)
                SELECT :c, COALESCE(MAX(seq), 0) + 1, :q, :a, :tools, :msgs, :model, :in, :out, :now
                FROM ai.conversation_turn WITH (UPDLOCK, HOLDLOCK) WHERE conversation_id = :c
                """).param("c", conversationId).param("q", question).param("a", answer).param("tools", toolsUsed).param("msgs", write(messages))
                .param("model", model).param("in", inputTokens).param("out", outputTokens).param("now", now).update();
        jdbc.sql("UPDATE ai.conversation SET updated_at = :now, row_version = row_version + 1 WHERE id = :c").param("now", now)
                .param("c", conversationId).update();
    }

    boolean archive(long userId, UUID publicId) {
        return jdbc.sql("UPDATE ai.conversation SET archived = 1, row_version = row_version + 1 WHERE public_id = :id AND user_id = :u AND archived = 0")
                .param("id", publicId).param("u", userId).update() == 1;
    }

    static String write(List<BetaMessageParam> messages) {
        try {
            return ObjectMappers.jsonMapper().writerFor(MESSAGES).writeValueAsString(messages);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("The conversation could not be stored", e);
        }
    }

    static List<BetaMessageParam> read(String json) {
        try {
            return ObjectMappers.jsonMapper().readValue(json, MESSAGES);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("A stored conversation could not be read", e);
        }
    }
}
