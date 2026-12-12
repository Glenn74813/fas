package ph.gov.pcso.fas.notifications.internal;

import java.util.Comparator;
import java.util.List;
import org.springframework.stereotype.Service;
import ph.gov.pcso.fas.notifications.OutboundMail;

/** Sends through the configured e-mail channel: the SMTP relay when there is one, else the simulator where it is allowed. */
@Service
class OutboundMailService implements OutboundMail {

    private final List<ChannelSender> senders;

    OutboundMailService(List<ChannelSender> senders) {
        this.senders = senders;
    }

    @Override
    public Outcome send(String to, String subject, String body) {
        var sender = senders.stream().filter(s -> s.channel() == Notification.Channel.EMAIL).min(Comparator.comparing(ChannelSender::simulated)).orElse(null);
        if (sender == null) {
            return new Outcome(false, false, "No e-mail service is set up (spring.mail.host and fas.notifications.email.from)");
        }
        if (to == null || !to.trim().matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")) {
            return new Outcome(false, sender.simulated(), "Not an e-mail address: " + to);
        }
        try {
            sender.send(to.trim(), subject, body, null);
            return new Outcome(true, sender.simulated(), null);
        } catch (Exception e) {
            return new Outcome(false, sender.simulated(), e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
    }
}
