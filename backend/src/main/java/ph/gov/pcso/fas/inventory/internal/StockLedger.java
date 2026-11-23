package ph.gov.pcso.fas.inventory.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The only writer of stock: every receipt, issue, transfer, adjustment and return updates the cost layers, the
 * balance and the stock card together, in the caller's transaction (perpetual inventory, MP-11-03). Stock going out is
 * costed by the item category's method.
 */
@Component
class StockLedger {

    static final String RECEIPT = "RECEIPT";
    static final String ISSUE = "ISSUE";
    static final String TRANSFER = "TRANSFER";
    static final String ADJUST = "ADJUST";
    static final String RETURN = "RETURN";
    static final String REVALUE = "REVALUE";

    private final StockLotRepository lots;
    private final StockBalanceRepository balances;
    private final StockMovementRepository movements;
    private final ItemRepository items;
    private final ItemCategoryRepository categories;
    private final BusinessClock clock;

    StockLedger(StockLotRepository lots, StockBalanceRepository balances, StockMovementRepository movements, ItemRepository items,
            ItemCategoryRepository categories, BusinessClock clock) {
        this.lots = lots;
        this.balances = balances;
        this.movements = movements;
        this.items = items;
        this.categories = categories;
        this.clock = clock;
    }

    /** Part of what went out, with the layer it came from (so a transfer can rebuild the same FIFO layers elsewhere). */
    record Piece(BigDecimal qty, BigDecimal cost, BigDecimal unitCost, LocalDate receivedOn, String batchNo, LocalDate expiryDate, Long supplierId, String drNo, String siNo) {
    }

    record Issued(BigDecimal quantity, BigDecimal unitCost, BigDecimal totalCost, List<Piece> pieces) {
    }

    /** Adds a cost layer of {@code qty} at {@code unitCost} (value rounded to centavos). Returns the value received. */
    BigDecimal receive(long itemId, long warehouseId, String fund, LocalDate date, BigDecimal qty, BigDecimal unitCost, StockMovement.Refs refs) {
        var cost = qty.multiply(unitCost).setScale(2, RoundingMode.HALF_UP);
        add(itemId, warehouseId, fund, date, date, qty, unitCost, cost, RECEIPT, refs);
        return cost;
    }

    /**
     * Adds a cost layer worth exactly {@code cost} ({@code unitCost} prices later partial FIFO issues from it). {@code receivedOn} orders the layer for FIFO: a transfer keeps the
     * original receipt date, so the layers issue in the same order in the new warehouse.
     */
    void add(long itemId, long warehouseId, String fund, LocalDate date, LocalDate receivedOn, BigDecimal qty, BigDecimal unitCost, BigDecimal cost,
            String type, StockMovement.Refs refs) {
        lots.save(new StockLot(itemId, warehouseId, fund, receivedOn, qty, unitCost, cost, refs.batchNo(), refs.expiryDate(), refs.supplierId(), refs.drNo(),
                refs.siNo(), refs.docNo()));
        var balance = balances.lock(itemId, warehouseId, fund).orElseGet(() -> new StockBalance(itemId, warehouseId, fund));
        balance.add(qty, cost);
        balances.saveAndFlush(balance);
        movements.save(new StockMovement(itemId, warehouseId, fund, date, type, qty, unitCost, cost, balance.getQuantity(), balance.getTotalCost(), refs,
                clock.now()));
    }

    /** Takes {@code qty} out at cost (FIFO or moving weighted average, by the item's category). */
    Issued issue(long itemId, long warehouseId, String fund, LocalDate date, BigDecimal qty, StockMovement.Refs refs) {
        return take(itemId, warehouseId, fund, date, qty, refs, ISSUE, null);
    }

    /**
     * Takes {@code qty} out, recorded as {@code type}. With {@code fromSourceRef} the quantity comes from the layers that
     * document received (a return of that delivery); FIFO then costs it at those layers, weighted average at average.
     */
    Issued take(long itemId, long warehouseId, String fund, LocalDate date, BigDecimal qty, StockMovement.Refs refs, String type, String fromSourceRef) {
        var item = items.findById(itemId).orElseThrow();
        var method = categories.findById(item.getCategoryId()).orElseThrow().getCostingMethod();
        var balance = balances.lock(itemId, warehouseId, fund).orElseThrow(() -> new Errors.RuleViolation("OUT_OF_STOCK",
                item.getItemCode() + " is not in stock in this warehouse for the " + fund + " fund"));
        var all = lots.lockOpen(itemId, warehouseId, fund);
        var open = all;
        if (fromSourceRef != null) {
            open = open.stream().filter(l -> fromSourceRef.equals(l.getSourceRef())).toList();
            var there = open.stream().map(StockLot::getQtyRemaining).reduce(BigDecimal.ZERO, BigDecimal::add);
            if (qty.compareTo(there) > 0) {
                throw new Errors.RuleViolation("OUT_OF_STOCK", item.getItemCode() + ": only " + there.stripTrailingZeros().toPlainString() + " of what "
                        + fromSourceRef + " received is still in this warehouse");
            }
        }
        Costing.Issue issue;
        try {
            var layers = open.stream().map(StockLot::layer).toList();
            if (fromSourceRef != null && Costing.FIFO.equals(method)) {
                // cost the return at the delivery's own layers
                var q = layers.stream().map(Costing.Layer::qtyRemaining).reduce(BigDecimal.ZERO, BigDecimal::add);
                var c = layers.stream().map(Costing.Layer::costRemaining).reduce(BigDecimal.ZERO, BigDecimal::add);
                issue = Costing.issue(method, layers, q, c, qty);
            } else if (fromSourceRef != null) {
                var average = Costing.issue(method, List.of(new Costing.Layer(0, balance.getQuantity(), balance.getTotalCost(), BigDecimal.ZERO)),
                        balance.getQuantity(), balance.getTotalCost(), qty).totalCost();
                var fifo = Costing.issue(Costing.FIFO, layers, layers.stream().map(Costing.Layer::qtyRemaining).reduce(BigDecimal.ZERO, BigDecimal::add),
                        BigDecimal.ZERO, qty);
                issue = new Costing.Issue(fifo.takes(), average);
            } else {
                issue = Costing.issue(method, layers, balance.getQuantity(), balance.getTotalCost(), qty);
            }
        } catch (IllegalArgumentException e) {
            throw new Errors.RuleViolation("OUT_OF_STOCK", item.getItemCode() + ": " + e.getMessage());
        }
        var byId = new java.util.HashMap<Long, StockLot>();
        open.forEach(l -> byId.put(l.getId(), l));
        var first = byId.get(issue.takes().get(0).layerId());
        var fifo = Costing.FIFO.equals(method);
        var pieces = new ArrayList<Piece>();
        for (var t : issue.takes()) {
            var lot = byId.get(t.layerId());
            lot.take(t.qty(), fifo ? t.cost() : BigDecimal.ZERO);
            if (fifo) {
                pieces.add(new Piece(t.qty(), t.cost(), lot.getLotUnitCost(), lot.getReceivedOn(), lot.getBatchNo(), lot.getExpiryDate(), lot.getSupplierId(), lot.getDrNo(),
                        lot.getSiNo()));
            }
        }
        if (!fifo) {
            pieces.add(new Piece(qty, issue.totalCost(), issue.totalCost().divide(qty, 4, RoundingMode.HALF_UP), date, first.getBatchNo(), first.getExpiryDate(), first.getSupplierId(), first.getDrNo(),
                    first.getSiNo()));
        }
        balance.add(qty.negate(), issue.totalCost().negate());
        balances.saveAndFlush(balance);
        if (!fifo) {
            revalue(all, balance.getTotalCost());
        }
        var unit = issue.unitCost(qty);
        var withLot = new StockMovement.Refs(refs.docType(), refs.docNo(), refs.orgUnitId(), refs.prNo(), refs.poNo(), first.getSupplierId(), first.getDrNo(),
                first.getSiNo(), first.getBatchNo(), first.getExpiryDate());
        movements.save(new StockMovement(itemId, warehouseId, fund, date, type, qty.negate(), unit, issue.totalCost().negate(), balance.getQuantity(),
                balance.getTotalCost(), withLot, clock.now()));
        return new Issued(qty, unit, issue.totalCost(), pieces);
    }

    /**
     * Reduces the value of what is on hand to {@code newValue} without moving quantity (a write-down to net realizable
     * value, GAM Vol. I ch. 8): each open layer keeps its share of the value by quantity, and the stock card shows a
     * REVALUE line. Returns the amount written down.
     */
    BigDecimal revalue(long itemId, long warehouseId, String fund, LocalDate date, BigDecimal newValue, StockMovement.Refs refs) {
        var balance = balances.lock(itemId, warehouseId, fund).orElseThrow(() -> new Errors.RuleViolation("OUT_OF_STOCK", "Nothing is on hand to write down"));
        var value = newValue.setScale(2, RoundingMode.HALF_UP);
        var down = balance.getTotalCost().subtract(value);
        if (down.signum() <= 0) {
            throw new Errors.RuleViolation("NOT_BELOW_COST", "The net realizable value is not below the cost on hand of " + balance.getTotalCost().toPlainString());
        }
        revalue(lots.lockOpen(itemId, warehouseId, fund), value);
        balance.add(BigDecimal.ZERO, down.negate());
        balances.saveAndFlush(balance);
        movements.save(new StockMovement(itemId, warehouseId, fund, date, REVALUE, BigDecimal.ZERO, BigDecimal.ZERO, down.negate(), balance.getQuantity(),
                balance.getTotalCost(), refs, clock.now()));
        return down;
    }

    /**
     * Weighted average: what is left in the layers is worth the new balance, spread by quantity at the average (the
     * last layer takes the rounding), so the layers always add up to the balance and a later change to FIFO starts
     * from the right values.
     */
    private static void revalue(List<StockLot> layers, BigDecimal value) {
        var left = layers.stream().filter(l -> l.getQtyRemaining().signum() > 0).toList();
        var qty = left.stream().map(StockLot::getQtyRemaining).reduce(BigDecimal.ZERO, BigDecimal::add);
        var rest = value;
        for (int i = 0; i < left.size(); i++) {
            var l = left.get(i);
            var v = i == left.size() - 1 ? rest : value.multiply(l.getQtyRemaining()).divide(qty, 2, RoundingMode.HALF_UP).min(rest);
            l.revalue(v);
            rest = rest.subtract(v);
        }
    }
}
