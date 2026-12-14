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

    /**
     * Branch-scoped access (Inc 164): an SQL condition keeping the rows whose bank account (the column
     * {@code bankAccountIdColumn}, e.g. {@code "c.bank_account_id"}) belongs to the user's offices and fund. A bank
     * account always has an office and a fund, so every check, deposit, statement and reconciliation is placed by its
     * account. "1 = 1" for head office, "1 = 0" for no grant. Add {@link ph.gov.pcso.fas.shared.security.OfficeFilter#params()}
     * to the query's parameters; {@code prefix} keeps its parameter names apart from others in the same query.
     */
    static ph.gov.pcso.fas.shared.security.OfficeFilter inScope(ph.gov.pcso.fas.shared.security.DataScope scope, String bankAccountIdColumn,
            String prefix) {
        if (scope.everything() || scope.isEmpty()) {
            return ph.gov.pcso.fas.shared.security.OfficeFilter.of(scope, "x", "x", prefix);
        }
        var f = ph.gov.pcso.fas.shared.security.OfficeFilter.of(scope, prefix + "ba.org_unit_id", prefix + "ba.fund_code", prefix);
        return new ph.gov.pcso.fas.shared.security.OfficeFilter("EXISTS (SELECT 1 FROM cash.bank_account " + prefix + "ba WHERE " + prefix
                + "ba.id = " + bankAccountIdColumn + " AND (" + f.sql() + "))", f.params());
    }
}
