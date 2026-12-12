package ph.gov.pcso.fas.checkmanagement.internal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;

/**
 * The rules of the cash requirement report (TOR 15.1), each an approved, effective-dated setting a maker proposes and
 * another person approves (Settings screen). Until PCSO's own value is approved the placeholder of
 * {@link CashRequirementPlaceholders} is in force, and the report says so on its heading:
 * <ul>
 * <li>{@value #DUE_RULE_KEY}: how a voucher's due date is worked out, and the payment term of a supplier with none;</li>
 * <li>{@value #BUCKETS_KEY}: the due buckets, in order, contiguous and not overlapping;</li>
 * <li>{@value #OBLIGATIONS_KEY}: whether approved purchase orders not yet vouchered count as cash required.</li>
 * </ul>
 */
@Component
class CashRequirementSettings {

    static final String DUE_RULE_KEY = "checks.cash-requirement.due-date-rule";
    static final String BUCKETS_KEY = "checks.cash-requirement.buckets";
    static final String OBLIGATIONS_KEY = "checks.cash-requirement.include-obligations";

    /** The ways a due date is worked out. */
    enum Basis {
        /** The latest billing's received date (else its invoice date, else the voucher date) plus the supplier's terms. */
        BILLING_RECEIVED_PLUS_TERMS("Latest billing received (else invoiced, else voucher) date plus the supplier's payment terms"),
        /** The latest billing's invoice date (else the voucher date) plus the supplier's terms. */
        INVOICE_DATE_PLUS_TERMS("Latest billing invoice date (else voucher date) plus the supplier's payment terms"),
        /** The voucher date plus the supplier's terms. */
        VOUCHER_DATE_PLUS_TERMS("Voucher date plus the supplier's payment terms"),
        /** The voucher date plus a fixed number of days for every supplier. */
        VOUCHER_DATE_PLUS_FIXED_DAYS("Voucher date plus a fixed number of days");

        final String label;

        Basis(String label) {
            this.label = label;
        }
    }

    /** {@code fixedDays}: only with VOUCHER_DATE_PLUS_FIXED_DAYS; {@code defaultTermsDays}: for a supplier without payment terms. */
    record DueRule(Basis basis, Integer fixedDays, int defaultTermsDays) {

        /** The due date from the dates of a document: {@code billingReceived} and {@code billingInvoice} may be null. */
        LocalDate due(LocalDate voucherDate, LocalDate billingReceived, LocalDate billingInvoice, Integer supplierTerms) {
            int terms = supplierTerms == null ? defaultTermsDays : supplierTerms;
            return switch (basis) {
                case BILLING_RECEIVED_PLUS_TERMS -> first(billingReceived, billingInvoice, voucherDate).plusDays(terms);
                case INVOICE_DATE_PLUS_TERMS -> first(billingInvoice, voucherDate, voucherDate).plusDays(terms);
                case VOUCHER_DATE_PLUS_TERMS -> voucherDate.plusDays(terms);
                case VOUCHER_DATE_PLUS_FIXED_DAYS -> voucherDate.plusDays(fixedDays);
            };
        }

        /** An approved obligation not yet vouchered falls due its expected delivery plus the same terms. */
        LocalDate obligationDue(LocalDate expectedDelivery, Integer supplierTerms) {
            return basis == Basis.VOUCHER_DATE_PLUS_FIXED_DAYS ? expectedDelivery.plusDays(fixedDays)
                    : expectedDelivery.plusDays(supplierTerms == null ? defaultTermsDays : supplierTerms);
        }

        String describe() {
            var s = basis == Basis.VOUCHER_DATE_PLUS_FIXED_DAYS ? "Voucher date plus " + fixedDays + " days" : basis.label;
            return basis == Basis.VOUCHER_DATE_PLUS_FIXED_DAYS ? s : s + "; suppliers without terms: " + defaultTermsDays + " days";
        }

        private static LocalDate first(LocalDate a, LocalDate b, LocalDate c) {
            return a != null ? a : b != null ? b : c;
        }
    }

    /** A due bucket: {@code fromDays} null for the first (open below), {@code toDays} null for the last (open above). */
    record BucketDef(String code, String label, Integer fromDays, Integer toDays) {

        boolean holds(long days) {
            return (fromDays == null || days >= fromDays) && (toDays == null || days <= toDays);
        }
    }

    /** A setting as it is in force: {@code placeholder} when no value is approved (no version). */
    record InForce(String key, String label, String value, LocalDate effectiveFrom, UUID versionId, boolean placeholder) {
    }

    /** The rules in force on a date, and where each comes from. */
    record Rules(DueRule dueRule, List<BucketDef> buckets, boolean includeObligations, List<InForce> settings) {
    }

    private static final Pattern CODE = Pattern.compile("[A-Z0-9_]{1,30}");

    private final ConfigLookup config;
    private final ObjectMapper json;

    CashRequirementSettings(ConfigLookup config, ObjectMapper json) {
        this.config = config;
        this.json = json;
    }

    Rules on(LocalDate date) {
        var rule = value(DUE_RULE_KEY, date);
        var buckets = value(BUCKETS_KEY, date);
        var obligations = value(OBLIGATIONS_KEY, date);
        var dueRule = parseDueRule(rule.value(), json);
        var defs = parseBuckets(buckets.value(), json);
        var include = parseBoolean(obligations.value());
        var settings = List.of(
                inForce(rule, "Due-date rule", dueRule.describe()),
                inForce(buckets, "Due buckets", String.join("; ", defs.stream().map(BucketDef::label).toList())),
                inForce(obligations, "Approved obligations not yet vouchered",
                        include ? "Counted (approved purchase orders not yet vouchered)" : "Not counted (approved vouchers only)"));
        return new Rules(dueRule, defs, include, settings);
    }

    private ConfigLookup.Value value(String key, LocalDate date) {
        return config.effective(key, date).orElseThrow(() -> new IllegalStateException("No value or placeholder for " + key));
    }

    private static InForce inForce(ConfigLookup.Value v, String label, String readable) {
        return new InForce(v.key(), label, readable, v.versionId() == null ? null : v.effectiveFrom(), v.versionId(), v.versionId() == null);
    }

    // --- parsing (also the validator's checks) ---

    static DueRule parseDueRule(String value, ObjectMapper json) {
        JsonNode n;
        try {
            n = json.readTree(value);
        } catch (Exception e) {
            throw new IllegalArgumentException("Give JSON, e.g. {\"basis\": \"BILLING_RECEIVED_PLUS_TERMS\", \"defaultTermsDays\": 0}");
        }
        if (n == null || !n.isObject() || !n.hasNonNull("basis")) {
            throw new IllegalArgumentException("Give the basis of the due date");
        }
        Basis basis;
        try {
            basis = Basis.valueOf(n.get("basis").asText().trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("The basis is one of BILLING_RECEIVED_PLUS_TERMS, INVOICE_DATE_PLUS_TERMS, VOUCHER_DATE_PLUS_TERMS, "
                    + "VOUCHER_DATE_PLUS_FIXED_DAYS");
        }
        var fixed = days(n, "fixedDays");
        var dflt = days(n, "defaultTermsDays");
        if (basis == Basis.VOUCHER_DATE_PLUS_FIXED_DAYS && fixed == null) {
            throw new IllegalArgumentException("Give the fixed number of days (0 to 365)");
        }
        if (basis != Basis.VOUCHER_DATE_PLUS_FIXED_DAYS && fixed != null) {
            throw new IllegalArgumentException("A fixed number of days goes only with VOUCHER_DATE_PLUS_FIXED_DAYS");
        }
        return new DueRule(basis, fixed, dflt == null ? 0 : dflt);
    }

    private static Integer days(JsonNode n, String field) {
        if (!n.hasNonNull(field)) {
            return null;
        }
        var v = n.get(field);
        if (!v.canConvertToInt() || !v.isIntegralNumber() || v.asInt() < 0 || v.asInt() > 365) {
            throw new IllegalArgumentException(field + " is a whole number of days from 0 to 365");
        }
        return v.asInt();
    }

    /**
     * Parses and checks the buckets: 1 to 12, codes unique, a label each, the first open below and the last open above,
     * every other closed, each starting the day after the one before ends.
     */
    static List<BucketDef> parseBuckets(String value, ObjectMapper json) {
        JsonNode n;
        try {
            n = json.readTree(value);
        } catch (Exception e) {
            throw new IllegalArgumentException("Give a JSON list of buckets, e.g. [{\"code\": \"OVERDUE\", \"label\": \"Overdue\", \"to\": -1}, ...]");
        }
        if (n == null || !n.isArray() || n.isEmpty() || n.size() > 12) {
            throw new IllegalArgumentException("List 1 to 12 buckets");
        }
        var out = new ArrayList<BucketDef>();
        var codes = new HashSet<String>();
        for (int i = 0; i < n.size(); i++) {
            var b = n.get(i);
            var at = "Bucket " + (i + 1) + ": ";
            if (!b.isObject()) {
                throw new IllegalArgumentException(at + "give code, label, from and to");
            }
            var code = b.hasNonNull("code") ? b.get("code").asText().trim().toUpperCase(Locale.ROOT) : "";
            if (!CODE.matcher(code).matches()) {
                throw new IllegalArgumentException(at + "the code is 1 to 30 letters, digits or _");
            }
            if (!codes.add(code)) {
                throw new IllegalArgumentException(at + "code " + code + " is used twice");
            }
            var label = b.hasNonNull("label") ? b.get("label").asText().trim() : "";
            if (label.isEmpty() || label.length() > 80) {
                throw new IllegalArgumentException(at + "give a label of at most 80 characters");
            }
            var from = bound(b, "from", at);
            var to = bound(b, "to", at);
            boolean first = i == 0;
            boolean last = i == n.size() - 1;
            if (first != (from == null)) {
                throw new IllegalArgumentException(at + (first ? "the first bucket has no from (it takes everything before its to)" : "give from"));
            }
            if (last != (to == null)) {
                throw new IllegalArgumentException(at + (last ? "the last bucket has no to (it takes everything after its from)" : "give to"));
            }
            if (from != null && to != null && from > to) {
                throw new IllegalArgumentException(at + "from is after to");
            }
            if (!first) {
                var prev = out.getLast();
                if (from.longValue() != prev.toDays().longValue() + 1) {
                    throw new IllegalArgumentException(at + "starts at " + from + " days; it must start the day after bucket " + i + " ends ("
                            + (prev.toDays() + 1) + "), so buckets neither overlap nor leave a gap");
                }
            }
            out.add(new BucketDef(code, label, from, to));
        }
        if (out.size() == 1 && (out.getFirst().fromDays() != null || out.getFirst().toDays() != null)) {
            throw new IllegalArgumentException("A single bucket takes every day: give neither from nor to");
        }
        return List.copyOf(out);
    }

    private static Integer bound(JsonNode b, String field, String at) {
        if (!b.hasNonNull(field)) {
            return null;
        }
        var v = b.get(field);
        if (!v.isIntegralNumber() || v.asLong() < -3650 || v.asLong() > 3650) {
            throw new IllegalArgumentException(at + field + " is a whole number of days from -3650 to 3650 (negative: overdue)");
        }
        return v.asInt();
    }

    static boolean parseBoolean(String value) {
        var v = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        return switch (v) {
            case "true" -> true;
            case "false" -> false;
            default -> throw new IllegalArgumentException("Give true or false");
        };
    }

    /** The bucket of a document falling due {@code days} from today (negative: overdue). */
    static String bucket(long days, List<BucketDef> buckets) {
        return find(days, buckets).map(BucketDef::code).orElseThrow(() -> new IllegalStateException("no bucket for " + days));
    }

    private static Optional<BucketDef> find(long days, List<BucketDef> buckets) {
        return buckets.stream().filter(b -> b.holds(days)).findFirst();
    }
}
