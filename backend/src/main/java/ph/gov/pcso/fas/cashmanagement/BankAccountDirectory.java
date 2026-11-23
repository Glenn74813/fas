package ph.gov.pcso.fas.cashmanagement;

import java.util.Optional;
import java.util.UUID;

/** Bank accounts for check disbursement and bank reconciliation (published API of cash management). */
public interface BankAccountDirectory {

    /** {@code accountNumber} is for bank files only (e.g. Positive Pay), never for display. */
    record BankAccountRef(long id, UUID publicId, String code, String bankName, String accountName, String accountNumber,
            String fundCode, long orgUnitId, String glAccountCode, boolean active) {
    }

    Optional<BankAccountRef> find(UUID id);

    Optional<BankAccountRef> findByCode(String code);

    Optional<BankAccountRef> findById(long id);

    /** Every bank account, open or closed, by code. */
    java.util.List<BankAccountRef> all();
}
