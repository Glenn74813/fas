package ph.gov.pcso.fas.systemconfiguration.internal;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Official document number patterns (G §7). The pattern itself is configuration approved by PCSO (CL-019); this
 * class only renders and checks it. Tokens:
 * <ul>
 *   <li>{@code {SEQ:n}} – the sequence, zero-padded to n digits (exactly once, 1 ≤ n ≤ 12)
 *   <li>{@code {YYYY}}, {@code {YY}}, {@code {MM}} – from the document's business date (calendar year;
 *       a fiscal-year token will be added with the fiscal calendar, CL-012)
 *   <li>{@code {<DIMENSION>}} – the value of a scope dimension of the series, e.g. {@code {FUND}}
 * </ul>
 * Everything else is literal and limited to A–Z, 0–9, '-', '/', '.' and space.
 */
final class NumberFormat {

    static final int MAX_LENGTH = 60;
    private static final Pattern TOKEN = Pattern.compile("\\{([A-Z][A-Z_]*)(?::(\\d+))?}"); // dimensions may hold "_" (e.g. ORG_UNIT)
    private static final Pattern LITERAL = Pattern.compile("[A-Z0-9\\-/. ]*");

    private NumberFormat() {
    }

    static List<String> validate(String pattern, Set<String> dimensions, boolean resetsYearly) {
        return validate(pattern, dimensions, resetsYearly, false);
    }

    /** As above; a series that restarts every month must also show the month ({@code {MM}}), so its numbers stay unique. */
    static List<String> validate(String pattern, Set<String> dimensions, boolean resetsYearly, boolean resetsMonthly) {
        var problems = new ArrayList<String>();
        if (pattern == null || pattern.isBlank()) {
            problems.add("Pattern is required");
            return problems;
        }
        var m = TOKEN.matcher(pattern);
        int seqCount = 0;
        boolean hasYear = false;
        boolean hasMonth = false;
        var seenDims = new java.util.HashSet<String>();
        int last = 0;
        while (m.find()) {
            var literal = pattern.substring(last, m.start());
            if (!LITERAL.matcher(literal).matches()) {
                problems.add("Literal text '" + literal + "' may contain only A-Z, 0-9, '-', '/', '.' and space");
            }
            last = m.end();
            var name = m.group(1);
            switch (name) {
                case "SEQ" -> {
                    seqCount++;
                    var width = m.group(2) == null ? 0 : Integer.parseInt(m.group(2));
                    if (width < 1 || width > 12) problems.add("{SEQ:n} needs a width between 1 and 12");
                }
                case "YYYY", "YY" -> hasYear = true;
                case "MM" -> hasMonth = true;
                default -> {
                    if (!dimensions.contains(name)) problems.add("Unknown token {" + name + "}");
                    seenDims.add(name);
                }
            }
        }
        var tail = pattern.substring(last);
        if (!LITERAL.matcher(tail).matches()) {
            problems.add("Literal text '" + tail + "' may contain only A-Z, 0-9, '-', '/', '.' and space");
        }
        if (seqCount != 1) problems.add("The pattern must contain {SEQ:n} exactly once");
        // Numbers must stay unique across scopes and resets, so every distinguishing part must appear in them.
        for (var d : dimensions) {
            if (!seenDims.contains(d)) problems.add("The pattern must include {" + d + "} because the series is kept per " + d);
        }
        if (resetsYearly && !hasYear) problems.add((resetsMonthly ? "A monthly" : "A yearly") + "-reset series must include {YYYY} or {YY}");
        if (resetsMonthly && !hasMonth) problems.add("A monthly-reset series must include {MM}");
        return problems;
    }

    static String render(String pattern, long seq, Map<String, String> scope, LocalDate businessDate) {
        var m = TOKEN.matcher(pattern);
        var out = new StringBuilder();
        while (m.find()) {
            var name = m.group(1);
            String value = switch (name) {
                case "SEQ" -> {
                    int width = Integer.parseInt(m.group(2));
                    var digits = Long.toString(seq);
                    if (digits.length() > width) {
                        throw new IllegalStateException("Sequence " + seq + " exceeds the pattern width " + width);
                    }
                    yield "0".repeat(width - digits.length()) + digits;
                }
                case "YYYY" -> String.format("%04d", businessDate.getYear());
                case "YY" -> String.format("%02d", businessDate.getYear() % 100);
                case "MM" -> String.format("%02d", businessDate.getMonthValue());
                default -> scope.get(name);
            };
            m.appendReplacement(out, Matcher.quoteReplacement(value));
        }
        m.appendTail(out);
        if (out.length() > MAX_LENGTH) {
            throw new IllegalStateException("Rendered number exceeds " + MAX_LENGTH + " characters");
        }
        return out.toString();
    }
}
