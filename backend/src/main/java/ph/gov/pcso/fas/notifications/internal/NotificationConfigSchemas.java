package ph.gov.pcso.fas.notifications.internal;

import static ph.gov.pcso.fas.systemconfiguration.ConfigSchema.*;

import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ConfigSchema;
import ph.gov.pcso.fas.systemconfiguration.ConfigSchemaContributor;

/** Form of the notification templates (Increment 161), checked by NotificationTemplatesValidator; the categories come from {@link NoticeKinds}. */
@Component
class NotificationConfigSchemas implements ConfigSchemaContributor {

    @Override
    public List<ConfigSchema> schemas() {
        var categories = new ArrayList<String>();
        categories.add("*=Every other kind of notice");
        NoticeKinds.ALL.forEach(k -> categories.add(k.category() + "=" + k.label()));
        for (var c : List.of(NoticeKinds.SMS_VERIFY, "INTEGRATION", "REPORT", "RETENTION", "BILLING", "INVENTORY", "SECURITY", "SYSTEM")) {
            if (categories.stream().noneMatch(o -> o.startsWith(c + "="))) {
                categories.add(c + "=" + NoticeKinds.label(c));
            }
        }
        return List.of(new ConfigSchema("notifications.templates", Group.NOTIFICATIONS, "Notification message templates",
                "The e-mail subject and body and the SMS text of each kind of notice. Use {subject}, {body}, {name} and {link} for the notice's own "
                        + "subject, text, the person's name and the link to the document. An SMS is at most 100 characters besides these.",
                "TOR 8.1-8.2; RA 10173 (no personal data beyond what the notice needs)",
                "[{\"category\":\"TASK_PENDING\",\"subject\":\"Action needed: {subject}\",\"body\":\"Good day, {name}.\\n{body}\",\"sms\":\"PCSO FAS: {subject}\"}]",
                table("", "Templates",
                        choice("category", "Kind of notice", categories.toArray(String[]::new)).req().distinct(),
                        text("subject", "E-mail subject").maxLength(200),
                        longText("body", "E-mail body"),
                        text("sms", "SMS text").maxLength(160))));
    }
}
