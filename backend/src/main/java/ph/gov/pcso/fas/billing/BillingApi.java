package ph.gov.pcso.fas.billing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Billing statements for other modules' transactions (published API of billing, TOR 26.2.1.1): a module that charges
 * a customer asks for a finalized e-bill, which is numbered, posted (receivable, revenue, output tax) and reported to
 * BIR EIS like one prepared on the billing page.
 */
public interface BillingApi {

    /**
     * @param revenueCode subtype of the {@code BILLING/REVENUE} posting rule
     * @param component   PRINCIPAL, INTEREST or PENALTY (how payments are applied to it)
     * @param taxCode     a code of the approved {@code bill.tax-rates}, or null
     */
    record Line(String description, String revenueCode, String component, BigDecimal quantity, BigDecimal unitPrice, BigDecimal discount, String taxCode,
            boolean shipping) {
    }

    /** @param sourceRef unique within {@code sourceModule}: asking twice returns the same bill */
    record BillRequest(String sourceModule, String sourceRef, String customerNo, String fundCode, UUID orgUnitId, LocalDate billDate, LocalDate dueDate,
            String particulars, List<Line> lines) {
    }

    /** Drafts and finalizes the bill in the caller's transaction; returns its ID. */
    UUID issue(BillRequest request);
}
