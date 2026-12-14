package ph.gov.pcso.fas.assistant.internal;

import com.anthropic.models.beta.messages.BetaMessage;
import com.anthropic.models.beta.messages.MessageCreateParams;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.error.Errors;

/** Stands in while the assistant is off: nothing is sent anywhere. */
@Component
class DisabledGateway implements ModelGateway {

    @Override
    public boolean available() {
        return false;
    }

    @Override
    public BetaMessage send(MessageCreateParams params) {
        throw new Errors.RuleViolation("ASSISTANT_OFF", "The AI assistant is not turned on for this installation.");
    }
}
