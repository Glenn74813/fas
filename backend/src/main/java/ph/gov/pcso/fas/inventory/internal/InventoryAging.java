package ph.gov.pcso.fas.inventory.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.organization.ReportingDimensions;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Inventory aging (MP-11.2-11): the stock on hand at a date, split by how long it has been in its warehouse, with the
 * items that have not been issued for a number of days (non-moving). The quantity on hand is taken to be the most
 * recent arrivals (first in, first out), whatever the item's costing method; its value is shared out by quantity at
 * the item's balance cost. An arrival is any movement into the warehouse (receipt, transfer in, return, count gain),
 * so stock transferred in is aged from its transfer. Buckets and the non-moving limit are chosen by the user.
 */
@Service
class InventoryAging {

    static final List<Integer> DEFAULT_BUCKETS = List.of(30, 90, 180, 365);
    static final int DEFAULT_NON_MOVING = 180;

    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final BusinessClock clock;
    private final ReportingDimensions dimensions;

    InventoryAging(JdbcClient jdbc, AccessGuard access, BusinessClock clock, ReportingDimensions dimensions) {
        this.dimensions = dimensions;
        this.jdbc = jdbc;
        this.access = access;
        this.clock = clock;
    }

    record Arrival(LocalDate date, BigDecimal quantity) {
    }

    /** A part of the quantity on hand that arrived on {@code date} (null: before any recorded arrival). */
    record Portion(LocalDate date, BigDecimal quantity) {
    }

    record Row(String itemCode, String itemName, String categoryCode, String unit, String warehouseCode, String fundCode, BigDecimal quantity,
            BigDecimal value, List<BigDecimal> bucketQuantity, List<BigDecimal> bucketValue, LocalDate oldestArrival, Long oldestDays,
            LocalDate lastIssue, Long daysSinceIssue, boolean nonMoving) {
    }

    record Report(LocalDate asOf, List<String> buckets, int nonMovingDays, List<Row> rows, List<BigDecimal> bucketTotals, BigDecimal total,
            int nonMovingCount, BigDecimal nonMovingValue, String coverage) {
    }

    /** Assigns {@code onHand} to the newest arrivals first; what they do not cover is older than every recorded arrival. */
    static List<Portion> portions(BigDecimal onHand, List<Arrival> newestFirst) {
        var out = new ArrayList<Portion>();
        var left = onHand;
        for (var a : newestFirst) {
            if (left.signum() <= 0) {
                break;
            }
            var take = a.quantity().min(left);
            out.add(new Portion(a.date(), take));
            left = left.subtract(take);
        }
        if (left.signum() > 0) {
            out.add(new Portion(null, left));
        }
        return out;
    }

    /** The bucket of an age in days: 0 for up to the first limit, ..., limits.size() for over the last; unknown ages are oldest. */
    static int bucket(Long days, List<Integer> limits) {
        if (days == null) {
            return limits.size();
        }
        for (int i = 0; i < limits.size(); i++) {
            if (days <= limits.get(i)) {
                return i;
            }
        }
        return limits.size();
    }

    static List<String> labels(List<Integer> limits) {
        var out = new ArrayList<String>();
        int lower = 0;
        for (var l : limits) {
            out.add(lower + "–" + l + " days");
            lower = l + 1;
        }
        out.add("Over " + limits.get(limits.size() - 1) + " days");
        return out;
    }

    static List<Integer> limits(List<Integer> requested) {
        if (requested == null || requested.isEmpty()) {
            return DEFAULT_BUCKETS;
        }
        var sorted = requested.stream().distinct().sorted().toList();
        if (sorted.size() > 8 || sorted.get(0) < 1 || sorted.get(sorted.size() - 1) > 3650) {
            throw new Errors.RuleViolation("INVALID_BUCKETS", "Give up to 8 age limits between 1 and 3,650 days");
        }
        return sorted;
    }

    @Transactional(readOnly = true)
    public Report aging(LocalDate asOf, String fundCode, String categoryCode, List<Integer> bucketDays, Integer nonMovingDays) {
        return aging(asOf, fundCode, categoryCode, bucketDays, nonMovingDays, ReportingDimensions.By.ALL);
    }

    /** As above for the warehouses of the offices under a unit of a reporting dimension (TOR 1.2). */
    @Transactional(readOnly = true)
    public Report aging(LocalDate asOf, String fundCode, String categoryCode, List<Integer> bucketDays, Integer nonMovingDays, ReportingDimensions.By dimension) {
        // the stock of the user's warehouses and funds (Inc 166)
        var sc = ph.gov.pcso.fas.shared.security.OfficeFilter.of(access.requireAny(MasterDataService.READ), "w.org_unit_id", "m.fund_code", "sc");
        var date = asOf == null ? clock.today() : asOf;
        var by = dimensions.filter(dimension, date);
        var limits = limits(bucketDays);
        var idle = nonMovingDays == null ? DEFAULT_NON_MOVING : nonMovingDays;
        if (idle < 1 || idle > 3650) {
            throw new Errors.RuleViolation("INVALID_NON_MOVING", "Non-moving means no issue for 1 to 3,650 days");
        }
        var fund = fundCode == null || fundCode.isBlank() ? null : fundCode.trim().toUpperCase(java.util.Locale.ROOT);
        var category = categoryCode == null || categoryCode.isBlank() ? null : categoryCode.trim();

        record Card(long item, long warehouse, String fund, String itemCode, String itemName, String category, String unit, String warehouseCode,
                BigDecimal qty, BigDecimal cost) {
        }
        var cards = jdbc.sql("""
                SELECT m.item_id, m.warehouse_id, m.fund_code, i.item_code, i.name, c.code, i.unit, w.code, m.balance_qty, m.balance_cost
                FROM inv.stock_movement m
                JOIN (SELECT item_id, warehouse_id, fund_code, MAX(id) AS last_id FROM inv.stock_movement WHERE movement_date <= :d
                      GROUP BY item_id, warehouse_id, fund_code) last ON last.last_id = m.id
                JOIN inv.item i ON i.id = m.item_id JOIN inv.item_category c ON c.id = i.category_id JOIN inv.warehouse w ON w.id = m.warehouse_id
                WHERE m.balance_qty > 0 AND (:fund IS NULL OR m.fund_code = :fund) AND (:cat IS NULL OR c.code = :cat)
                  AND (:allUnits = 1 OR w.org_unit_id IN (:units)) AND\s""" + sc.sql()
                + " ORDER BY c.code, i.item_code, w.code, m.fund_code").param("d", date).param("fund", fund).param("cat", category)
                .param("allUnits", by.sqlAll()).param("units", by.sqlUnits()).params(sc.params())
                .query((rs, n) -> new Card(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6),
                        rs.getString(7), rs.getString(8), rs.getBigDecimal(9), rs.getBigDecimal(10))).list();

        record Key(long item, long warehouse, String fund) {
        }
        var arrivals = new HashMap<Key, List<Arrival>>();
        var lastIssue = new HashMap<Key, LocalDate>();
        jdbc.sql("""
                SELECT m.item_id, m.warehouse_id, m.fund_code, m.movement_date, m.quantity, m.movement_type
                FROM inv.stock_movement m JOIN inv.item i ON i.id = m.item_id JOIN inv.item_category c ON c.id = i.category_id
                WHERE m.movement_date <= :d AND (:fund IS NULL OR m.fund_code = :fund) AND (:cat IS NULL OR c.code = :cat)
                ORDER BY m.movement_date DESC, m.id DESC""").param("d", date).param("fund", fund).param("cat", category).query(rs -> {
                    var k = new Key(rs.getLong(1), rs.getLong(2), rs.getString(3));
                    var day = rs.getObject(4, LocalDate.class);
                    var q = rs.getBigDecimal(5);
                    if (q.signum() > 0) {
                        arrivals.computeIfAbsent(k, x -> new ArrayList<>()).add(new Arrival(day, q));
                    } else if ("ISSUE".equals(rs.getString(6))) {
                        lastIssue.putIfAbsent(k, day);
                    }
                });

        var n = limits.size() + 1;
        var totals = new BigDecimal[n];
        java.util.Arrays.fill(totals, BigDecimal.ZERO.setScale(2));
        var rows = new ArrayList<Row>();
        int idleCount = 0;
        var idleValue = BigDecimal.ZERO.setScale(2);
        for (var c : cards) {
            var k = new Key(c.item(), c.warehouse(), c.fund());
            var value = c.cost().setScale(2, RoundingMode.HALF_UP);
            var qty = new BigDecimal[n];
            var val = new BigDecimal[n];
            java.util.Arrays.fill(qty, BigDecimal.ZERO);
            java.util.Arrays.fill(val, BigDecimal.ZERO.setScale(2));
            var parts = portions(c.qty(), arrivals.getOrDefault(k, List.of()));
            var assigned = BigDecimal.ZERO.setScale(2);
            LocalDate oldest = null;
            boolean unknown = false;
            for (int p = 0; p < parts.size(); p++) {
                var part = parts.get(p);
                Long days = part.date() == null ? null : ChronoUnit.DAYS.between(part.date(), date);
                var b = bucket(days, limits);
                var share = p == parts.size() - 1 ? value.subtract(assigned)
                        : c.cost().multiply(part.quantity()).divide(c.qty(), 2, RoundingMode.HALF_UP);
                assigned = assigned.add(share);
                qty[b] = qty[b].add(part.quantity());
                val[b] = val[b].add(share);
                if (part.date() == null) {
                    unknown = true;
                } else {
                    oldest = part.date();
                }
            }
            for (int b = 0; b < n; b++) {
                totals[b] = totals[b].add(val[b]);
            }
            var issued = lastIssue.get(k);
            Long sinceIssue = issued == null ? null : ChronoUnit.DAYS.between(issued, date);
            var lastArrival = parts.isEmpty() || parts.get(0).date() == null ? null : parts.get(0).date();
            // non-moving: nothing issued within the limit, counting from the last issue, or from the newest arrival if never issued
            Long quiet = sinceIssue != null ? sinceIssue : lastArrival == null ? null : ChronoUnit.DAYS.between(lastArrival, date);
            var nonMoving = quiet == null || quiet > idle;
            if (nonMoving) {
                idleCount++;
                idleValue = idleValue.add(value);
            }
            rows.add(new Row(c.itemCode(), c.itemName(), c.category(), c.unit(), c.warehouseCode(), c.fund(), c.qty().stripTrailingZeros(), value,
                    java.util.Arrays.stream(qty).map(BigDecimal::stripTrailingZeros).toList(), List.of(val), unknown ? null : oldest,
                    unknown || oldest == null ? null : ChronoUnit.DAYS.between(oldest, date), issued, sinceIssue, nonMoving));
        }
        var total = rows.stream().map(Row::value).reduce(BigDecimal.ZERO.setScale(2), BigDecimal::add);
        return new Report(date, labels(limits), idle, rows, List.of(totals), total, idleCount, idleValue, by.label());
    }
}
