package ph.gov.pcso.fas.assistant.internal;

import com.anthropic.models.beta.messages.BetaMessage;
import com.anthropic.models.beta.messages.MessageCreateParams;

/**
 * The one place the assistant reaches the model provider. {@link ClaudeGateway} sends to Anthropic's Messages API when
 * the assistant is enabled; otherwise {@link DisabledGateway} answers that it is off and nothing leaves the server.
 */
interface ModelGateway {

    boolean available();

    BetaMessage send(MessageCreateParams params);
}
