package ph.gov.pcso.fas.assistant.internal;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.models.beta.messages.BetaMessage;
import com.anthropic.models.beta.messages.MessageCreateParams;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/**
 * Anthropic's Messages API through the official SDK. Chosen with {@code fas.assistant.enabled=true}; the key comes from
 * {@code FAS_ASSISTANT_API_KEY} in the server's secret store, never from the database or the screen. The SDK retries
 * rate limits and overloads itself (twice, with back-off).
 */
@Component
@Primary
@ConditionalOnProperty(name = "fas.assistant.enabled", havingValue = "true")
class ClaudeGateway implements ModelGateway {

    private final AnthropicClient client;

    ClaudeGateway(@Value("${fas.assistant.api-key}") String apiKey, @Value("${fas.assistant.timeout:PT3M}") Duration timeout) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("FAS_ASSISTANT_API_KEY is required when the AI assistant is enabled");
        }
        this.client = AnthropicOkHttpClient.builder().apiKey(apiKey.trim()).timeout(timeout).maxRetries(2).build();
    }

    @Override
    public boolean available() {
        return true;
    }

    @Override
    public BetaMessage send(MessageCreateParams params) {
        return client.beta().messages().create(params);
    }

    @PreDestroy
    void close() {
        client.close();
    }
}
