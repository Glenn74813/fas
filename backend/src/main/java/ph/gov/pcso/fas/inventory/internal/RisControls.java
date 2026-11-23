package ph.gov.pcso.fas.inventory.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Types;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.budget.BudgetApi;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;

/**
 * Controls on requisitions (RIS) beyond their approval (MP 11-08, 11-10).
 * <ul>
 * <li><b>Item-level budget</b>, for the funds listed in the approved setting {@value #BUDGET_KEY}: on submission the items'
 * estimated cost (quantity × average cost in the warehouse and fund) is pre-committed against the requesting office's
 * budget for each item category's expense account ({@code INVENTORY/EXPENSE}); the fund's control mode applies (HARD
 * refuses without an override, SOFT needs the requester's acknowledgement). On issue it becomes actual at the issue
 * cost; on rejection, return or cancellation it is released.</li>
 * <li><b>Reservations</b>: an approved RIS not yet issued holds its quantities in the order of approval: a later
 * requisition cannot be issued stock held for an earlier one.</li>
 * </ul>
 */
@Component
class RisControls {

    static final String BUDGET_KEY = "inv.ris-budget-control";

    private final JdbcClient jdbc;
    private final ItemRepository items;
    private final ItemCategoryRepository categories;
    private final StockBalanceRepository balances;
    private final BudgetApi budget;
    private final AccountDetermination rules;
    private final ConfigLookup config;
    private final OrgDirectory org;
    private final com.fasterxml.jackson.databind.ObjectMapper json;

    RisControls(JdbcClient jdbc, ItemRepository items, ItemCategoryRepository categories, StockBalanceRepository balances, BudgetApi budget,
            AccountDetermination rules, ConfigLookup config, OrgDirectory org, com.fasterxml.jackson.databind.ObjectMapper json) {
        this.json = json;
        this.jdbc = jdbc;
        this.items = items;
        this.categories = categories;
        this.balances = balances;
        this.budget = budget;
        this.rules = rules;
        this.config = config;
        this.org = org;
    }

    record Availability(String itemCode, String itemName, String unit, BigDecimal onHand, BigDecimal reserved, BigDecimal available) {
    }

    /** One expense account's estimate on a requisition, with what the budget has left before it. */
    record BudgetLine(String accountCode, BigDecimal estimate, BigDecimal available, String controlMode, boolean exceeds) {
    }

    boolean budgetControlled(String fund, LocalDate date) {
        return config.effective(BUDGET_KEY, date).map(v -> funds(v.value(), json).contains(fund)).orElse(false);
    }

    static List<String> funds(String value, com.fasterxml.jackson.databind.ObjectMapper json) {
        try {
            List<String> list = json.readValue(value, new com.fasterxml.jackson.core.type.TypeReference<List<String>>() {
            });
            return list == null ? List.of() : list.stream().filter(java.util.Objects::nonNull).map(f -> f.trim().toUpperCase(java.util.Locale.ROOT)).toList();
        } catch (Exception e) {
            throw new IllegalArgumentException("Give a JSON array of fund codes, e.g. [\"OPERATING\"]");
        }
    }

    /** The estimate per expense account, at the items' average cost in the RIS's warehouse and fund. */
    Map<String, BigDecimal> estimate(Ris ris) {
        var out = new TreeMap<String, BigDecimal>();
        for (var l : ris.getLines()) {
            var item = items.findById(l.getItemId()).orElseThrow();
            var cat = categories.findById(item.getCategoryId()).orElseThrow().getCode();
            var account = rules.account("INVENTORY", "EXPENSE", ris.getFundCode(), cat, ris.getRisDate());
            var b = balances.findByItemId(item.getId()).stream().filter(x -> x.getWarehouseId() == ris.getWarehouseId() && x.getFundCode().equals(ris.getFundCode()))
                    .findFirst();
            var unitCost = b.filter(x -> x.getQuantity().signum() > 0).map(x -> x.getTotalCost().divide(x.getQuantity(), 4, RoundingMode.HALF_UP))
                    .orElse(BigDecimal.ZERO);
            out.merge(account, l.getQtyRequested().multiply(unitCost).setScale(2, RoundingMode.HALF_UP), BigDecimal::add);
        }
        return out;
    }

    /** What the budget check would say, for the requester before submitting. */
    List<BudgetLine> preview(Ris ris) {
        if (!budgetControlled(ris.getFundCode(), ris.getRisDate())) {
            return List.of();
        }
        var office = org.unit(ris.getOrgUnitId()).orElseThrow().publicId();
        var out = new ArrayList<BudgetLine>();
        estimate(ris).forEach((account, amount) -> {
            var a = budget.availability(ris.getFundCode(), office, account, ris.getRisDate());
            out.add(new BudgetLine(account, amount, a.available(), a.controlMode(), amount.compareTo(a.available()) > 0));
        });
        return out;
    }

    /** On submission: pre-commit the estimate per expense account (when the setting is on). */
    void commit(Ris ris, String acknowledgement) {
        if (!budgetControlled(ris.getFundCode(), ris.getRisDate())) {
            return;
        }
        var office = org.unit(ris.getOrgUnitId()).orElseThrow().publicId();
        var ack = acknowledgement == null || acknowledgement.isBlank() ? null : acknowledgement.trim();
        for (var e : estimate(ris).entrySet()) {
            if (e.getValue().signum() == 0) {
                continue;
            }
            var r = budget.move(new BudgetApi.Movement("inventory", "RIS", ris.getPublicId().toString(), "PRE_COMMIT",
                    "ris:" + ris.getPublicId() + ":commit:" + e.getKey(), ris.getRisDate(), ris.getFundCode(), office, e.getKey(), null,
                    BudgetApi.Stage.PRE_COMMITMENT, e.getValue(), ack, null));
            jdbc.sql("""
                    MERGE inv.ris_budget AS t USING (SELECT :r AS ris_id, :a AS account_code) AS s ON t.ris_id = s.ris_id AND t.account_code = s.account_code
                    WHEN MATCHED THEN UPDATE SET estimate = :e, budget_line_id = :line, status = 'COMMITTED', acknowledgement = :ack
                    WHEN NOT MATCHED THEN INSERT (ris_id, account_code, estimate, budget_line_id, status, acknowledgement)
                         VALUES (:r, :a, :e, :line, 'COMMITTED', :ack);""")
                    .param("r", ris.getId()).param("a", e.getKey()).param("e", e.getValue()).param("line", r.after().budgetLineId())
                    .param("ack", new SqlParameterValue(Types.NVARCHAR, ack)).update();
        }
    }

    /** On rejection, return or cancellation: release what is still pre-committed. */
    void release(Ris ris, String why) {
        var office = org.unit(ris.getOrgUnitId()).orElseThrow().publicId();
        for (var c : committed(ris)) {
            budget.move(new BudgetApi.Movement("inventory", "RIS", ris.getPublicId().toString(), "RELEASED",
                    "ris:" + ris.getPublicId() + ":release:" + c.account + ":" + why, ris.getRisDate(), ris.getFundCode(), office, c.account,
                    BudgetApi.Stage.PRE_COMMITMENT, null, c.estimate, null, c.line));
            setStatus(ris, c.account, "RELEASED");
        }
    }

    /**
     * On issue: what was issued becomes actual at its cost. Up to the estimate it moves from the pre-commitment; a cost
     * above the estimate is new consumption, checked as such; what was not used is released.
     */
    void actual(Ris ris, Map<String, BigDecimal> issuedCostByAccount, LocalDate date) {
        var office = org.unit(ris.getOrgUnitId()).orElseThrow().publicId();
        var byAccount = new HashMap<String, Committed>();
        committed(ris).forEach(c -> byAccount.put(c.account, c));
        if (byAccount.isEmpty()) {
            return;
        }
        var key = "ris:" + ris.getPublicId() + ":";
        for (var c : byAccount.values()) {
            var cost = issuedCostByAccount.getOrDefault(c.account, BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
            var moved = cost.min(c.estimate);
            if (moved.signum() > 0) {
                budget.move(new BudgetApi.Movement("inventory", "RIS", ris.getPublicId().toString(), "ISSUED", key + "actual:" + c.account, date, ris.getFundCode(),
                        office, c.account, BudgetApi.Stage.PRE_COMMITMENT, BudgetApi.Stage.ACTUAL, moved, null, c.line));
            }
            if (cost.compareTo(c.estimate) > 0) {
                budget.move(new BudgetApi.Movement("inventory", "RIS", ris.getPublicId().toString(), "ISSUED_ABOVE_ESTIMATE", key + "above:" + c.account, date,
                        ris.getFundCode(), office, c.account, null, BudgetApi.Stage.ACTUAL, cost.subtract(c.estimate),
                        c.acknowledgement == null ? "Issued at actual cost above the estimate (RIS " + ris.getRisNo() + ")" : c.acknowledgement, c.line));
            } else if (c.estimate.compareTo(cost) > 0) {
                budget.move(new BudgetApi.Movement("inventory", "RIS", ris.getPublicId().toString(), "UNUSED_RELEASED", key + "unused:" + c.account, date,
                        ris.getFundCode(), office, c.account, BudgetApi.Stage.PRE_COMMITMENT, null, c.estimate.subtract(cost), null, c.line));
            }
            setStatus(ris, c.account, "ACTUAL");
        }
    }

    /**
     * On issue: an item's quantity may come only from stock not held for requisitions approved before this one, so stock
     * reserved by an earlier approval is not given to a later requisition (issuing less than approved stays allowed).
     */
    void requireFree(Ris ris, Item item, BigDecimal qty) {
        var onHand = onHand(item.getId(), ris.getWarehouseId(), ris.getFundCode());
        var held = jdbc.sql("""
                SELECT COALESCE(SUM(l.qty_requested), 0) FROM inv.ris_line l JOIN inv.ris r ON r.id = l.ris_id
                JOIN inv.ris me ON me.id = :me
                WHERE r.status = 'APPROVED' AND l.item_id = :i AND r.warehouse_id = :w AND r.fund_code = :f AND r.id <> me.id
                  AND (r.approved_at < me.approved_at OR (r.approved_at = me.approved_at AND r.id < me.id))""")
                .param("me", ris.getId()).param("i", item.getId()).param("w", ris.getWarehouseId()).param("f", ris.getFundCode())
                .query(BigDecimal.class).single();
        var free = onHand.subtract(held);
        if (held.signum() > 0 && qty.compareTo(free) > 0) {
            throw new Errors.RuleViolation("STOCK_RESERVED", item.getItemCode() + ": " + plain(held) + " of the " + plain(onHand)
                    + " on hand are held for requisitions approved earlier; at most " + plain(free.max(BigDecimal.ZERO)) + " can be issued now");
        }
    }

    /** Stock per item in a warehouse and fund: on hand, held by approved RIS not yet issued, and free. */
    List<Availability> availability(long warehouseId, String fund) {
        var out = new ArrayList<Availability>();
        for (var b : balances.findByWarehouseIdAndFundCode(warehouseId, fund)) {
            var item = items.findById(b.getItemId()).orElseThrow();
            var held = reserved(item.getId(), warehouseId, fund, null);
            out.add(new Availability(item.getItemCode(), item.getName(), item.getUnit(), quantity(b.getQuantity()), quantity(held),
                    quantity(b.getQuantity().subtract(held))));
        }
        out.sort(java.util.Comparator.comparing(Availability::itemCode));
        return out;
    }

    private BigDecimal onHand(long itemId, long warehouseId, String fund) {
        return balances.findByItemId(itemId).stream().filter(b -> b.getWarehouseId() == warehouseId && b.getFundCode().equals(fund))
                .map(StockBalance::getQuantity).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private BigDecimal reserved(long itemId, long warehouseId, String fund, Long exceptRis) {
        return jdbc.sql("""
                SELECT COALESCE(SUM(l.qty_requested), 0) FROM inv.ris_line l JOIN inv.ris r ON r.id = l.ris_id
                WHERE r.status = 'APPROVED' AND l.item_id = :i AND r.warehouse_id = :w AND r.fund_code = :f AND (:x IS NULL OR r.id <> :x)""")
                .param("i", itemId).param("w", warehouseId).param("f", fund).param("x", new SqlParameterValue(Types.BIGINT, exceptRis))
                .query(BigDecimal.class).single();
    }

    private record Committed(String account, BigDecimal estimate, UUID line, String acknowledgement) {
    }

    private List<Committed> committed(Ris ris) {
        return jdbc.sql("SELECT account_code, estimate, budget_line_id, acknowledgement FROM inv.ris_budget WHERE ris_id = :r AND status = 'COMMITTED'")
                .param("r", ris.getId()).query((rs, n) -> new Committed(rs.getString(1), rs.getBigDecimal(2).setScale(2, RoundingMode.HALF_UP),
                        rs.getObject(3, UUID.class), rs.getString(4))).list();
    }

    private void setStatus(Ris ris, String account, String status) {
        jdbc.sql("UPDATE inv.ris_budget SET status = :s WHERE ris_id = :r AND account_code = :a").param("s", status).param("r", ris.getId())
                .param("a", account).update();
    }

    /** Without trailing zeros, never in exponent form (10, not 1E+1). */
    private static BigDecimal quantity(BigDecimal v) {
        var s = v.stripTrailingZeros();
        return s.scale() < 0 ? s.setScale(0) : s;
    }

    private static String plain(BigDecimal v) {
        var s = v.stripTrailingZeros();
        return (s.scale() < 0 ? s.setScale(0) : s).toPlainString();
    }
}

/** Checks the requisition budget-control setting: a list of active fund codes. */
@Component
class RisBudgetControlValidator implements ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator {

    private final com.fasterxml.jackson.databind.ObjectMapper json;
    private final OrgDirectory org;

    RisBudgetControlValidator(com.fasterxml.jackson.databind.ObjectMapper json, OrgDirectory org) {
        this.json = json;
        this.org = org;
    }

    @Override
    public boolean supports(String key) {
        return RisControls.BUDGET_KEY.equals(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        try {
            return RisControls.funds(value, json).stream().filter(f -> !org.fundIsActive(f)).map(f -> f + " is not an active fund").toList();
        } catch (IllegalArgumentException e) {
            return List.of(e.getMessage());
        }
    }
}
