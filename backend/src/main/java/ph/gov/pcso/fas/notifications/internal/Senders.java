package ph.gov.pcso.fas.notifications.internal;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Value;

/**
 * Delivery channels behind a port. Real adapters are enabled by configuration; simulators exist so the flow can be
 * tested before a provider is contracted (SMS gateway: CL-041) and are refused unless
 * {@code fas.integrations.allow-simulators=true} (never in production).
 */
interface ChannelSender {

    Notification.Channel channel();

    /** Delivers or throws; the dispatcher handles retries. */
    void send(String address, String subject, String body, String link) throws Exception;

    boolean simulated();
}

/** SMTP e-mail through the approved relay ({@code spring.mail.*}, CL-041 / INT-12). */
@Component
@ConditionalOnProperty(name = {"spring.mail.host", "fas.notifications.email.from"})
class SmtpEmailSender implements ChannelSender {

    private final JavaMailSender mail;
    private final String from;
    private final String baseUrl;

    SmtpEmailSender(JavaMailSender mail, @Value("${fas.notifications.email.from}") String from,
            @Value("${fas.public-base-url:}") String baseUrl) {
        this.mail = mail;
        this.from = from;
        this.baseUrl = baseUrl;
    }

    @Override
    public Notification.Channel channel() {
        return Notification.Channel.EMAIL;
    }

    @Override
    public void send(String address, String subject, String body, String link) {
        var msg = new SimpleMailMessage();
        msg.setFrom(from);
        msg.setTo(address);
        msg.setSubject("[PCSO FAS] " + subject);
        msg.setText(body + (link == null || baseUrl.isBlank() ? "" : "\n\n" + baseUrl + link)
                + "\n\nThis is an automated message from the PCSO Financial Accounting System.");
        mail.send(msg);
    }

    @Override
    public boolean simulated() {
        return false;
    }
}

/** SIMULATOR – NOT VALIDATED. Records messages in memory and the log. */
abstract class SimulatedSender implements ChannelSender {

    private static final Logger log = LoggerFactory.getLogger(SimulatedSender.class);

    record Sent(String address, String subject, String body) {
    }

    final List<Sent> sent = new CopyOnWriteArrayList<>();
    /** Test hook: when set, the next sends fail with this message. */
    volatile String failWith;

    @Override
    public void send(String address, String subject, String body, String link) {
        if (failWith != null) {
            throw new IllegalStateException(failWith);
        }
        sent.add(new Sent(address, subject, body));
        log.info("SIMULATOR {} to {}: {}", channel(), mask(address), subject);
    }

    @Override
    public boolean simulated() {
        return true;
    }

    static String mask(String address) {
        return address == null || address.length() < 4 ? "***" : "***" + address.substring(address.length() - 4);
    }
}

@Component
@ConditionalOnProperty(name = "fas.integrations.allow-simulators", havingValue = "true")
class SimulatedEmailSender extends SimulatedSender {
    @Override
    public Notification.Channel channel() {
        return Notification.Channel.EMAIL;
    }
}

@Component
@ConditionalOnProperty(name = "fas.integrations.allow-simulators", havingValue = "true")
class SimulatedSmsSender extends SimulatedSender {
    @Override
    public Notification.Channel channel() {
        return Notification.Channel.SMS;
    }
}
