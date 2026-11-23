package ph.gov.pcso.fas.accountsreceivable.internal;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Dunning and demand letter templates from the approved {@code ar.letter-templates} setting (TOR 25.1.17-25.1.19,
 * 25.4.2). Pure. A dunning template applies once a debt is at least {@code minDays} old (e.g. 30, 60, 90); the oldest
 * template that fits is used. Placeholders are replaced from the debtor's figures; an unknown one is refused.
 */
final class LetterTemplates {

    record Template(String code, String name, String kind, String debtorType, Integer minDays, String subject, String body) {
    }

    static final Set<String> PLACEHOLDERS = Set.of("debtorName", "debtorCode", "amountDue", "oldestDate", "daysOverdue", "asOf", "letterNo");
    private static final Pattern TOKEN = Pattern.compile("\\{([A-Za-z]+)}");

    private LetterTemplates() {
    }

    static List<Template> parse(String json, ObjectMapper mapper, List<String> problems) {
        List<Template> list;
        try {
            list = mapper.readValue(json, new TypeReference<List<Template>>() {
            });
        } catch (Exception e) {
            problems.add("ar.letter-templates must be a JSON list of {code, name, kind, debtorType, minDays, subject, body}");
            return List.of();
        }
        var codes = new HashSet<String>();
        for (var t : list) {
            var c = t.code() == null ? "" : t.code();
            if (c.isBlank() || !codes.add(c)) {
                problems.add("Every template needs a unique code (" + c + ")");
            }
            if (!"DUNNING".equals(t.kind()) && !"DEMAND".equals(t.kind())) {
                problems.add(c + ": kind must be DUNNING or DEMAND");
            }
            if (!"AGENT".equals(t.debtorType()) && !"EMPLOYEE".equals(t.debtorType())) {
                problems.add(c + ": debtorType must be AGENT or EMPLOYEE");
            }
            if ("DUNNING".equals(t.kind()) && (t.minDays() == null || t.minDays() < 0)) {
                problems.add(c + ": a DUNNING template needs minDays (e.g. 30, 60, 90)");
            }
            if (t.subject() == null || t.subject().isBlank() || t.body() == null || t.body().isBlank()) {
                problems.add(c + ": subject and body are required");
            }
            for (var text : new String[] {t.subject(), t.body()}) {
                if (text == null) {
                    continue;
                }
                var m = TOKEN.matcher(text);
                while (m.find()) {
                    if (!PLACEHOLDERS.contains(m.group(1))) {
                        problems.add(c + ": unknown placeholder {" + m.group(1) + "}; use " + PLACEHOLDERS);
                    }
                }
            }
        }
        return list;
    }

    /** The dunning template for a debt {@code days} old: the one with the largest minDays not above it. */
    static Optional<Template> dunningFor(List<Template> list, String debtorType, long days) {
        return list.stream().filter(t -> "DUNNING".equals(t.kind()) && debtorType.equals(t.debtorType()) && t.minDays() <= days)
                .max((a, b) -> Integer.compare(a.minDays(), b.minDays()));
    }

    /** Replaces the placeholders present in {@code values}; others (e.g. {letterNo} before release) are left in place. */
    static String render(String text, Map<String, String> values) {
        var m = TOKEN.matcher(text);
        var out = new StringBuilder();
        while (m.find()) {
            var v = values.get(m.group(1));
            m.appendReplacement(out, java.util.regex.Matcher.quoteReplacement(v == null ? m.group() : v));
        }
        m.appendTail(out);
        return out.toString();
    }
}
