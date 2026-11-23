package ph.gov.pcso.fas.accountsreceivable.internal;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Penalties and fees from the approved {@code ar.penalty-rules} setting (TOR 25.1.11). Pure. Every amount, rate,
 * grace period and account destination comes from the setting; none is assumed here.
 *
 * <p>Rule: {@code {"code":"LATE","name":"Late remittance","kind":"OVERDUE","graceDays":7,"method":"PERCENT_OF_OPEN",
 * "rate":0.02,"rounding":"HALF_UP","fund":"OPERATING","category":"PENALTY"}}. An OVERDUE rule is assessed once on each
 * sales receivable still open after its grace days; a MANUAL rule is a fee charged by request, with a FIXED amount or an
 * amount entered on the request when the rule has none.
 */
final class PenaltyRules {

    record Rule(String code, String name, String kind, Integer graceDays, String method, BigDecimal amount, BigDecimal rate,
            String rounding, String fund, String category) {
    }

    private static final Set<String> KINDS = Set.of("OVERDUE", "MANUAL");
    private static final Set<String> METHODS = Set.of("FIXED", "PERCENT_OF_OPEN");
    private static final Set<String> ROUNDINGS = Set.of("HALF_UP", "HALF_EVEN");

    private PenaltyRules() {
    }

    static List<Rule> parse(String json, ObjectMapper mapper, List<String> problems) {
        List<Rule> rules;
        try {
            rules = mapper.readValue(json, new TypeReference<List<Rule>>() {
            });
        } catch (Exception e) {
            problems.add("ar.penalty-rules must be a JSON list of {code, name, kind, graceDays, method, amount, rate, rounding, fund, category}");
            return List.of();
        }
        var codes = new HashSet<String>();
        for (var r : rules) {
            var c = r.code() == null ? "" : r.code();
            if (c.isBlank() || !codes.add(c)) {
                problems.add("Every rule needs a unique code (" + c + ")");
            }
            if (r.kind() == null || !KINDS.contains(r.kind())) {
                problems.add(c + ": kind must be OVERDUE or MANUAL");
            }
            if (r.method() != null && !METHODS.contains(r.method())) {
                problems.add(c + ": method must be FIXED or PERCENT_OF_OPEN");
            }
            if ("OVERDUE".equals(r.kind())) {
                if (r.graceDays() == null || r.graceDays() < 0) {
                    problems.add(c + ": an OVERDUE rule needs graceDays (0 or more)");
                }
                if (r.method() == null) {
                    problems.add(c + ": an OVERDUE rule needs a method");
                }
            }
            if ("FIXED".equals(r.method()) && (r.amount() == null || r.amount().signum() <= 0)) {
                problems.add(c + ": a FIXED rule needs a positive amount");
            }
            if ("PERCENT_OF_OPEN".equals(r.method())) {
                if (r.rate() == null || r.rate().signum() <= 0 || r.rate().compareTo(BigDecimal.ONE) > 0) {
                    problems.add(c + ": PERCENT_OF_OPEN needs a rate above 0 and at most 1");
                }
                if (r.rounding() == null || !ROUNDINGS.contains(r.rounding())) {
                    problems.add(c + ": PERCENT_OF_OPEN needs rounding HALF_UP or HALF_EVEN");
                }
            }
            if (r.fund() == null || r.fund().isBlank() || r.category() == null || r.category().isBlank()) {
                problems.add(c + ": fund and category (where the charge is owed) are required");
            }
        }
        return rules;
    }

    /** True once the item has been open longer than the rule's grace days on {@code asOf}. */
    static boolean overdue(Rule r, LocalDate businessDate, LocalDate asOf) {
        return "OVERDUE".equals(r.kind()) && businessDate.plusDays(r.graceDays()).isBefore(asOf);
    }

    /** The charge for an open amount; zero if the rate rounds it away. */
    static BigDecimal charge(Rule r, BigDecimal open) {
        if ("FIXED".equals(r.method())) {
            return r.amount().setScale(2, RoundingMode.HALF_UP);
        }
        return open.multiply(r.rate()).setScale(2, RoundingMode.valueOf(r.rounding()));
    }
}
