package ph.gov.pcso.fas.systemconfiguration.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.systemconfiguration.DataValidation;
import ph.gov.pcso.fas.systemconfiguration.ValidationTarget;
import ph.gov.pcso.fas.systemconfiguration.ValidationTarget.Kind;

/**
 * The user-defined validation rules of one target (TOR 1.12) and their evaluation. Pure: no database, no clock.
 *
 * <p>A rule tests one field ({@code check}), optionally only when a condition on another field holds ({@code when}).
 * A rule on a line field is applied to each line; its condition may test the same line or the record. A blank value
 * passes every check but {@code REQUIRED}, so "required" and "format" are separate rules.
 *
 * <p>Ranges ({@code BETWEEN}, e.g. an account code range) and prefixes ({@code STARTS_WITH}) apply to checks and to
 * conditions; a check or a condition may also compare a field with another field of the same kind
 * ({@code otherField}), e.g. the document date on or before the posting date (TOR 2.1.11, 2.1.12). A line field may be
 * compared with a field of the same line or of the record.
 */
final class ValidationRules {

    static final int MAX_RULES = 50;
    static final int MAX_VALUES = 100;
    static final int MAX_PATTERN = 200;
    static final int MAX_MESSAGE = 300;
    static final long PATTERN_BUDGET_NANOS = 50_000_000L; // a pattern gets 50 ms per value

    enum Check {
        REQUIRED, MIN_LENGTH, MAX_LENGTH, PATTERN, ONE_OF, NOT_ONE_OF, MIN, MAX, NOT_FUTURE, MAX_AGE_DAYS,
        STARTS_WITH, BETWEEN, SAME_AS_FIELD, NOT_SAME_AS_FIELD, AT_MOST_FIELD, AT_LEAST_FIELD;

        boolean fits(Kind kind) {
            return switch (this) {
                case REQUIRED, BETWEEN, SAME_AS_FIELD, NOT_SAME_AS_FIELD -> true;
                case MIN_LENGTH, MAX_LENGTH, PATTERN, ONE_OF, NOT_ONE_OF, STARTS_WITH -> kind == Kind.TEXT;
                case MIN, MAX -> kind == Kind.AMOUNT;
                case NOT_FUTURE, MAX_AGE_DAYS -> kind == Kind.DATE;
                case AT_MOST_FIELD, AT_LEAST_FIELD -> kind != Kind.TEXT;
            };
        }

        boolean comparesFields() {
            return this == SAME_AS_FIELD || this == NOT_SAME_AS_FIELD || this == AT_MOST_FIELD || this == AT_LEAST_FIELD;
        }

        boolean needsNumber() {
            return this == MIN_LENGTH || this == MAX_LENGTH || this == MIN || this == MAX || this == MAX_AGE_DAYS;
        }
    }

    enum Op {
        IS, IS_NOT, BLANK, NOT_BLANK, MORE_THAN, LESS_THAN, AT_LEAST, AT_MOST, STARTS_WITH, BETWEEN,
        SAME_AS_FIELD, NOT_SAME_AS_FIELD, MORE_THAN_FIELD, LESS_THAN_FIELD;

        boolean fits(Kind kind) {
            return switch (this) {
                case IS, IS_NOT, BLANK, NOT_BLANK, BETWEEN, SAME_AS_FIELD, NOT_SAME_AS_FIELD -> true;
                case MORE_THAN, LESS_THAN, AT_LEAST, AT_MOST -> kind == Kind.AMOUNT;
                case STARTS_WITH -> kind == Kind.TEXT;
                case MORE_THAN_FIELD, LESS_THAN_FIELD -> kind != Kind.TEXT;
            };
        }

        boolean comparesFields() {
            return this == SAME_AS_FIELD || this == NOT_SAME_AS_FIELD || this == MORE_THAN_FIELD || this == LESS_THAN_FIELD;
        }
    }

    /** {@code otherField} names the field compared with by the {@code *_FIELD} operators. */
    record Condition(String field, String op, List<String> values, String otherField) {
        Condition(String field, String op, List<String> values) {
            this(field, op, values, null);
        }
    }

    /**
     * One rule as stored. {@code number} is a length, an amount or a number of days; {@code text} is a pattern;
     * {@code values} the list, prefixes or the two ends of a range; {@code otherField} the field a {@code *_FIELD} check
     * compares with.
     */
    record Rule(String id, String name, String field, String check, BigDecimal number, String text, List<String> values,
            Condition when, String message, String otherField) {
        Rule(String id, String name, String field, String check, BigDecimal number, String text, List<String> values,
                Condition when, String message) {
            this(id, name, field, check, number, text, values, when, message, null);
        }

        Rule withId(String newId) {
            return new Rule(newId, name, field, check, number, text, values, when, message, otherField);
        }
    }

    record RuleSet(List<Rule> rules) {
        RuleSet {
            rules = rules == null ? List.of() : rules;
        }
    }

    private ValidationRules() {
    }

    /** Problems with a rule set for {@code target}; empty if it can be approved. Rules are numbered from 1. */
    static List<String> problems(ValidationTarget target, RuleSet set) {
        var p = new ArrayList<String>();
        if (set.rules().size() > MAX_RULES) {
            p.add("At most " + MAX_RULES + " rules per kind of record");
        }
        var ids = new HashSet<String>();
        for (int i = 0; i < set.rules().size(); i++) {
            var r = set.rules().get(i);
            var at = "Rule " + (i + 1) + ": ";
            if (r == null) {
                p.add(at + "empty");
                continue;
            }
            if (r.id() == null || r.id().isBlank() || r.id().length() > 20 || !ids.add(r.id())) {
                p.add(at + "needs its own identifier");
            }
            if (r.name() == null || r.name().isBlank() || r.name().length() > 200) {
                p.add(at + "needs a name of up to 200 characters");
            }
            if (r.message() != null && r.message().length() > MAX_MESSAGE) {
                p.add(at + "the message is longer than " + MAX_MESSAGE + " characters");
            }
            var field = field(target, r.field());
            Check check = parse(Check.class, r.check());
            if (field == null) {
                p.add(at + "unknown field " + r.field());
            }
            if (check == null) {
                p.add(at + "unknown check " + r.check());
            }
            if (field == null || check == null) {
                continue;
            }
            if (!check.fits(field.kind())) {
                p.add(at + checkLabel(check) + " does not apply to " + field.label());
            }
            if (check.needsNumber() && (r.number() == null || (check != Check.MIN && check != Check.MAX && (r.number().signum() < 0
                    || r.number().stripTrailingZeros().scale() > 0)))) {
                p.add(at + checkLabel(check) + " needs " + (check == Check.MIN || check == Check.MAX ? "an amount" : "a whole number"));
            }
            if (check == Check.PATTERN) {
                if (r.text() == null || r.text().isEmpty() || r.text().length() > MAX_PATTERN) {
                    p.add(at + "a pattern of up to " + MAX_PATTERN + " characters is needed");
                } else {
                    try {
                        Pattern.compile(r.text());
                    } catch (PatternSyntaxException e) {
                        p.add(at + "the pattern is not valid (" + e.getDescription() + ")");
                    }
                }
            }
            if ((check == Check.ONE_OF || check == Check.NOT_ONE_OF || check == Check.STARTS_WITH) && !listOk(r.values())) {
                p.add(at + "list between 1 and " + MAX_VALUES + " values");
            }
            if (check == Check.BETWEEN) {
                rangeProblem(field, r.values()).ifPresent(x -> p.add(at + x));
            }
            if (check.comparesFields()) {
                otherFieldProblem(target, field, r.otherField(), field.line()).ifPresent(x -> p.add(at + x));
            }
            if (r.when() != null) {
                var cf = field(target, r.when().field());
                Op op = parse(Op.class, r.when().op());
                if (cf == null) {
                    p.add(at + "the condition names an unknown field " + r.when().field());
                } else if (cf.line() && !field.line()) {
                    p.add(at + "a rule on the record cannot depend on a line field (" + cf.label() + ")");
                }
                if (op == null) {
                    p.add(at + "unknown condition " + r.when().op());
                } else if (cf != null) {
                    if (!op.fits(cf.kind())) {
                        p.add(at + "the condition does not apply to " + cf.label());
                    }
                    if (op.comparesFields()) {
                        otherFieldProblem(target, cf, r.when().otherField(), field.line()).ifPresent(x -> p.add(at + "the condition: " + x));
                    } else if (op == Op.BETWEEN) {
                        rangeProblem(cf, r.when().values()).ifPresent(x -> p.add(at + "the condition: " + x));
                    } else if (op != Op.BLANK && op != Op.NOT_BLANK) {
                        if (!listOk(r.when().values())) {
                            p.add(at + "the condition needs between 1 and " + MAX_VALUES + " values");
                        } else if (cf.kind() == Kind.AMOUNT && r.when().values().stream().anyMatch(v -> amount(v) == null)) {
                            p.add(at + "the condition on " + cf.label() + " needs amounts");
                        } else if (cf.kind() == Kind.DATE && r.when().values().stream().anyMatch(v -> date(v) == null)) {
                            p.add(at + "the condition on " + cf.label() + " needs dates (YYYY-MM-DD)");
                        }
                    }
                }
            }
        }
        return p;
    }

    /** The two ends of a range, in order and of the field's kind. */
    private static Optional<String> rangeProblem(ValidationTarget.Field field, List<String> values) {
        if (values == null || values.size() != 2 || values.stream().anyMatch(v -> v == null || v.isBlank() || v.length() > 200)) {
            return Optional.of("a range needs a lowest and a highest value");
        }
        if (field.kind() == Kind.AMOUNT && values.stream().anyMatch(v -> amount(v) == null)) {
            return Optional.of("the range of " + field.label() + " needs amounts");
        }
        if (field.kind() == Kind.DATE && values.stream().anyMatch(v -> date(v) == null)) {
            return Optional.of("the range of " + field.label() + " needs dates (YYYY-MM-DD)");
        }
        if (compare(field.kind(), values.get(0), values.get(1)) > 0) {
            return Optional.of("the range of " + field.label() + " starts after it ends");
        }
        return Optional.empty();
    }

    /** The field a comparison names: known, not the field itself, of the same kind, and not a line field for a record rule. */
    private static Optional<String> otherFieldProblem(ValidationTarget target, ValidationTarget.Field field, String other, boolean lineRule) {
        var o = field(target, other);
        if (o == null) {
            return Optional.of("name the field to compare " + field.label() + " with");
        }
        if (o.key().equals(field.key())) {
            return Optional.of(field.label() + " cannot be compared with itself");
        }
        if (o.kind() != field.kind()) {
            return Optional.of(field.label() + " and " + o.label() + " are not the same kind of value");
        }
        if (o.line() && !lineRule) {
            return Optional.of("a rule on the record cannot depend on a line field (" + o.label() + ")");
        }
        return Optional.empty();
    }

    /** The broken rules. Assumes {@code set} passed {@link #problems}. */
    static List<DomainException.Violation> evaluate(ValidationTarget target, RuleSet set, LocalDate today,
            DataValidation.Subject subject) {
        return broken(target, set, today, subject).stream().map(Broken::violation).toList();
    }

    /** One failed check and the rule it broke. */
    record Broken(Rule rule, DomainException.Violation violation) {
    }

    /** As {@link #evaluate}, keeping the rule each violation comes from (so an error can name it). */
    static List<Broken> broken(ValidationTarget target, RuleSet set, LocalDate today, DataValidation.Subject subject) {
        var out = new ArrayList<Broken>();
        for (var r : set.rules()) {
            var field = field(target, r.field());
            if (field == null) {
                continue;
            }
            if (field.line()) {
                for (int i = 0; i < subject.lines().size(); i++) {
                    var line = subject.lines().get(i);
                    if (applies(target, r, subject.values(), line) && !passes(target, r, field, line.get(field.key()), today, subject.values(), line)) {
                        out.add(new Broken(r, new DomainException.Violation("lines[" + i + "]." + field.key(), "USER_RULE",
                                "Line " + (i + 1) + ": " + message(target, r, field))));
                    }
                }
            } else if (applies(target, r, subject.values(), Map.of())
                    && !passes(target, r, field, subject.values().get(field.key()), today, subject.values(), Map.of())) {
                out.add(new Broken(r, new DomainException.Violation(field.key(), "USER_RULE", message(target, r, field))));
            }
        }
        return out;
    }

    private static boolean applies(ValidationTarget target, Rule r, Map<String, Object> record, Map<String, Object> line) {
        if (r.when() == null) {
            return true;
        }
        var cf = field(target, r.when().field());
        if (cf == null) {
            return false;
        }
        var raw = cf.line() ? line.get(cf.key()) : record.get(cf.key());
        var op = Op.valueOf(r.when().op().trim().toUpperCase(Locale.ROOT));
        if (op == Op.BLANK || op == Op.NOT_BLANK) {
            return blank(raw) == (op == Op.BLANK);
        }
        if (op.comparesFields()) {
            var of = field(target, r.when().otherField());
            var other = of == null ? null : of.line() ? line.get(of.key()) : record.get(of.key());
            if (blank(raw) || blank(other)) {
                return op == Op.NOT_SAME_AS_FIELD && blank(raw) != blank(other);
            }
            int c = compareValues(cf.kind(), raw, other);
            return switch (op) {
                case SAME_AS_FIELD -> c == 0;
                case NOT_SAME_AS_FIELD -> c != 0;
                case MORE_THAN_FIELD -> c > 0;
                case LESS_THAN_FIELD -> c < 0;
                default -> false;
            };
        }
        if (blank(raw)) {
            return op == Op.IS_NOT;
        }
        var values = r.when().values();
        return switch (op) {
            case IS -> values.stream().anyMatch(v -> same(cf.kind(), raw, v));
            case IS_NOT -> values.stream().noneMatch(v -> same(cf.kind(), raw, v));
            case MORE_THAN -> cmp(raw, values.get(0)) > 0;
            case LESS_THAN -> cmp(raw, values.get(0)) < 0;
            case AT_LEAST -> cmp(raw, values.get(0)) >= 0;
            case AT_MOST -> cmp(raw, values.get(0)) <= 0;
            case STARTS_WITH -> values.stream().anyMatch(v -> startsWith(raw, v));
            case BETWEEN -> inRange(cf.kind(), raw, values);
            default -> false;
        };
    }

    private static boolean passes(ValidationTarget target, Rule r, ValidationTarget.Field field, Object raw, LocalDate today,
            Map<String, Object> record, Map<String, Object> line) {
        var check = Check.valueOf(r.check().trim().toUpperCase(Locale.ROOT));
        if (blank(raw)) {
            return check != Check.REQUIRED;
        }
        if (check.comparesFields()) {
            var of = field(target, r.otherField());
            var other = of == null ? null : of.line() ? line.get(of.key()) : record.get(of.key());
            if (blank(other)) {
                return check != Check.SAME_AS_FIELD; // nothing to compare with: only "the same as" fails
            }
            int c = compareValues(field.kind(), raw, other);
            return switch (check) {
                case SAME_AS_FIELD -> c == 0;
                case NOT_SAME_AS_FIELD -> c != 0;
                case AT_MOST_FIELD -> c <= 0;
                case AT_LEAST_FIELD -> c >= 0;
                default -> true;
            };
        }
        return switch (check) {
            case REQUIRED -> true;
            case MIN_LENGTH -> text(raw).length() >= r.number().intValue();
            case MAX_LENGTH -> text(raw).length() <= r.number().intValue();
            case PATTERN -> matches(r.text(), text(raw));
            case ONE_OF -> r.values().stream().anyMatch(v -> same(field.kind(), raw, v));
            case NOT_ONE_OF -> r.values().stream().noneMatch(v -> same(field.kind(), raw, v));
            case MIN -> number(raw) != null && number(raw).compareTo(r.number()) >= 0;
            case MAX -> number(raw) != null && number(raw).compareTo(r.number()) <= 0;
            case NOT_FUTURE -> asDate(raw) != null && !asDate(raw).isAfter(today);
            case MAX_AGE_DAYS -> asDate(raw) != null && !asDate(raw).isBefore(today.minusDays(r.number().longValue()));
            case STARTS_WITH -> r.values().stream().anyMatch(v -> startsWith(raw, v));
            case BETWEEN -> inRange(field.kind(), raw, r.values());
            case SAME_AS_FIELD, NOT_SAME_AS_FIELD, AT_MOST_FIELD, AT_LEAST_FIELD -> true;
        };
    }

    private static boolean startsWith(Object raw, String prefix) {
        return text(raw).toUpperCase(Locale.ROOT).startsWith(prefix.trim().toUpperCase(Locale.ROOT));
    }

    /** Within the two ends, both included; text compares in alphabetical order, ignoring case (e.g. account codes). */
    private static boolean inRange(Kind kind, Object raw, List<String> range) {
        var v = kind == Kind.TEXT ? text(raw) : kind == Kind.AMOUNT ? number(raw) : asDate(raw);
        if (v == null) {
            return false;
        }
        return compareValues(kind, v, range.get(0)) >= 0 && compareValues(kind, v, range.get(1)) <= 0;
    }

    /** Compares two values of a kind (either may be text); unreadable values compare as equal. */
    static int compareValues(Kind kind, Object a, Object b) {
        return switch (kind) {
            case TEXT -> text(a).compareToIgnoreCase(text(b));
            case AMOUNT -> {
                var x = number(a);
                var y = number(b);
                yield x == null || y == null ? 0 : x.compareTo(y);
            }
            case DATE -> {
                var x = asDate(a);
                var y = asDate(b);
                yield x == null || y == null ? 0 : x.compareTo(y);
            }
        };
    }

    private static int compare(Kind kind, String a, String b) {
        return compareValues(kind, a, b);
    }

    /** The whole value must match. A pattern that runs too long counts as not matching, so it cannot stall a save. */
    static boolean matches(String pattern, String value) {
        try {
            return Pattern.compile(pattern).matcher(new Budgeted(value, System.nanoTime() + PATTERN_BUDGET_NANOS)).matches();
        } catch (Budgeted.OutOfTime e) {
            return false;
        }
    }

    static String message(Rule r, ValidationTarget.Field field) {
        return message(null, r, field);
    }

    static String message(ValidationTarget target, Rule r, ValidationTarget.Field field) {
        if (r.message() != null && !r.message().isBlank()) {
            return r.message().trim();
        }
        var n = r.number() == null ? "" : r.number().stripTrailingZeros().toPlainString();
        var label = field.label();
        return switch (Check.valueOf(r.check().trim().toUpperCase(Locale.ROOT))) {
            case REQUIRED -> label + " is required";
            case MIN_LENGTH -> label + " needs at least " + n + " characters";
            case MAX_LENGTH -> label + " allows at most " + n + " characters";
            case PATTERN -> label + " is not in the required format";
            case ONE_OF -> label + " must be one of " + String.join(", ", r.values());
            case NOT_ONE_OF -> label + " cannot be " + String.join(", ", r.values());
            case MIN -> label + " must be at least " + n;
            case MAX -> label + " cannot exceed " + n;
            case NOT_FUTURE -> label + " cannot be in the future";
            case MAX_AGE_DAYS -> label + " cannot be more than " + n + " days ago";
            case STARTS_WITH -> label + " must start with " + String.join(", ", r.values());
            case BETWEEN -> label + " must be from " + r.values().get(0) + " to " + r.values().get(1);
            case SAME_AS_FIELD -> label + " must be the same as " + otherLabel(target, r);
            case NOT_SAME_AS_FIELD -> label + " cannot be the same as " + otherLabel(target, r);
            case AT_MOST_FIELD -> label + (field.kind() == Kind.DATE ? " cannot be after " : " cannot exceed ") + otherLabel(target, r);
            case AT_LEAST_FIELD -> label + (field.kind() == Kind.DATE ? " cannot be before " : " cannot be less than ") + otherLabel(target, r);
        };
    }

    private static String otherLabel(ValidationTarget target, Rule r) {
        var o = target == null ? null : field(target, r.otherField());
        return o == null ? String.valueOf(r.otherField()) : o.label().toLowerCase(Locale.ROOT);
    }

    static String checkLabel(Check c) {
        return switch (c) {
            case REQUIRED -> "Required";
            case MIN_LENGTH -> "At least N characters";
            case MAX_LENGTH -> "At most N characters";
            case PATTERN -> "Format";
            case ONE_OF -> "One of";
            case NOT_ONE_OF -> "None of";
            case MIN -> "At least";
            case MAX -> "At most";
            case NOT_FUTURE -> "Not in the future";
            case MAX_AGE_DAYS -> "Not older than N days";
            case STARTS_WITH -> "Starts with";
            case BETWEEN -> "In the range";
            case SAME_AS_FIELD -> "Same as another field";
            case NOT_SAME_AS_FIELD -> "Different from another field";
            case AT_MOST_FIELD -> "At most / on or before another field";
            case AT_LEAST_FIELD -> "At least / on or after another field";
        };
    }

    static ValidationTarget.Field field(ValidationTarget target, String key) {
        return key == null ? null : target.fields().stream().filter(f -> f.key().equals(key)).findFirst().orElse(null);
    }

    private static <E extends Enum<E>> E parse(Class<E> type, String name) {
        if (name == null) {
            return null;
        }
        try {
            return Enum.valueOf(type, name.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static boolean listOk(List<String> values) {
        return values != null && !values.isEmpty() && values.size() <= MAX_VALUES
                && values.stream().allMatch(v -> v != null && !v.isBlank() && v.length() <= 200);
    }

    private static boolean blank(Object v) {
        return v == null || (v instanceof CharSequence s && s.toString().isBlank());
    }

    private static String text(Object v) {
        return v.toString().trim();
    }

    private static boolean same(Kind kind, Object raw, String value) {
        return switch (kind) {
            case TEXT -> text(raw).equalsIgnoreCase(value.trim());
            case AMOUNT -> {
                var a = amount(value);
                yield a != null && number(raw) != null && number(raw).compareTo(a) == 0;
            }
            case DATE -> asDate(raw) != null && asDate(raw).equals(date(value));
        };
    }

    private static int cmp(Object raw, String value) {
        var a = amount(value);
        var n = number(raw);
        return a == null || n == null ? 0 : n.compareTo(a);
    }

    private static BigDecimal number(Object v) {
        return v instanceof BigDecimal b ? b : v instanceof Number n ? new BigDecimal(n.toString()) : amount(v.toString());
    }

    private static LocalDate asDate(Object v) {
        return v instanceof LocalDate d ? d : date(v.toString());
    }

    static BigDecimal amount(String s) {
        try {
            return new BigDecimal(s.trim().replace(",", ""));
        } catch (RuntimeException e) {
            return null;
        }
    }

    static LocalDate date(String s) {
        try {
            return LocalDate.parse(s.trim());
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Stops a runaway pattern: every character read checks the time left. */
    private record Budgeted(CharSequence inner, long deadline) implements CharSequence {
        static final class OutOfTime extends RuntimeException {
            OutOfTime() {
                super(null, null, false, false);
            }
        }

        @Override
        public char charAt(int index) {
            if (System.nanoTime() > deadline) {
                throw new OutOfTime();
            }
            return inner.charAt(index);
        }

        @Override
        public int length() {
            return inner.length();
        }

        @Override
        public CharSequence subSequence(int start, int end) {
            return new Budgeted(inner.subSequence(start, end), deadline);
        }

        @Override
        public String toString() {
            return inner.toString();
        }
    }
}
