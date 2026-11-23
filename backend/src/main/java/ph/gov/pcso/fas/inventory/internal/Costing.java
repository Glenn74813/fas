package ph.gov.pcso.fas.inventory.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * Cost of an issue (TOR 23.13). Pure. FIFO takes the oldest layers first at their own cost; moving weighted average
 * prices the whole quantity at the current average. Either way quantities leave the layers oldest first (so batches
 * and expiry dates stay right), and a layer or balance that empties gives up exactly what is left, so rounding never
 * leaves a stray centavo in stock.
 */
final class Costing {

    static final String FIFO = "FIFO";
    static final String WEIGHTED_AVERAGE = "WEIGHTED_AVERAGE";

    record Layer(long id, BigDecimal qtyRemaining, BigDecimal costRemaining, BigDecimal unitCost) {
    }

    record Take(long layerId, BigDecimal qty, BigDecimal cost) {
    }

    record Issue(List<Take> takes, BigDecimal totalCost) {
        BigDecimal unitCost(BigDecimal qty) {
            return totalCost.divide(qty, 4, RoundingMode.HALF_UP);
        }
    }

    private Costing() {
    }

    /** Layers in receipt order (oldest first); {@code balanceQty}/{@code balanceCost} are the item's totals in the same place and fund. */
    static Issue issue(String method, List<Layer> layers, BigDecimal balanceQty, BigDecimal balanceCost, BigDecimal qty) {
        if (qty.signum() <= 0) {
            throw new IllegalArgumentException("Issue a positive quantity");
        }
        if (qty.compareTo(balanceQty) > 0) {
            throw new IllegalArgumentException("Only " + balanceQty.stripTrailingZeros().toPlainString() + " in stock");
        }
        var takes = new ArrayList<Take>();
        var left = qty;
        var fifoCost = BigDecimal.ZERO;
        for (var l : layers) {
            if (left.signum() == 0) {
                break;
            }
            var take = left.min(l.qtyRemaining());
            if (take.signum() <= 0) {
                continue;
            }
            var cost = take.compareTo(l.qtyRemaining()) == 0 ? l.costRemaining() : take.multiply(l.unitCost()).setScale(2, RoundingMode.HALF_UP);
            takes.add(new Take(l.id(), take, cost));
            fifoCost = fifoCost.add(cost);
            left = left.subtract(take);
        }
        if (left.signum() > 0) {
            throw new IllegalStateException("The stock layers hold less than the balance");
        }
        if (FIFO.equals(method)) {
            return new Issue(takes, fifoCost);
        }
        var total = qty.compareTo(balanceQty) == 0 ? balanceCost
                : balanceCost.multiply(qty).divide(balanceQty, 2, RoundingMode.HALF_UP);
        return new Issue(takes, total);
    }
}
