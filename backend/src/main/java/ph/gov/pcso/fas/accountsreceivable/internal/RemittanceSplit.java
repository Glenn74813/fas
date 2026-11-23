package ph.gov.pcso.fas.accountsreceivable.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Distribution of a remittance over the agent's open receivables, hence over the funds (TOR 25.1.5). Pure. A
 * remittance equal to the amount due clears every item. A short or excess one is distributed only by PCSO's approved
 * {@code ar.remittance-allocation} rule (TOR 25.1.6); without it the caller holds the remittance.
 *
 * <p>Rule: {@code {"short":"PRO_RATA"|"OLDEST_FIRST"|"FUND_PRIORITY","fundPriority":["PRIZE",...],
 * "excess":"AGENT_CREDIT","excessFund":"OPERATING"}}.
 */
final class RemittanceSplit {

    record OpenItem(long id, LocalDate businessDate, String fundCode, BigDecimal open) {
    }

    record Rule(String shortMethod, List<String> fundPriority, String excess, String excessFund) {
    }

    /** {@code applied} maps item ID to the amount applied, in the order applied. */
    record Result(String outcome, BigDecimal due, Map<Long, BigDecimal> applied, BigDecimal excess) {
    }

    static final class NeedsRule extends RuntimeException {
        NeedsRule(String message) {
            super(message);
        }
    }

    private static final Set<String> SHORT_METHODS = Set.of("PRO_RATA", "OLDEST_FIRST", "FUND_PRIORITY");

    private RemittanceSplit() {
    }

    static Rule parse(String json, ObjectMapper mapper, List<String> problems) {
        Map<?, ?> m;
        try {
            m = mapper.readValue(json, Map.class);
        } catch (Exception e) {
            problems.add("ar.remittance-allocation must be a JSON object {short, fundPriority, excess, excessFund}");
            return null;
        }
        var shortMethod = m.get("short") instanceof String s ? s : null;
        var excess = m.get("excess") instanceof String s ? s : null;
        var excessFund = m.get("excessFund") instanceof String s ? s : null;
        var priority = new ArrayList<String>();
        if (m.get("fundPriority") instanceof List<?> l) {
            l.forEach(x -> priority.add(String.valueOf(x)));
        }
        if (shortMethod == null || !SHORT_METHODS.contains(shortMethod)) {
            problems.add("short must be PRO_RATA, OLDEST_FIRST or FUND_PRIORITY");
        }
        if ("FUND_PRIORITY".equals(shortMethod) && priority.isEmpty()) {
            problems.add("FUND_PRIORITY needs fundPriority, the funds in the order they are paid");
        }
        if (!"AGENT_CREDIT".equals(excess)) {
            problems.add("excess must be AGENT_CREDIT");
        }
        if (excessFund == null || excessFund.isBlank()) {
            problems.add("excessFund (the fund that holds an agent's excess remittance) is required");
        }
        return new Rule(shortMethod, List.copyOf(priority), excess, excessFund);
    }

    static Result split(List<OpenItem> items, BigDecimal amount, Rule rule) {
        var due = items.stream().map(OpenItem::open).reduce(BigDecimal.ZERO, BigDecimal::add);
        var applied = new LinkedHashMap<Long, BigDecimal>();
        int cmp = amount.compareTo(due);
        if (cmp == 0) {
            items.forEach(i -> applied.put(i.id(), i.open()));
            return new Result("EXACT", due, applied, BigDecimal.ZERO);
        }
        if (rule == null) {
            throw new NeedsRule(cmp < 0 ? "The remittance is short of the amount due" : "The remittance exceeds the amount due");
        }
        if (cmp > 0) {
            items.forEach(i -> applied.put(i.id(), i.open()));
            return new Result("EXCESS", due, applied, amount.subtract(due));
        }
        switch (rule.shortMethod()) {
            case "PRO_RATA" -> proRata(items, amount, due, applied);
            case "OLDEST_FIRST" -> fill(items.stream().sorted(Comparator.comparing(OpenItem::businessDate)
                    .thenComparingLong(OpenItem::id)).toList(), amount, applied);
            case "FUND_PRIORITY" -> fill(items.stream().sorted(Comparator.comparingInt((OpenItem i) -> rank(rule.fundPriority(), i.fundCode()))
                    .thenComparing(OpenItem::businessDate).thenComparingLong(OpenItem::id)).toList(), amount, applied);
            default -> throw new NeedsRule("Unknown method for short remittances: " + rule.shortMethod());
        }
        return new Result("SHORT", due, applied, BigDecimal.ZERO);
    }

    private static int rank(List<String> priority, String fund) {
        var i = priority.indexOf(fund);
        return i < 0 ? priority.size() : i;
    }

    private static void fill(List<OpenItem> ordered, BigDecimal amount, Map<Long, BigDecimal> applied) {
        var left = amount;
        for (var i : ordered) {
            if (left.signum() <= 0) {
                break;
            }
            var a = left.min(i.open());
            applied.put(i.id(), a);
            left = left.subtract(a);
        }
    }

    /** Largest-remainder method: each item gets its share rounded down to centavos, then leftover centavos go to the largest remainders. */
    private static void proRata(List<OpenItem> items, BigDecimal amount, BigDecimal due, Map<Long, BigDecimal> applied) {
        var exact = new ArrayList<BigDecimal>();
        var floor = new ArrayList<BigDecimal>();
        var sum = BigDecimal.ZERO;
        for (var i : items) {
            var e = amount.multiply(i.open()).divide(due, 10, RoundingMode.DOWN);
            var f = e.setScale(2, RoundingMode.DOWN);
            exact.add(e);
            floor.add(f);
            sum = sum.add(f);
        }
        var cents = amount.subtract(sum).movePointRight(2).intValueExact();
        var order = new ArrayList<Integer>();
        for (int k = 0; k < items.size(); k++) {
            order.add(k);
        }
        order.sort(Comparator.comparing((Integer k) -> exact.get(k).subtract(floor.get(k))).reversed().thenComparing(k -> k));
        for (int c = 0; c < cents; c++) {
            var k = order.get(c);
            floor.set(k, floor.get(k).add(new BigDecimal("0.01")));
        }
        for (int k = 0; k < items.size(); k++) {
            if (floor.get(k).signum() > 0) {
                applied.put(items.get(k).id(), floor.get(k));
            }
        }
    }
}
