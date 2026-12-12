package ph.gov.pcso.fas.notifications.internal;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Value;

/**
 * Delivery channels behind a port. Real adapters are enabled by configuration; simulators exist so the flow can be
 * tested before a provider is contracted (SMS gateway: CL-041) and are refused unless
 * {@code fas.integrations.allow-simulators=true} (never in production).
 */
interface ChannelSender {

    Notification.Channel channel();

    /** Delivers or throws; the dispatcher handles retries. Returns the provider's message ID when it gives one (for delivery reports). */
    String send(String address, String subject, String body, String link) throws Exception;

    boolean simulated();

    /** The provider as the delivery log and the SMS usage report name it. */
    default String provider() {
        return simulated() ? "Simulator (not validated)" : getClass().getSimpleName();
    }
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

    /** Plain text and HTML (with a button to the task in FAS); the HTML is built from escaped text only. */
    @Override
    public String send(String address, String subject, String body, String link) throws Exception {
        var msg = mail.createMimeMessage();
        var helper = new MimeMessageHelper(msg, true, "UTF-8");
        helper.setFrom(from);
        helper.setTo(address);
        helper.setSubject("[PCSO FAS] " + subject);
        var url = EmailLayout.url(baseUrl, link);
        helper.setText(EmailLayout.text(body, url), EmailLayout.html(subject, body, url));
        mail.send(msg);
        return msg.getMessageID();
    }

    @Override
    public boolean simulated() {
        return false;
    }

    @Override
    public String provider() {
        return "SMTP relay";
    }
}

/** SIMULATOR – NOT VALIDATED. Records messages in memory and the log. */
abstract class SimulatedSender implements ChannelSender {

    private static final Logger log = LoggerFactory.getLogger(SimulatedSender.class);

    record Sent(String address, String subject, String body, String link) {
    }

    final List<Sent> sent = new CopyOnWriteArrayList<>();
    /** Test hook: when set, the next sends fail with this message. */
    volatile String failWith;

    @Override
    public String send(String address, String subject, String body, String link) {
        if (failWith != null) {
            throw new IllegalStateException(failWith);
        }
        sent.add(new Sent(address, subject, body, link));
        log.info("SIMULATOR {} to {}: {}", channel(), mask(address), subject);
        return "SIM-" + java.util.UUID.randomUUID();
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

    /** Named in the delivery log and the usage report; its delivery receipts come from {@code DeliveryAdmin.simulatedReceipt}. */
    @Override
    public String provider() {
        return "Simulator (demo SMS gateway)";
    }
}

/** The e-mail layout: the same text as plain text and as simple HTML with a button to the task. Pure. */
final class EmailLayout {

    private EmailLayout() {
    }

    /** The full address of a FAS link, or null when there is no link or no public address is configured. */
    static String url(String baseUrl, String link) {
        if (link == null || link.isBlank() || baseUrl == null || baseUrl.isBlank()) {
            return null;
        }
        return baseUrl.replaceAll("/+$", "") + (link.startsWith("/") ? link : "/" + link);
    }

    static String text(String body, String url) {
        return body + (url == null ? "" : "\n\nOpen in FAS: " + url)
                + "\n\nThis is an automated message from the PCSO Financial Accounting System. Do not reply.";
    }

    static String html(String subject, String body, String url) {
        var out = new StringBuilder();
        out.append("<!DOCTYPE html><html><body style=\"margin:0;background:#f4f6f8;font-family:Segoe UI,Arial,sans-serif;color:#1c2b39\">")
                .append("<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\"><tr><td align=\"center\" style=\"padding:24px\">")
                .append("<table role=\"presentation\" width=\"600\" cellpadding=\"0\" cellspacing=\"0\" style=\"background:#ffffff;border:1px solid #dde3ea;border-radius:8px\">")
                .append("<tr><td style=\"background:#0b3d91;color:#ffffff;padding:14px 24px;font-size:15px;font-weight:600;border-radius:8px 8px 0 0\">")
                .append("PCSO Financial Accounting System</td></tr>")
                .append("<tr><td style=\"padding:24px\"><h1 style=\"font-size:18px;margin:0 0 12px\">").append(escape(subject)).append("</h1>");
        for (var para : (body == null ? "" : body).split("\n")) {
            out.append("<p style=\"margin:0 0 10px;font-size:14px;line-height:1.5\">").append(escape(para)).append("</p>");
        }
        if (url != null) {
            out.append("<p style=\"margin:20px 0 0\"><a href=\"").append(escape(url))
                    .append("\" style=\"background:#0b3d91;color:#ffffff;text-decoration:none;padding:10px 18px;border-radius:6px;font-size:14px;display:inline-block\">")
                    .append("Open in FAS</a></p>");
        }
        out.append("</td></tr><tr><td style=\"padding:12px 24px;border-top:1px solid #dde3ea;font-size:12px;color:#5b6b7b\">")
                .append("This is an automated message from the PCSO Financial Accounting System. Do not reply. ")
                .append("You can choose which notices you also receive by e-mail or SMS under Notifications, Notification settings.")
                .append("</td></tr></table></td></tr></table></body></html>");
        return out.toString();
    }

    static String escape(String s) {
        if (s == null) {
            return "";
        }
        var out = new StringBuilder(s.length());
        for (char c : s.toCharArray()) {
            switch (c) {
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '&' -> out.append("&amp;");
                case '"' -> out.append("&quot;");
                case '\'' -> out.append("&#39;");
                default -> out.append(c);
            }
        }
        return out.toString();
    }
}
