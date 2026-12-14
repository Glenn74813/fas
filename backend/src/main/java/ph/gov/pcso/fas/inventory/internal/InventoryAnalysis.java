package ph.gov.pcso.fas.inventory.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.LedgerApi;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.organization.ReportingDimensions;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.OfficeFilter;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.suppliers.SupplierDirectory;

/**
 * Inventory valuation, reconciliation across warehouses and ad hoc movement reports (TOR 23.18, 23.22(5), 23.25):
 * <ul>
 * <li><b>Valuation</b> as of a date: quantity and value per item, warehouse and fund from the stock ledger, with
 * subtotals per category and costing method; today, also the cost layers still on hand (FIFO lots and the receipts
 * behind weighted-average stock) with supplier, sales invoice, delivery receipt and expiry.</li>
 * <li><b>Reconciliation</b>: the running balances against the stock records and the sum of movements, per item;
 * the stock value per fund and inventory account against the general ledger; totals per warehouse rolled up its
 * hierarchy; and stock documents still awaiting approval, which have moved nothing yet.</li>
 * <li><b>Ad hoc</b>: movements of any date range, grouped by item, category, warehouse, office, type, fund or month.</li>
 * </ul>
 */
@Service
class InventoryAnalysis {

    enum Group { ITEM, CATEGORY, WAREHOUSE, OFFICE, TYPE, FUND, MONTH }

    private final JdbcClient jdbc;
    private final AccountDetermination rules;
    private final LedgerApi ledger;
    private final SupplierDirectory suppliers;
    private final OrgDirectory org;
    private final AccessGuard access;
    private final BusinessClock clock;
    private final ReportingDimensions dimensions;

    InventoryAnalysis(JdbcClient jdbc, AccountDetermination rules, LedgerApi ledger, SupplierDirectory suppliers, OrgDirectory org, AccessGuard access,
            BusinessClock clock, ReportingDimensions dimensions) {
        this.dimensions = dimensions;
        this.jdbc = jdbc;
        this.rules = rules;
        this.ledger = ledger;
        this.suppliers = suppliers;
        this.org = org;
        this.access = access;
        this.clock = clock;
    }

    record ValuationRow(String itemCode, String itemName, String categoryCode, String costingMethod, String unit, String warehouseCode, String fundCode,
            BigDecimal quantity, BigDecimal unitCost, BigDecimal value) {
    }

    record CategoryTotal(String categoryCode, String categoryName, String costingMethod, BigDecimal value) {
    }

    record Layer(String itemCode, String warehouseCode, String fundCode, LocalDate received, String reference, BigDecimal quantity, BigDecimal unitCost,
            BigDecimal value, String supplier, String siNo, String drNo, String batchNo, LocalDate expiry, boolean expiringSoon) {
    }

    record Valuation(LocalDate asOf, List<ValuationRow> rows, List<CategoryTotal> categories, BigDecimal total, List<Layer> layers, boolean layersShown,
            String coverage) {
    }

    record IntegrityRow(String itemCode, String warehouseCode, String fundCode, BigDecimal recordQty, BigDecimal recordValue, BigDecimal ledgerQty,
            BigDecimal ledgerValue, BigDecimal movementsQty, BigDecimal movementsValue, boolean agrees) {
    }

    record GlRow(String fundCode, String account, List<String> categories, BigDecimal stockValue, BigDecimal glBalance, BigDecimal difference) {
    }

    record WarehouseRow(String warehouseCode, String warehouseName, String parentCode, int level, BigDecimal ownValue, BigDecimal totalValue) {
    }

    record PendingDocument(String docType, String docNo, String status, String fromWarehouse, String toWarehouse, String fundCode, LocalDate date) {
    }

    record Reconciliation(LocalDate asOf, List<IntegrityRow> differences, int itemsChecked, List<GlRow> ledger, List<WarehouseRow> warehouses,
            List<PendingDocument> pending, List<String> notes) {
    }

    record AdhocRow(Map<String, String> group, BigDecimal quantityIn, BigDecimal quantityOut, BigDecimal valueIn, BigDecimal valueOut, int movements) {
    }

    record Adhoc(LocalDate from, LocalDate to, List<String> groupBy, List<AdhocRow> rows, BigDecimal valueIn, BigDecimal valueOut) {
    }

    // --- valuation ---

    @Transactional(readOnly = true)
    public Valuation valuation(LocalDate asOf, String fundCode, String categoryCode) {
        return valuation(asOf, fundCode, categoryCode, ReportingDimensions.By.ALL);
    }

    /** As above for the warehouses of the offices under a unit of a reporting dimension (TOR 1.2). */
    @Transactional(readOnly = true)
    public Valuation valuation(LocalDate asOf, String fundCode, String categoryCode, ReportingDimensions.By dimension) {
        // the stock of the user's warehouses and funds (Inc 166)
        var visible = access.requireAny(MasterDataService.READ);
        var sc = OfficeFilter.of(visible, "w.org_unit_id", "m.fund_code", "sc");
        var date = asOf == null ? clock.today() : asOf;
        var by = dimensions.filter(dimension, date);
        var fund = upper(fundCode);
        var category = categoryCode == null || categoryCode.isBlank() ? null : categoryCode.trim();
        var rows = jdbc.sql("""
                SELECT i.item_code, i.name, c.code, c.costing_method, i.unit, w.code, m.fund_code, m.balance_qty, m.balance_cost, c.name
                FROM inv.stock_movement m
                JOIN (SELECT item_id, warehouse_id, fund_code, MAX(id) AS last_id FROM inv.stock_movement WHERE movement_date <= :d
                      GROUP BY item_id, warehouse_id, fund_code) last ON last.last_id = m.id
                JOIN inv.item i ON i.id = m.item_id JOIN inv.item_category c ON c.id = i.category_id JOIN inv.warehouse w ON w.id = m.warehouse_id
                WHERE m.balance_qty > 0 AND (:fund IS NULL OR m.fund_code = :fund) AND (:cat IS NULL OR c.code = :cat)
                  AND (:allUnits = 1 OR w.org_unit_id IN (:units)) AND\s""" + sc.sql()
                + " ORDER BY c.code, i.item_code, w.code, m.fund_code").param("d", date).param("fund", fund).param("cat", category)
                .param("allUnits", by.sqlAll()).param("units", by.sqlUnits()).params(sc.params())
                .query((rs, n) -> new Object[] {new ValuationRow(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getString(6), rs.getString(7), rs.getBigDecimal(8).stripTrailingZeros(), rs.getBigDecimal(9).divide(rs.getBigDecimal(8), 4,
                                RoundingMode.HALF_UP), s(rs.getBigDecimal(9))), rs.getString(10)}).list();
        var cats = new LinkedHashMap<String, Object[]>();
        for (var r : rows) {
            var v = (ValuationRow) r[0];
            cats.computeIfAbsent(v.categoryCode(), k -> new Object[] {r[1], v.costingMethod(), BigDecimal.ZERO});
            var c = cats.get(v.categoryCode());
            c[2] = ((BigDecimal) c[2]).add(v.value());
        }
        var values = rows.stream().map(r -> (ValuationRow) r[0]).toList();
        var showLayers = !date.isBefore(clock.today());
        var layers = showLayers ? layers(fund, category, date, by, visible) : List.<Layer>of();
        return new Valuation(date, values, cats.entrySet().stream().map(e -> new CategoryTotal(e.getKey(), (String) e.getValue()[0],
                (String) e.getValue()[1], s((BigDecimal) e.getValue()[2]))).toList(), s(values.stream().map(ValuationRow::value)
                        .reduce(BigDecimal.ZERO, BigDecimal::add)), layers, showLayers, by.label());
    }

    private List<Layer> layers(String fund, String category, LocalDate today, ReportingDimensions.Filter by,
            ph.gov.pcso.fas.shared.security.DataScope visible) {
        var sl = OfficeFilter.of(visible, "w.org_unit_id", "l.fund_code", "sl");
        var names = new HashMap<Long, String>();
        return jdbc.sql("""
                SELECT i.item_code, w.code, l.fund_code, l.received_on, l.source_ref, l.qty_remaining, l.unit_cost, l.cost_remaining, l.supplier_id,
                    l.si_no, l.dr_no, l.batch_no, l.expiry_date
                FROM inv.stock_lot l JOIN inv.item i ON i.id = l.item_id JOIN inv.item_category c ON c.id = i.category_id JOIN inv.warehouse w ON w.id = l.warehouse_id
                WHERE l.qty_remaining > 0 AND (:fund IS NULL OR l.fund_code = :fund) AND (:cat IS NULL OR c.code = :cat)
                  AND (:allUnits = 1 OR w.org_unit_id IN (:units)) AND\s""" + sl.sql()
                + " ORDER BY i.item_code, w.code, l.received_on, l.id").param("fund", fund).param("cat", category)
                .param("allUnits", by.sqlAll()).param("units", by.sqlUnits()).params(sl.params()).query((rs, n) -> {
                    var sup = rs.getObject(9, Long.class);
                    var expiry = rs.getObject(13, LocalDate.class);
                    return new Layer(rs.getString(1), rs.getString(2), rs.getString(3), rs.getObject(4, LocalDate.class), rs.getString(5),
                            rs.getBigDecimal(6).stripTrailingZeros(), rs.getBigDecimal(7), s(rs.getBigDecimal(8)),
                            sup == null ? null : names.computeIfAbsent(sup, id -> suppliers.findById(id).map(SupplierDirectory.SupplierRef::name).orElse(null)),
                            rs.getString(10), rs.getString(11), rs.getString(12), expiry, expiry != null && !expiry.isAfter(today.plusDays(90)));
                }).list();
    }

    // --- reconciliation ---

    @Transactional(readOnly = true)
    public Reconciliation reconcile(LocalDate asOf, String fundCode) {
        access.require(MasterDataService.READ);
        var date = asOf == null ? clock.today() : asOf;
        var fund = upper(fundCode);
        var notes = new ArrayList<String>();
        // 1. per item, warehouse and fund: the stock record (today), the running balance and the sum of movements up to the date
        var checked = new int[1];
        var differences = jdbc.sql("""
                SELECT i.item_code, w.code, x.fund_code, b.quantity, b.total_cost, m.balance_qty, m.balance_cost, x.qty, x.cost
                FROM (SELECT item_id, warehouse_id, fund_code, SUM(quantity) AS qty, SUM(total_cost) AS cost, MAX(id) AS last_id FROM inv.stock_movement
                      WHERE movement_date <= :d GROUP BY item_id, warehouse_id, fund_code) x
                JOIN inv.stock_movement m ON m.id = x.last_id
                LEFT JOIN inv.stock_balance b ON b.item_id = x.item_id AND b.warehouse_id = x.warehouse_id AND b.fund_code = x.fund_code
                JOIN inv.item i ON i.id = x.item_id JOIN inv.warehouse w ON w.id = x.warehouse_id
                WHERE (:fund IS NULL OR x.fund_code = :fund)
                ORDER BY i.item_code, w.code""").param("d", date).param("fund", fund).query((rs, n) -> {
                    checked[0]++;
                    var recQty = rs.getBigDecimal(4);
                    var recVal = rs.getBigDecimal(5);
                    var ledQty = rs.getBigDecimal(6);
                    var ledVal = rs.getBigDecimal(7);
                    var movQty = rs.getBigDecimal(8);
                    var movVal = rs.getBigDecimal(9);
                    var agrees = ledQty.compareTo(movQty) == 0 && ledVal.compareTo(movVal) == 0;
                    if (!date.isBefore(clock.today())) {
                        // the stock record is today's: compare it only for today's reconciliation
                        agrees = agrees && recQty != null && recQty.compareTo(ledQty) == 0 && recVal.compareTo(ledVal) == 0;
                    }
                    return new IntegrityRow(rs.getString(1), rs.getString(2), rs.getString(3), recQty, recVal == null ? null : s(recVal), ledQty, s(ledVal),
                            movQty, s(movVal), agrees);
                }).list().stream().filter(r -> !r.agrees()).toList();
        if (date.isBefore(clock.today())) {
            notes.add("For a past date the running balances are compared with the movements; the stock records hold only today's balances");
        }
        // 2. stock value per fund and inventory account against the general ledger
        var byCategory = jdbc.sql("""
                SELECT m.fund_code, c.code, SUM(m.balance_cost)
                FROM inv.stock_movement m
                JOIN (SELECT item_id, warehouse_id, fund_code, MAX(id) AS last_id FROM inv.stock_movement WHERE movement_date <= :d
                      GROUP BY item_id, warehouse_id, fund_code) last ON last.last_id = m.id
                JOIN inv.item i ON i.id = m.item_id JOIN inv.item_category c ON c.id = i.category_id
                WHERE (:fund IS NULL OR m.fund_code = :fund)
                GROUP BY m.fund_code, c.code""").param("d", date).param("fund", fund)
                .query((rs, n) -> new Object[] {rs.getString(1), rs.getString(2), rs.getBigDecimal(3)}).list();
        var gl = new TreeMap<String, Object[]>(); // fund|account -> [categories, value]
        for (var r : byCategory) {
            String account;
            try {
                account = rules.account("INVENTORY", "STOCK", (String) r[0], (String) r[1], date);
            } catch (DomainException e) {
                notes.add("Category " + r[1] + " (" + r[0] + ") has no approved INVENTORY / STOCK rule: its value is not compared with the ledger");
                continue;
            }
            var v = gl.computeIfAbsent(r[0] + "|" + account, k -> new Object[] {new ArrayList<String>(), BigDecimal.ZERO});
            @SuppressWarnings("unchecked")
            var list = (List<String>) v[0];
            list.add((String) r[1]);
            v[1] = ((BigDecimal) v[1]).add((BigDecimal) r[2]);
        }
        var glRows = gl.entrySet().stream().map(e -> {
            var k = e.getKey().split("\\|", 2);
            @SuppressWarnings("unchecked")
            var cats = (List<String>) e.getValue()[0];
            var value = s((BigDecimal) e.getValue()[1]);
            var book = s(ledger.bookBalanceAsOf(k[1], k[0], date));
            return new GlRow(k[0], k[1], cats, value, book, value.subtract(book));
        }).toList();
        if (glRows.stream().anyMatch(r -> r.difference().signum() != 0)) {
            notes.add("A difference with the ledger can be an entry posted to the inventory account directly, or an account shared with other assets");
        }
        // 3. totals per warehouse, rolled up the hierarchy
        var warehouses = jdbc.sql("SELECT id, code, name, parent_id FROM inv.warehouse WHERE active = 1").query((rs, n) -> new Object[] {rs.getLong(1),
                rs.getString(2), rs.getString(3), rs.getObject(4, Long.class)}).list();
        var own = new HashMap<Long, BigDecimal>();
        jdbc.sql("""
                SELECT m.warehouse_id, SUM(m.balance_cost)
                FROM inv.stock_movement m
                JOIN (SELECT item_id, warehouse_id, fund_code, MAX(id) AS last_id FROM inv.stock_movement WHERE movement_date <= :d
                      GROUP BY item_id, warehouse_id, fund_code) last ON last.last_id = m.id
                WHERE (:fund IS NULL OR m.fund_code = :fund) GROUP BY m.warehouse_id""").param("d", date).param("fund", fund).query((rs, n) -> {
                    own.put(rs.getLong(1), rs.getBigDecimal(2));
                    return 1;
                }).list();
        var children = new HashMap<Long, List<Long>>();
        var byId = new HashMap<Long, Object[]>();
        for (var w : warehouses) {
            byId.put((Long) w[0], w);
            if (w[3] != null) {
                children.computeIfAbsent((Long) w[3], k -> new ArrayList<>()).add((Long) w[0]);
            }
        }
        var tree = new ArrayList<WarehouseRow>();
        warehouses.stream().filter(w -> w[3] == null || !byId.containsKey((Long) w[3])).sorted(Comparator.comparing(w -> (String) w[1]))
                .forEach(root -> walk((Long) root[0], 0, byId, children, own, tree));
        // 4. documents that have moved nothing yet
        var pending = jdbc.sql("""
                SELECT d.doc_type, d.doc_no, d.status, w.code, tw.code, d.fund_code, d.doc_date
                FROM inv.stock_document d JOIN inv.warehouse w ON w.id = d.warehouse_id LEFT JOIN inv.warehouse tw ON tw.id = d.to_warehouse_id
                WHERE d.status IN ('DRAFT', 'PENDING') AND (:fund IS NULL OR d.fund_code = :fund)
                ORDER BY d.doc_date, d.id""").param("fund", fund).query((rs, n) -> new PendingDocument(rs.getString(1), rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getString(5), rs.getString(6), rs.getObject(7, LocalDate.class))).list();
        return new Reconciliation(date, differences, checked[0], glRows, tree, pending, notes);
    }

    private BigDecimal walk(long id, int level, Map<Long, Object[]> byId, Map<Long, List<Long>> children, Map<Long, BigDecimal> own, List<WarehouseRow> out) {
        var w = byId.get(id);
        var index = out.size();
        out.add(null);
        var total = own.getOrDefault(id, BigDecimal.ZERO);
        for (var c : children.getOrDefault(id, List.of()).stream().sorted(Comparator.comparing(c -> (String) byId.get(c)[1])).toList()) {
            total = total.add(walk(c, level + 1, byId, children, own, out));
        }
        var parent = w[3] == null || !byId.containsKey((Long) w[3]) ? null : (String) byId.get((Long) w[3])[1];
        out.set(index, new WarehouseRow((String) w[1], (String) w[2], parent, level, s(own.getOrDefault(id, BigDecimal.ZERO)), s(total)));
        return total;
    }

    // --- ad hoc ---

    @Transactional(readOnly = true)
    public Adhoc adhoc(LocalDate from, LocalDate to, String fundCode, List<String> groupBy, List<String> types) {
        var sc = OfficeFilter.of(access.requireAny(MasterDataService.READ), "w.org_unit_id", "m.fund_code", "sc"); // the user's warehouses (Inc 166)
        var t = to == null ? clock.today() : to;
        var f = from == null ? t.withDayOfMonth(1) : from;
        if (f.isAfter(t) || f.plusYears(5).isBefore(t)) {
            throw new Errors.RuleViolation("INVALID_RANGE", "A range of up to five years, the first date not after the last");
        }
        var groups = EnumSet.noneOf(Group.class);
        for (var g : groupBy == null || groupBy.isEmpty() ? List.of("ITEM") : groupBy) {
            try {
                groups.add(Group.valueOf(g.trim().toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException e) {
                throw new Errors.RuleViolation("INVALID_GROUP", "Group by ITEM, CATEGORY, WAREHOUSE, OFFICE, TYPE, FUND or MONTH");
            }
        }
        var wanted = types == null ? List.<String>of() : types.stream().map(x -> x.trim().toUpperCase(Locale.ROOT)).toList();
        var units = new HashMap<Long, String>();
        var acc = new LinkedHashMap<Map<String, String>, Object[]>();
        jdbc.sql("""
                SELECT i.item_code, c.code, w.code, m.org_unit_id, m.movement_type, m.fund_code, YEAR(m.movement_date), MONTH(m.movement_date),
                    m.quantity, m.total_cost
                FROM inv.stock_movement m JOIN inv.item i ON i.id = m.item_id JOIN inv.item_category c ON c.id = i.category_id
                JOIN inv.warehouse w ON w.id = m.warehouse_id
                WHERE m.movement_date BETWEEN :f AND :t AND (:fund IS NULL OR m.fund_code = :fund) AND\s""" + sc.sql()
                + " ORDER BY m.movement_date, m.id").param("f", f).param("t", t).param("fund", upper(fundCode)).params(sc.params()).query((rs, n) -> {
                    var type = rs.getString(5);
                    if (!wanted.isEmpty() && !wanted.contains(type)) {
                        return 0;
                    }
                    var key = new LinkedHashMap<String, String>();
                    for (var g : groups) {
                        key.put(g.name(), switch (g) {
                            case ITEM -> rs.getString(1);
                            case CATEGORY -> rs.getString(2);
                            case WAREHOUSE -> rs.getString(3);
                            case OFFICE -> {
                                var u = rs.getObject(4, Long.class);
                                yield u == null ? "" : units.computeIfAbsent(u, id -> org.unit(id).map(OrgDirectory.UnitRef::code).orElse("?"));
                            }
                            case TYPE -> type;
                            case FUND -> rs.getString(6);
                            case MONTH -> rs.getInt(7) + "-" + String.format("%02d", rs.getInt(8));
                        });
                    }
                    var v = acc.computeIfAbsent(key, k -> new Object[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0});
                    var q = rs.getBigDecimal(9);
                    var c = rs.getBigDecimal(10);
                    if (q.signum() >= 0) {
                        v[0] = ((BigDecimal) v[0]).add(q);
                        v[2] = ((BigDecimal) v[2]).add(c);
                    } else {
                        v[1] = ((BigDecimal) v[1]).add(q.negate());
                        v[3] = ((BigDecimal) v[3]).add(c.negate());
                    }
                    v[4] = (int) v[4] + 1;
                    return 1;
                }).list();
        var rows = acc.entrySet().stream().map(e -> new AdhocRow(e.getKey(), ((BigDecimal) e.getValue()[0]).stripTrailingZeros(),
                ((BigDecimal) e.getValue()[1]).stripTrailingZeros(), s((BigDecimal) e.getValue()[2]), s((BigDecimal) e.getValue()[3]), (int) e.getValue()[4]))
                .sorted(Comparator.comparing(r -> String.join("|", r.group().values()))).toList();
        return new Adhoc(f, t, groups.stream().map(Enum::name).toList(), rows, s(rows.stream().map(AdhocRow::valueIn).reduce(BigDecimal.ZERO, BigDecimal::add)),
                s(rows.stream().map(AdhocRow::valueOut).reduce(BigDecimal.ZERO, BigDecimal::add)));
    }

    private static BigDecimal s(BigDecimal v) {
        return v == null ? null : v.setScale(2, RoundingMode.HALF_UP);
    }

    private static String upper(String s) {
        return s == null || s.isBlank() ? null : s.trim().toUpperCase(Locale.ROOT);
    }
}
