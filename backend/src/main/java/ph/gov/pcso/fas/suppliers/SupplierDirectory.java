package ph.gov.pcso.fas.suppliers;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Supplier lookups for AP, procurement and property (published API of the suppliers module). */
public interface SupplierDirectory {

    record SupplierRef(long id, UUID publicId, String code, String name, String tin, String vatStatus,
            String supplierType, String status, String taxCategory, String reconciliationAccount, String address) {
        /** Only ACTIVE suppliers may receive new purchase orders, invoices or payments. */
        public boolean active() {
            return "ACTIVE".equals(status);
        }
    }

    /** A bank account approved for paying the supplier; the full number is for payment files only, never display. */
    record PaymentAccount(UUID id, String bankName, String branch, String accountName, String accountNumber) {
    }

    Optional<SupplierRef> find(UUID supplierId);

    Optional<SupplierRef> findByCode(String code);

    Optional<SupplierRef> findById(long id);

    List<PaymentAccount> paymentAccounts(UUID supplierId);
}
