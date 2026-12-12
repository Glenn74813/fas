package ph.gov.pcso.fas.revenueallocation.internal;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Revenue allocation ratios (TOR 19.2, 19.7, 19.9) from the approved {@code rev.allocation-rules} setting. Pure. Every
 * ratio, the rounding and who bears the agents' deductions come from the setting; none is assumed here.
 *
 * <p>Entry: {@code {"game":"LOTTO_642","rounding":"HALF_UP","deductionsBorneBy":"PRO_RATA",
 * "shares":[{"fund":"PRIZE","category":"PRIZE","rate":0.55}, ...]}}. A fund may be split into several categories
 * (e.g. a printing-cost share of the Operating Fund). Rates add up to exactly 1. The game {@value #ANY_GAME} is the entry
 * for every game that has none of its own. {@code deductionsBorneBy} is
 * {@code PRO_RATA} (each share bears its part of the agent's deductions) or one share as {@code FUND/CATEGORY}.
 */
final class AllocationRules {

    record ShareRule(String fund, String category, BigDecimal rate) {
        String key() {
            return fund + "/" + category;
        }
    }

    /** {@code basis}: the legal or board authority for the game's ratios (optional, shown with them). */
    record Rule(String game, String rounding, String deductionsBorneBy, List<ShareRule> shares, String basis) {
    }

    /** One fund/category's part of a sales line; {@code net = gross - deduction}. */
    record Share(String fund, String category, BigDecimal rate, BigDecimal gross, BigDecimal deduction, BigDecimal net) {
    }

    static final String PRO_RATA = "PRO_RATA";
    /** The entry for every game without one of its own (TOR 19.4, 19.8). */
    static final String ANY_GAME = "*";
    private static final Set<String> ROUNDINGS = Set.of("HALF_UP", "HALF_EVEN");

    private AllocationRules() {
    }

    /** Parses the setting; returns the problems instead of throwing so the config validator can list them all. */
    static List<Rule> parse(String json, ObjectMapper mapper, List<String> problems) {
        List<Rule> rules;
        try {
            rules = mapper.readValue(json, new TypeReference<List<Rule>>() {
            });
        } catch (Exception e) {
            problems.add("rev.allocation-rules must be a JSON list of {game, rounding, deductionsBorneBy, shares[{fund, category, rate}]}");
            return List.of();
        }
        var games = new HashSet<String>();
        for (var r : rules) {
            var g = r.game() == null ? "" : r.game().trim();
            if (g.isEmpty()) {
                problems.add("Every entry needs a game code");
                continue;
            }
            if (!games.add(g.toUpperCase(Locale.ROOT))) {
                problems.add(g + ": the game appears more than once");
            }
            if (r.rounding() == null || !ROUNDINGS.contains(r.rounding())) {
                problems.add(g + ": rounding must be HALF_UP or HALF_EVEN");
            }
            if (r.shares() == null || r.shares().isEmpty()) {
                problems.add(g + ": at least one share is required");
                continue;
            }
            var keys = new HashSet<String>();
            var total = BigDecimal.ZERO;
            for (var s : r.shares()) {
                if (s.fund() == null || s.fund().isBlank() || s.category() == null || s.category().isBlank()) {
                    problems.add(g + ": every share needs a fund and a category");
                    continue;
                }
                if (s.rate() == null || s.rate().signum() <= 0) {
                    problems.add(g + " " + s.key() + ": the rate must be positive");
                    continue;
                }
                if (!keys.add(s.key())) {
                    problems.add(g + " " + s.key() + ": the share appears more than once");
                }
                total = total.add(s.rate());
            }
            if (total.compareTo(BigDecimal.ONE) != 0) {
                problems.add(g + ": the rates add up to " + total.toPlainString() + ", not 1");
            }
            var borne = r.deductionsBorneBy();
            if (borne == null || !(PRO_RATA.equals(borne) || keys.contains(borne))) {
                problems.add(g + ": deductionsBorneBy must be PRO_RATA or one of the shares (FUND/CATEGORY)");
            }
        }
        return rules;
    }

    /**
     * Splits one sales line. Each share is the gross times its rate, rounded to centavos; the rounding difference goes
     * to the largest share so the shares always add up to the gross exactly (TOR 19.7; MP-8.1-09).
     */
    static List<Share> split(Rule rule, BigDecimal gross, BigDecimal deductions) {
        var mode = RoundingMode.valueOf(rule.rounding());
        var grossShares = distribute(gross, rule.shares(), mode);
        var deductionShares = new ArrayList<BigDecimal>();
        if (PRO_RATA.equals(rule.deductionsBorneBy())) {
            deductionShares.addAll(distribute(deductions, rule.shares(), mode));
        } else {
            for (var s : rule.shares()) {
                deductionShares.add(s.key().equals(rule.deductionsBorneBy()) ? deductions : BigDecimal.ZERO);
            }
        }
        var out = new ArrayList<Share>();
        for (int i = 0; i < rule.shares().size(); i++) {
            var s = rule.shares().get(i);
            var g = grossShares.get(i);
            var d = deductionShares.get(i);
            if (d.compareTo(g) > 0) {
                throw new IllegalArgumentException("The deductions (" + deductions.toPlainString() + ") exceed the " + s.key()
                        + " share (" + g.toPlainString() + ") that bears them");
            }
            out.add(new Share(s.fund(), s.category(), s.rate(), g, d, g.subtract(d)));
        }
        return out;
    }

    private static List<BigDecimal> distribute(BigDecimal amount, List<ShareRule> shares, RoundingMode mode) {
        var parts = new ArrayList<BigDecimal>();
        var sum = BigDecimal.ZERO;
        int largest = 0;
        for (int i = 0; i < shares.size(); i++) {
            var p = amount.multiply(shares.get(i).rate()).setScale(2, mode);
            parts.add(p);
            sum = sum.add(p);
            if (shares.get(i).rate().compareTo(shares.get(largest).rate()) > 0) {
                largest = i;
            }
        }
        parts.set(largest, parts.get(largest).add(amount.setScale(2, mode).subtract(sum)));
        return parts;
    }
}
