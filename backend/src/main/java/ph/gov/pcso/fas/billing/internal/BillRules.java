package ph.gov.pcso.fas.billing.internal;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The arithmetic of billing, pure:
 * <ul>
 * <li><b>Taxes</b> (TOR 26.2.4) from PCSO's {@code bill.tax-rates} table: a line's net is quantity × price less its
 * discount; an exclusive tax is added to it, an inclusive one is taken out of it. Rounded to centavos per line.</li>
 * <li><b>Payment application</b> (TOR 26.1.1, 26.1.2): a payment settles the open charges of the bills chosen in the
 * order of the priority (e.g. penalties, then interest, then principal), and within a component the earliest due
 * first.</li>
 * </ul>
 */
final class BillRules {

    static final Set<String> COMPONENTS = Set.of("PRINCIPAL", "INTEREST", "PENALTY");

    record Tax(String code, String name, BigDecimal rate, boolean inclusive) {
    }

    record LineAmounts(BigDecimal net, BigDecimal tax, BigDecimal total) {
    }

    private BillRules() {
    }

    static List<Tax> parseTaxes(String json, ObjectMapper mapper) {
        List<Tax> taxes;
        try {
            taxes = mapper.readValue(json, new TypeReference<List<Tax>>() {
            });
        } catch (Exception e) {
            throw new IllegalArgumentException("Give a JSON list of {\"code\": …, \"name\": …, \"rate\": 0.12, \"inclusive\": false}");
        }
        var codes = new HashSet<String>();
        for (var t : taxes) {
            if (t.code() == null || !t.code().matches("^[A-Z][A-Z0-9_]{0,29}$") || t.name() == null || t.name().isBlank()) {
                throw new IllegalArgumentException("Each tax needs an upper-case code of up to 30 characters and a name");
            }
            if (t.rate() == null || t.rate().signum() < 0 || t.rate().compareTo(BigDecimal.ONE) >= 0) {
                throw new IllegalArgumentException(t.code() + ": the rate is a fraction from 0 to under 1 (e.g. 0.12)");
            }
            if (!codes.add(t.code())) {
                throw new IllegalArgumentException(t.code() + " is listed twice");
            }
        }
        return taxes;
    }

    /** @param tax null when the line carries no tax */
    static LineAmounts amounts(BigDecimal quantity, BigDecimal unitPrice, BigDecimal discount, Tax tax) {
        var gross = cents(quantity.multiply(unitPrice));
        var d = discount == null ? BigDecimal.ZERO : discount;
        if (d.compareTo(gross) > 0) {
            throw new IllegalArgumentException("The discount is more than the line's amount");
        }
        var amount = gross.subtract(d);
        if (tax == null || tax.rate().signum() == 0) {
            return new LineAmounts(amount, BigDecimal.ZERO.setScale(2), amount);
        }
        if (tax.inclusive()) {
            var t = cents(amount.multiply(tax.rate()).divide(BigDecimal.ONE.add(tax.rate()), 10, RoundingMode.HALF_UP));
            return new LineAmounts(amount.subtract(t), t, amount);
        }
        var t = cents(amount.multiply(tax.rate()));
        return new LineAmounts(amount, t, amount.add(t));
    }

    /** An open charge: what is left to pay of a bill line. */
    record Open(long lineId, long billId, String billNo, String component, LocalDate dueDate, int lineNo, BigDecimal open) {
    }

    record Applied(long lineId, long billId, BigDecimal amount) {
    }

    record Application(List<Applied> applied, BigDecimal unapplied) {
    }

    static Application apply(BigDecimal amount, List<Open> open, List<String> priority) {
        if (priority.size() != COMPONENTS.size() || !new HashSet<>(priority).equals(COMPONENTS)) {
            throw new IllegalArgumentException("The priority must list PRINCIPAL, INTEREST and PENALTY once each");
        }
        var order = new ArrayList<>(open);
        order.sort(Comparator.comparingInt((Open o) -> priority.indexOf(o.component())).thenComparing(Open::dueDate).thenComparing(Open::billNo)
                .thenComparingInt(Open::lineNo));
        var left = amount;
        var out = new ArrayList<Applied>();
        for (var o : order) {
            if (left.signum() <= 0) {
                break;
            }
            var take = left.min(o.open());
            if (take.signum() > 0) {
                out.add(new Applied(o.lineId(), o.billId(), take));
                left = left.subtract(take);
            }
        }
        return new Application(out, left);
    }

    static List<String> parsePriority(String json, ObjectMapper mapper) {
        try {
            var p = mapper.readValue(json, new TypeReference<List<String>>() {
            });
            apply(BigDecimal.ZERO, List.of(), p);
            return p;
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("Give a JSON list such as [\"PENALTY\", \"INTEREST\", \"PRINCIPAL\"]");
        }
    }

    static BigDecimal cents(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }
}
