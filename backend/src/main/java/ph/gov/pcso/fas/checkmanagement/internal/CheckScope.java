package ph.gov.pcso.fas.checkmanagement.internal;

import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.cashmanagement.BankAccountDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.DataScope;
import ph.gov.pcso.fas.shared.security.OfficeFilter;

/**
 * Branch-scoped access to check records (Inc 164): a check, booklet, print run, outside payment or manual check request
 * belongs to the office and fund of its bank account.
 */
@Component
class CheckScope {

    private final AccessGuard access;
    private final BankAccountDirectory banks;

    CheckScope(AccessGuard access, BankAccountDirectory banks) {
        this.access = access;
        this.banks = banks;
    }

    /** 403 without the permission anywhere, 404 "{@code what} not found" when the bank account is outside the user's scope. */
    BankAccountDirectory.BankAccountRef requireRecord(String permission, long bankAccountId, String what) {
        var bank = banks.findById(bankAccountId).orElseThrow(() -> new Errors.NotFound(what));
        access.requireRecord(permission, bank.orgUnitId(), bank.fundCode(), what);
        return bank;
    }

    /**
     * The bank account a check is drawn on: its office and fund route the check's approvals (signing, cancellation, stale,
     * void) to approvers of that office (Inc 164), as the workflow places a task by the document's office and fund.
     */
    BankAccountDirectory.BankAccountRef placeOf(Check c) {
        return banks.findById(c.getBankAccountId()).orElseThrow();
    }

    BankAccountDirectory.BankAccountRef requireCheck(String permission, Check c) {
        return requireRecord(permission, c.getBankAccountId(), "Check");
    }

    /**
     * For actions either of two permissions allows (release or prepare): 403 holding neither anywhere, 404 when neither
     * covers the bank account's office and fund.
     */
    BankAccountDirectory.BankAccountRef requireEither(String permission, String other, long bankAccountId, String what) {
        requireAnyOf(permission, other);
        var bank = banks.findById(bankAccountId).orElseThrow(() -> new Errors.NotFound(what));
        var at = AccessGuard.Scope.of(bank.orgUnitId(), bank.fundCode());
        if (!access.can(permission, at) && !access.can(other, at)) {
            throw access.outOfScope(permission, what);
        }
        return bank;
    }

    /** Acting on a bank account with either permission: 403 unless one covers its office and fund. */
    void requireForEither(String permission, String other, BankAccountDirectory.BankAccountRef bank) {
        var at = AccessGuard.Scope.of(bank.orgUnitId(), bank.fundCode());
        if (!access.can(permission, at)) {
            access.require(other, at);
        }
    }

    /** 403 unless the user holds one of the permissions for some office. */
    void requireAnyOf(String permission, String other) {
        if (access.scopeOf(permission).isEmpty() && access.scopeOf(other).isEmpty()) {
            access.requireAny(other); // the audited 403
            throw new Errors.Forbidden(other);
        }
    }

    /** A bank account the user names (by public id) to read: 404 when unknown or outside the user's scope. */
    BankAccountDirectory.BankAccountRef bank(String permission, UUID bankAccountId) {
        access.requireAny(permission);
        var bank = banks.find(bankAccountId).orElseThrow(() -> new Errors.NotFound("Bank account"));
        access.requireRecord(permission, bank.orgUnitId(), bank.fundCode(), "Bank account");
        return bank;
    }

    /** Acting on (creating for) a bank account: 403 unless the user holds the permission for its office and fund. */
    void requireFor(String permission, BankAccountDirectory.BankAccountRef bank) {
        access.require(permission, AccessGuard.Scope.of(bank.orgUnitId(), bank.fundCode()));
    }

    boolean allows(DataScope scope, long bankAccountId) {
        return scope.everything() || banks.findById(bankAccountId).map(b -> scope.allows(b.orgUnitId(), b.fundCode())).orElse(false);
    }

    /** The bank accounts in scope, for JPA queries; null when every account is (head office). */
    Set<Long> bankIds(DataScope scope) {
        if (scope.everything()) {
            return null;
        }
        return banks.all().stream().filter(b -> scope.allows(b.orgUnitId(), b.fundCode())).map(BankAccountDirectory.BankAccountRef::id)
                .collect(Collectors.toUnmodifiableSet());
    }

    /** The SQL condition on a bank account id column ("1 = 1" for head office). */
    static OfficeFilter filter(DataScope scope, String bankAccountIdColumn, String prefix) {
        return BankAccountDirectory.inScope(scope, bankAccountIdColumn, prefix);
    }
}
