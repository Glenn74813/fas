package ph.gov.pcso.fas.systemconfiguration.internal;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.regex.Pattern;
import ph.gov.pcso.fas.systemconfiguration.ConfigSchema;
import ph.gov.pcso.fas.systemconfiguration.ConfigSchema.Field;

/**
 * Checks a value against its setting's form (Increment 161) and words each problem by the field's label and row
 * ("Withholding taxes, row 2: Rate must be at most 1"). It only reports: the module's validator still decides whether a
 * value may be proposed, so a form that is looser or stricter than the validator never blocks or lets through a change.
 */
final class ConfigSchemaCheck {

    private ConfigSchemaCheck() {
    }

    static List<String> check(Field root, JsonNode value) {
        var out = new ArrayList<String>();
        visit(root, value, "", out);
        return out;
    }

    private static String at(String where, Field f) {
        var label = f.label() == null || f.label().isBlank() ? f.name() : f.label();
        if (label == null || label.isBlank()) {
            return where.isEmpty() ? "The value" : where;
        }
        return where.isEmpty() ? label : where + ": " + label;
    }

    private static boolean blank(JsonNode n) {
        return n == null || n.isMissingNode() || n.isNull() || (n.isTextual() && n.asText().isBlank());
    }

    private static void visit(Field f, JsonNode n, String where, List<String> out) {
        var name = at(where, f);
        if (blank(n)) {
            if (f.required()) {
                out.add(name + " is required");
            }
            return;
        }
        switch (f.kind()) {
            case TEXT, LONG_TEXT, PICK, DATE -> {
                if (!n.isTextual()) {
                    out.add(name + " must be text");
                    return;
                }
                var s = n.asText();
                if (f.maxLength() != null && s.length() > f.maxLength()) {
                    out.add(name + " must be at most " + f.maxLength() + " characters");
                }
                if (f.pattern() != null && !Pattern.compile(f.pattern()).matcher(s).matches()) {
                    out.add(name + " is not in the expected form");
                }
            }
            case ENUM -> {
                if (f.options().stream().noneMatch(o -> o.value().equalsIgnoreCase(n.asText()))) {
                    out.add(name + " must be one of: " + String.join(", ", f.options().stream().map(ConfigSchema.Option::label).toList()));
                }
            }
            case NUMBER, INTEGER -> {
                if (!n.isNumber()) {
                    out.add(name + " must be a number");
                    return;
                }
                if (f.kind() == ConfigSchema.Kind.INTEGER && (n.isFloatingPointNumber() ? n.decimalValue().stripTrailingZeros().scale() > 0 : !n.canConvertToLong())) {
                    out.add(name + " must be a whole number");
                }
                var d = n.decimalValue();
                if (f.min() != null && d.compareTo(f.min()) < 0) {
                    out.add(name + " must be at least " + plain(f.min()));
                }
                if (f.max() != null && d.compareTo(f.max()) > 0) {
                    out.add(name + " must be at most " + plain(f.max()));
                }
            }
            case BOOLEAN -> {
                if (!n.isBoolean()) {
                    out.add(name + " must be yes or no");
                }
            }
            case OBJECT -> {
                if (!n.isObject()) {
                    out.add(name + " must be a group of fields");
                    return;
                }
                for (var c : f.fields()) {
                    visit(c, n.get(c.name()), where.isEmpty() && (f.label() == null || f.label().isBlank()) ? "" : name, out);
                }
            }
            case LIST, TABLE -> {
                if (!n.isArray()) {
                    out.add(name + " must be a list");
                    return;
                }
                if (f.required() && n.isEmpty()) {
                    out.add(name + " needs at least one entry");
                }
                var seen = new HashSet<String>();
                for (int i = 0; i < n.size(); i++) {
                    var row = name + ", row " + (i + 1);
                    var e = n.get(i);
                    if (f.kind() == ConfigSchema.Kind.LIST) {
                        visit(f.item().req(), e, row, out);
                        if (f.item().unique() && !seen.add(e.asText().toUpperCase())) {
                            out.add(row + ": " + e.asText() + " is listed twice");
                        }
                    } else {
                        if (!e.isObject()) {
                            out.add(row + " must be a row of fields");
                            continue;
                        }
                        for (var c : f.fields()) {
                            visit(c, e.get(c.name()), row, out);
                        }
                    }
                }
                if (f.kind() == ConfigSchema.Kind.TABLE) {
                    for (var c : f.fields()) {
                        if (c.unique()) {
                            var vals = new HashSet<String>();
                            for (var e : n) {
                                var v = e.path(c.name());
                                if (!blank(v) && !vals.add(v.asText().toUpperCase())) {
                                    out.add(at(name, c) + ": " + v.asText() + " appears in more than one row");
                                }
                            }
                        }
                    }
                }
            }
            case MAP -> {
                if (!n.isObject()) {
                    out.add(name + " must be a table of entries");
                    return;
                }
                if (f.required() && n.isEmpty()) {
                    out.add(name + " needs at least one entry");
                }
                var it = n.fields();
                while (it.hasNext()) {
                    var e = it.next();
                    var row = name + ", " + e.getKey();
                    if (f.key() != null && f.key().kind() == ConfigSchema.Kind.ENUM
                            && f.key().options().stream().noneMatch(o -> o.value().equalsIgnoreCase(e.getKey()))) {
                        out.add(row + ": not one of " + String.join(", ", f.key().options().stream().map(ConfigSchema.Option::label).toList()));
                    }
                    visit(f.item().req(), e.getValue(), row, out);
                }
            }
        }
    }

    private static String plain(BigDecimal d) {
        return d.stripTrailingZeros().toPlainString();
    }
}
