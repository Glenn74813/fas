package ph.gov.pcso.fas.cashmanagement;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * What cash management moved into and out of a bank account (published API), for the Checks and Advices to Debit Account
 * Disbursements Record (GAM App. 34, TOR 10.1.14(14)): collections deposited, and approved transfers in and out.
 */
public interface BankMovements {

    /** {@code kind}: DEPOSIT (collections deposited), TRANSFER_IN or TRANSFER_OUT (approved fund transfers). Amounts are positive. */
    record Movement(LocalDate date, String kind, String reference, String particulars, BigDecimal amount) {
    }

    /** The account's deposits and posted transfers dated from {@code from} to {@code to}, in date order. */
    List<Movement> movements(long bankAccountId, LocalDate from, LocalDate to);
}
