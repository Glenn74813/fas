package ph.gov.pcso.fas.cashmanagement;

import java.util.Optional;
import java.util.UUID;

/** Bank accounts for check disbursement and bank reconciliation (published API of cash management). */
public interface BankAccountDirectory {

    /**
     * {@code accountNumber} is for bank files only (e.g. Positive Pay), never for display. {@code currency} is the
     * account's currency: PHP, or a foreign currency for a foreign-currency deposit account (TOR 1.14).
     */
    record BankAccountRef(long id, UUID publicId, String code, String bankName, String accountName, String accountNumber,
            String fundCode, long orgUnitId, String glAccountCode, boolean active, String currency) {

        public boolean foreign() {
            return currency != null && !"PHP".equals(currency);
        }
    }

    Optional<BankAccountRef> find(UUID id);

    Optional<BankAccountRef> findByCode(String code);

    Optional<BankAccountRef> findById(long id);

    /** Every bank account, open or closed, by code. */
    java.util.List<BankAccountRef> all();
}
