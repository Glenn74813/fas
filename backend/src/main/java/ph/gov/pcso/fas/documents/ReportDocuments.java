package ph.gov.pcso.fas.documents;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;
import ph.gov.pcso.fas.shared.error.Errors;

/**
 * A {@link DocumentDataSource} made of several printable reports, each a {@link Report} with its fields and a filler.
 * Refs follow one convention: a document's ID; an as-of date ({@code 2026-11-10}); or a period ({@code 2026-01-01:2026-11-10}).
 * Previews are filled from the field list with synthetic values, so a report needs no hand-written sample.
 */
public abstract class ReportDocuments implements DocumentDataSource {

    /** One printable report: its type code, name, what its ref is, its fields, and how to fill them. */
    public record Report(String code, String name, String refHint, List<String> fields, Function<Request, Map<String, Object>> fill) {
    }

    /** What the reader asked to print. */
    public record Request(String ref, Map<String, String> params, LocalDate today) {

        public String param(String name) {
            var v = params.get(name);
            return v == null || v.isBlank() ? null : v.trim();
        }

        public UUID id(String what) {
            try {
                return UUID.fromString(ref);
            } catch (IllegalArgumentException e) {
                throw new Errors.NotFound(what + " " + ref);
            }
        }

        /** The as-of date of the ref (today when the ref is "today"). */
        public LocalDate asOf() {
            return ref.isBlank() || ref.equalsIgnoreCase("today") ? today : date(ref);
        }

        /** The period of a {@code from:to} ref; a single date is its month up to that date. */
        public LocalDate[] period() {
            var parts = ref.split(":");
            if (parts.length == 2) {
                var p = new LocalDate[] {date(parts[0]), date(parts[1])};
                if (p[0].isAfter(p[1])) {
                    throw new Errors.RuleViolation("PERIOD_INVALID", "The period starts after it ends");
                }
                return p;
            }
            var to = asOf();
            return new LocalDate[] {to.withDayOfMonth(1), to};
        }

        private static LocalDate date(String s) {
            try {
                return LocalDate.parse(s.trim());
            } catch (DateTimeParseException e) {
                throw new Errors.RuleViolation("DATE_INVALID", "Give the date as YYYY-MM-DD: " + s);
            }
        }
    }

    private final Map<String, Report> reports = new LinkedHashMap<>();

    /** The reports of this source, in menu order. */
    protected abstract List<Report> reports();

    /** Today, for refs that leave the date out. */
    protected abstract LocalDate today();

    private Map<String, Report> byCode() {
        if (reports.isEmpty()) {
            reports().forEach(r -> reports.put(r.code(), r));
        }
        return reports;
    }

    @Override
    public List<DocumentType> documentTypes() {
        return byCode().values().stream().map(r -> new DocumentType(r.code(), r.name(), r.refHint(), r.fields())).toList();
    }

    @Override
    public Map<String, Object> data(String documentType, String ref, Map<String, String> params) {
        var r = byCode().get(documentType);
        if (r == null) {
            throw new Errors.NotFound("Document type " + documentType);
        }
        return r.fill().apply(new Request(ref == null ? "" : ref.trim(), params == null ? Map.of() : params, today()));
    }

    @Override
    public Map<String, Object> sample(String documentType) {
        var r = byCode().get(documentType);
        return r == null ? Map.of() : sampleOf(r.fields());
    }

    // --- helpers for fillers ---

    /** "For the period 01/01/2026 to 11/10/2026". */
    public static String periodLabel(LocalDate[] p) {
        return "For the period " + DocumentFormat.date(p[0]) + " to " + DocumentFormat.date(p[1]);
    }

    public static String amount(BigDecimal v) {
        return DocumentFormat.amount(v);
    }

    /** An amount, or blank when it is zero (as on the paper forms). */
    public static String amountOrBlank(BigDecimal v) {
        return v == null || v.signum() == 0 ? "" : DocumentFormat.amount(v);
    }

    public static String qty(BigDecimal v) {
        return DocumentFormat.quantity(v);
    }

    public static String date(LocalDate d) {
        return DocumentFormat.date(d);
    }

    public static String text(Object v) {
        return v == null ? "" : v.toString();
    }

    /** UPPER_CASE codes as words: "SEMI_EXPENDABLE" → "Semi expendable". */
    public static String words(String code) {
        if (code == null || code.isBlank()) {
            return "";
        }
        var s = code.replace('_', ' ').toLowerCase(Locale.ROOT);
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    public static BigDecimal sum(Collection<BigDecimal> values) {
        return values.stream().filter(java.util.Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** Adds empty lines so a form keeps its printed height (the blank rows of the paper form). */
    public static List<Map<String, Object>> padded(List<Map<String, Object>> lines, int rows) {
        var out = new ArrayList<>(lines);
        while (out.size() < rows) {
            out.add(Map.of());
        }
        return out;
    }

    /** Names the document's approval workflows and references, so its printed signature blocks are filled. */
    public static Map<String, Object> trail(Map<String, Object> data, List<String> workflowTypes, Object... refs) {
        var r = new ArrayList<String>();
        for (var x : refs) {
            if (x != null && !x.toString().isBlank()) {
                r.add(x.toString());
            }
        }
        data.put(TRAIL, new Trail(workflowTypes, r));
        return data;
    }

    /** A map from alternating keys and values; nulls become "". */
    public static Map<String, Object> row(Object... kv) {
        var m = new HashMap<String, Object>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1] == null ? "" : kv[i + 1]);
        }
        return m;
    }

    // --- samples ---

    private static final Pattern LIST = Pattern.compile("([A-Za-z0-9_]+)\\[(.*)]");

    /** Synthetic values for a field list such as {@code ["title", "rows[propertyNo, cost]", "totals.cost"]}. */
    public static Map<String, Object> sampleOf(List<String> fields) {
        var m = new HashMap<String, Object>();
        for (var f : fields) {
            var list = LIST.matcher(f.trim());
            if (list.matches()) {
                var rows = new ArrayList<Map<String, Object>>();
                for (int i = 1; i <= 2; i++) {
                    var line = new HashMap<String, Object>();
                    for (var c : list.group(2).split(",")) {
                        line.put(c.trim(), sampleValue(c.trim(), i));
                    }
                    rows.add(line);
                }
                m.put(list.group(1), rows);
            } else if (f.contains(".")) {
                var parts = f.trim().split("\\.", 2);
                @SuppressWarnings("unchecked")
                var sub = (Map<String, Object>) m.computeIfAbsent(parts[0], k -> new HashMap<String, Object>());
                sub.put(parts[1], sampleValue(parts[1], 1));
            } else {
                m.put(f.trim(), sampleValue(f.trim(), 1));
            }
        }
        return m;
    }

    private static Object sampleValue(String name, int i) {
        var n = name.toLowerCase(Locale.ROOT);
        if (n.startsWith("is") || n.startsWith("has") || n.endsWith("check")) {
            return i == 1;
        }
        if (n.matches(".*(cost|amount|value|price|depreciation|impairment|proceeds|total|bookvalue)$")) {
            return "1,000.00";
        }
        if (n.matches(".*(qty|quantity|count|counted|found|lines|items|life|percent)$")) {
            return String.valueOf(i);
        }
        if (n.matches(".*(date|acquired|issued|returned|reported|asof|from|to|on|at)$") || n.equals("asof")) {
            return "10/30/2026";
        }
        if (n.endsWith("no") || n.endsWith("code") || n.endsWith("ref") || n.equals("reference")) {
            return "SAMPLE-000" + i;
        }
        if (n.endsWith("label")) {
            return "Sample";
        }
        return "Sample " + name.replaceAll("([a-z])([A-Z])", "$1 $2").toLowerCase(Locale.ROOT);
    }
}
