package ph.gov.pcso.fas.notifications.internal;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator;

/**
 * Notification message templates from the approved setting {@value #KEY} (TOR 8.1): per kind of notice, the e-mail
 * subject and body and the SMS text, wrapping what the module says. Approved, effective-dated and versioned like every
 * setting (maker-checker; the "Templates (all kinds)" screen lists their versions). A kind without a template, or
 * {@code "*"} for all others, uses the module's own words. Pure.
 */
final class NotificationTemplates {

    static final String KEY = "notifications.templates";
    static final Set<String> PLACEHOLDERS = Set.of("subject", "body", "name", "link");
    private static final Pattern TOKEN = Pattern.compile("\\{([A-Za-z]+)}");

    /** @param sms the SMS text (one segment after the placeholders are filled; longer text is cut) */
    record Template(String category, String subject, String body, String sms) {
    }

    private NotificationTemplates() {
    }

    static List<Template> parse(String json, ObjectMapper mapper, List<String> problems) {
        List<Template> list;
        try {
            list = mapper.readValue(json, new TypeReference<List<Template>>() {
            });
        } catch (Exception e) {
            problems.add(KEY + " must be a JSON list of {category, subject, body, sms}");
            return List.of();
        }
        var seen = new HashSet<String>();
        for (var t : list) {
            var c = t.category() == null ? "" : t.category().trim();
            if (c.isEmpty() || !seen.add(c)) {
                problems.add("Every template needs its own kind of notice (category), or * for all others (" + c + ")");
            }
            if (!c.equals("*") && !c.matches("[A-Z][A-Z_]{1,39}")) {
                problems.add(c + ": the kind of notice is written in capitals, e.g. TASK_PENDING");
            }
            if (blank(t.subject()) && blank(t.body()) && blank(t.sms())) {
                problems.add(c + ": give at least a subject, a body or an SMS text");
            }
            for (var text : new String[] {t.subject(), t.body(), t.sms()}) {
                if (text == null) {
                    continue;
                }
                var m = TOKEN.matcher(text);
                while (m.find()) {
                    if (!PLACEHOLDERS.contains(m.group(1))) {
                        problems.add(c + ": unknown placeholder {" + m.group(1) + "}; use " + String.join(", ", PLACEHOLDERS.stream().sorted().map(p -> "{" + p + "}").toList()));
                    }
                }
            }
            if (t.subject() != null && t.subject().length() > 200) {
                problems.add(c + ": the subject is longer than 200 characters");
            }
            if (t.sms() != null && t.sms().replaceAll("\\{[A-Za-z]+}", "").length() > 100) {
                problems.add(c + ": the SMS text around the placeholders is longer than 100 characters; an SMS is one segment of 160");
            }
        }
        return list;
    }

    static Optional<Template> forCategory(List<Template> list, String category) {
        return list.stream().filter(t -> category.equals(t.category())).findFirst()
                .or(() -> list.stream().filter(t -> "*".equals(t.category())).findFirst());
    }

    /** Fills the placeholders; a blank template part keeps {@code fallback}. */
    static String render(String template, Map<String, String> values, String fallback) {
        if (template == null || template.isBlank()) {
            return fallback;
        }
        var m = TOKEN.matcher(template);
        var out = new StringBuilder();
        while (m.find()) {
            m.appendReplacement(out, java.util.regex.Matcher.quoteReplacement(values.getOrDefault(m.group(1), "")));
        }
        m.appendTail(out);
        return out.toString();
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}

/** Checks a proposed {@value NotificationTemplates#KEY} before it can be proposed or approved. */
@Component
class NotificationTemplatesValidator implements ConfigValueValidator {

    private final ObjectMapper json;

    NotificationTemplatesValidator(ObjectMapper json) {
        this.json = json;
    }

    @Override
    public boolean supports(String key) {
        return NotificationTemplates.KEY.equals(key) || "notifications.sms.alert-percent".equals(key)
                || "notifications.sms.cost-per-segment".equals(key) || "notifications.sms.monthly-quota".equals(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        var problems = new ArrayList<String>();
        switch (key) {
            case NotificationTemplates.KEY -> NotificationTemplates.parse(value, json, problems);
            case "notifications.sms.alert-percent" -> {
                if (!value.trim().matches("\\d{1,3}") || Integer.parseInt(value.trim()) < 1 || Integer.parseInt(value.trim()) > 100) {
                    problems.add("Give a share of the quota from 1 to 100 (per cent)");
                }
            }
            case "notifications.sms.monthly-quota" -> {
                if (!value.trim().matches("\\d{1,9}") || Long.parseLong(value.trim()) < 1) {
                    problems.add("Give the number of SMS segments budgeted per month (at least 1)");
                }
            }
            default -> {
                try {
                    var cost = new java.math.BigDecimal(value.trim());
                    if (cost.signum() < 0 || cost.scale() > 4) {
                        problems.add("Give the price of one SMS segment in pesos, zero or more, up to 4 decimal places");
                    }
                } catch (NumberFormatException e) {
                    problems.add("Give the price of one SMS segment in pesos, e.g. 0.50");
                }
            }
        }
        return problems;
    }
}
