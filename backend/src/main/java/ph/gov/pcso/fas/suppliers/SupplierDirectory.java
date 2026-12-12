package ph.gov.pcso.fas.suppliers;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Supplier lookups for AP, procurement and property (published API of the suppliers module). */
public interface SupplierDirectory {

    /**
     * A supplier or claimant (TOR 12). {@code reconciliationAccount} is the record's own control account, else its
     * account group's default (TOR 12.9). {@code partyKind} is SUPPLIER or CLAIMANT; {@code maxVouchers} limits the
     * vouchers of a one-time payee (null: no limit).
     */
    record SupplierRef(long id, UUID publicId, String code, String name, String tin, String vatStatus,
            String supplierType, String status, String taxCategory, String reconciliationAccount, String address,
            String accountGroup, String partyKind, Integer maxVouchers) {

        public SupplierRef(long id, UUID publicId, String code, String name, String tin, String vatStatus, String supplierType, String status,
                String taxCategory, String reconciliationAccount, String address) {
            this(id, publicId, code, name, tin, vatStatus, supplierType, status, taxCategory, reconciliationAccount, address, null, "SUPPLIER", null);
        }

        /** ACTIVE: every transaction and payment is allowed. */
        public boolean active() {
            return "ACTIVE".equals(status);
        }

        /**
         * New documents (quotations, purchase orders, invoices, vouchers) are allowed for an ACTIVE supplier and for one
         * ON_HOLD; a BLOCKED or INACTIVE one takes no new transactions (TOR 12.1, 12.5).
         */
        public boolean canTransact() {
            return "ACTIVE".equals(status) || "ON_HOLD".equals(status);
        }

        /** Payments (checks, cash, ADA) are made only to an ACTIVE payee; ON_HOLD holds them (TOR 12.5). */
        public boolean payable() {
            return "ACTIVE".equals(status);
        }

        /** A claimant (prize winner, beneficiary or other non-supplier payee): never on a quotation or purchase order. */
        public boolean claimant() {
            return "CLAIMANT".equals(partyKind);
        }
    }

    /** A bank account approved for paying the supplier; the full number is for payment files only, never display. */
    record PaymentAccount(UUID id, String bankName, String branch, String accountName, String accountNumber) {
    }

    Optional<SupplierRef> find(UUID supplierId);

    Optional<SupplierRef> findByCode(String code);

    Optional<SupplierRef> findById(long id);

    /**
     * The supplier as its details stood on {@code date} (TOR 12.8: changes apply prospectively): the name, TIN,
     * address, VAT status, tax category and account group of the version in force then, for documents and reports of
     * that date. Status is today's. Before the first version, the first version.
     */
    Optional<SupplierRef> findAsOf(long id, LocalDate date);

    /** As {@link #findAsOf(long, LocalDate)} by public ID. */
    default Optional<SupplierRef> findAsOf(UUID supplierId, LocalDate date) {
        return find(supplierId).flatMap(s -> findAsOf(s.id(), date));
    }

    List<PaymentAccount> paymentAccounts(UUID supplierId);

    /**
     * The payee's vouchers that are not rejected or cancelled, other than {@code exceptVoucherId}: a one-time payee's
     * group limits them ({@link SupplierRef#maxVouchers()}, TOR 12.4).
     */
    int liveVouchers(long supplierId, Long exceptVoucherId);
}
