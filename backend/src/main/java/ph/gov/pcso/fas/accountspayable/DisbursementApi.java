package ph.gov.pcso.fas.accountspayable;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Approved disbursement vouchers for check payment (published API of accounts payable). */
public interface DisbursementApi {

    /**
     * @param payableAccount the AP control account credited when the voucher was approved; a check debits it
     * @param supplierCode   subledger reference for the AP control account
     * @param currency       the voucher's foreign currency, null for pesos (TOR 1.14); {@code foreignNet} is then what the
     *                       supplier is owed in that currency, booked at {@code fxRate}
     */
    record Payable(long id, UUID publicId, String dvNo, String fundCode, long orgUnitId, String payeeName, String supplierCode,
            BigDecimal netAmount, String status, String payableAccount, LocalDate dvDate, String particulars, BigDecimal grossAmount,
            BigDecimal taxAmount, java.time.Instant approvedAt, String paymentMethod, String paymentRef, Long approvedBy, UUID journalId,
            String currency, BigDecimal foreignNet, BigDecimal fxRate) {
        public boolean payable() {
            return "APPROVED".equals(status);
        }

        public boolean foreign() {
            return currency != null;
        }
    }

    Optional<Payable> find(UUID dvId);

    Optional<Payable> findById(long id);

    /** Approved vouchers not yet paid, oldest first; {@code fundCode} null for all funds (TOR 15.1: cash requirement). */
    List<Payable> approvedUnpaid(String fundCode);

    /**
     * Marks an approved voucher as being paid by {@code method} (CHECK or CASH) under {@code ref}, in the caller's
     * transaction. Refused while another payment of it is in progress, so a voucher is never paid twice.
     */
    void claimPayment(UUID dvId, String method, String ref);

    /** Withdraws the payment {@code ref} (e.g. its check was cancelled); the voucher can then be paid again. */
    void releasePayment(UUID dvId, String ref);

    /** The check was released: the voucher is paid and its budget moves from actual to disbursed (G §6). */
    void released(UUID dvId, LocalDate date, String checkRef);

    /**
     * Increment 110 (TOR 15.10): the released check {@code ref} that paid the voucher was voided, returned uncashed. The
     * voucher goes back to awaiting payment and its budget from disbursed back to actual, in the caller's transaction.
     */
    void paymentVoided(UUID dvId, LocalDate date, String ref, String reason);

    record NewBilling(String invoiceNo, LocalDate invoiceDate, BigDecimal amount, String description) {
    }

    record NewCharge(String accountCode, String description, BigDecimal amount) {
    }

    /**
     * Prepares and submits a voucher in one step for another module's document (e.g. a petty cash replenishment);
     * the current user is the preparer. Same validation, numbering, tax and budget checks as a voucher entered on the
     * page. Returns the voucher's ID.
     */
    UUID submitNew(String fundCode, UUID orgUnitId, UUID supplierId, LocalDate date, String particulars, List<NewBilling> billings,
            List<NewCharge> charges, String budgetAcknowledgement);

    /** Published when a voucher is paid (its check released). */
    record VoucherPaid(UUID dvId, String dvNo) {
    }

    /** Published when a voucher will not be paid: rejected, or cancelled after approval. */
    record VoucherWithdrawn(UUID dvId, String dvNo) {
    }
}
