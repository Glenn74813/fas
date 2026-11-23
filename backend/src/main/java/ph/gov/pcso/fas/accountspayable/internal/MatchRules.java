package ph.gov.pcso.fas.accountspayable.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * The three-way match (TOR 13.3, 22.4.9), pure: an invoice line is matched with its PO line (price) and with the
 * accepted receipts on that line not yet invoiced (quantity). Receipts are taken oldest first; a receipt taken in full
 * gives up exactly its remaining value, so partial invoicing leaves no centavo behind.
 *
 * <p>Quantities above what was accepted and not yet invoiced are never tolerated. A price different from the PO's is
 * an exception unless PCSO's approved {@code ap.match-tolerances} allow it (CL-018); without that setting prices must
 * equal the PO's. A tolerated price difference is the line's variance (amount payable − value received).
 */
final class MatchRules {

    /** @param priceAmount pesos per unit; @param pricePercent percent of the PO price; @param totalAmount stated total vs lines */
    record Tolerance(BigDecimal priceAmount, BigDecimal pricePercent, BigDecimal totalAmount) {
        static final Tolerance NONE = new Tolerance(null, null, null);

        boolean priceWithin(BigDecimal poPrice, BigDecimal difference) {
            if (priceAmount == null && pricePercent == null) {
                return difference.signum() == 0;
            }
            var d = difference.abs();
            return (priceAmount == null || d.compareTo(priceAmount) <= 0)
                    && (pricePercent == null || d.multiply(BigDecimal.valueOf(100)).compareTo(poPrice.multiply(pricePercent)) <= 0);
        }

        boolean totalWithin(BigDecimal difference) {
            return difference.abs().compareTo(totalAmount == null ? BigDecimal.ZERO : totalAmount) <= 0;
        }
    }

    /** An accepted receipt with what is still to invoice. */
    record Open(long iarLineId, String iarNo, String drNo, java.util.UUID orgUnitId, BigDecimal quantity, BigDecimal amount, BigDecimal unitCost) {
    }

    record Allocation(long iarLineId, String iarNo, String drNo, java.util.UUID orgUnitId, BigDecimal quantity, BigDecimal amount) {
    }

    record Exception(Integer lineNo, String code, String message) {
    }

    record LineResult(List<Allocation> allocations, BigDecimal receiptAmount, BigDecimal amount, BigDecimal variance, List<Exception> exceptions) {
    }

    private MatchRules() {
    }

    static LineResult line(int lineNo, BigDecimal quantity, BigDecimal unitPrice, BigDecimal poPrice, List<Open> open, Tolerance tolerance) {
        var exceptions = new ArrayList<Exception>();
        var available = open.stream().map(Open::quantity).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (quantity.compareTo(available) > 0) {
            exceptions.add(new Exception(lineNo, "QTY_NOT_RECEIVED", "Line " + lineNo + ": " + plain(quantity) + " invoiced but "
                    + plain(available) + " accepted and not yet invoiced"));
        }
        var allocations = new ArrayList<Allocation>();
        var left = quantity;
        var received = BigDecimal.ZERO;
        for (var o : open) {
            if (left.signum() <= 0) {
                break;
            }
            var take = left.min(o.quantity());
            var value = take.compareTo(o.quantity()) == 0 ? o.amount() : cents(take.multiply(o.unitCost()));
            allocations.add(new Allocation(o.iarLineId(), o.iarNo(), o.drNo(), o.orgUnitId(), take, value));
            received = received.add(value);
            left = left.subtract(take);
        }
        var difference = unitPrice.subtract(poPrice);
        if (!tolerance.priceWithin(poPrice, difference)) {
            exceptions.add(new Exception(lineNo, "PRICE_VARIANCE", "Line " + lineNo + ": invoiced at " + plain(unitPrice) + ", PO price "
                    + plain(poPrice)));
        }
        // at the PO price the line pays exactly what was received; otherwise quantity × invoiced price
        var amount = difference.signum() == 0 && left.signum() == 0 ? received : cents(quantity.multiply(unitPrice));
        return new LineResult(allocations, received, amount, amount.subtract(received), exceptions);
    }

    /** The invoice's own total against its lines. */
    static List<Exception> total(BigDecimal stated, BigDecimal lines, Tolerance tolerance) {
        var difference = stated.subtract(lines);
        return tolerance.totalWithin(difference) ? List.of()
                : List.of(new Exception(null, "TOTAL_MISMATCH", "The invoice states " + plain(stated) + " but its lines come to " + plain(lines)));
    }

    static Tolerance parse(String json, ObjectMapper mapper) {
        Tolerance t;
        try {
            t = mapper.readValue(json, Tolerance.class);
        } catch (java.lang.Exception e) {
            throw new IllegalArgumentException("Give {\"priceAmount\": …, \"pricePercent\": …, \"totalAmount\": …} (each optional)");
        }
        for (var v : new BigDecimal[] {t.priceAmount(), t.pricePercent(), t.totalAmount()}) {
            if (v != null && v.signum() < 0) {
                throw new IllegalArgumentException("Tolerances cannot be negative");
            }
        }
        if (t.pricePercent() != null && t.pricePercent().compareTo(BigDecimal.valueOf(100)) > 0) {
            throw new IllegalArgumentException("pricePercent is a percentage (0 to 100)");
        }
        return t;
    }

    static BigDecimal cents(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }
}
