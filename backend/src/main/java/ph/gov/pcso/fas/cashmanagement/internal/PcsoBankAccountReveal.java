package ph.gov.pcso.fas.cashmanagement.internal;

import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.SecurityEvents;

/**
 * Reveals the full number of a PCSO bank account (MP-16.2-03, MP-16.2-05; TOR 27.6.16): {@code cash:bank:unmask},
 * audited; an attempt without the right is audited, refused and alerts the security administrators.
 */
@Service
class PcsoBankAccountReveal {

    static final String UNMASK = "cash:bank:unmask";

    private final BankAccountRepository accounts;
    private final AccessGuard access;
    private final AuditTrail audit;
    private final SecurityEvents security;

    PcsoBankAccountReveal(BankAccountRepository accounts, AccessGuard access, AuditTrail audit, SecurityEvents security) {
        this.accounts = accounts;
        this.access = access;
        this.audit = audit;
        this.security = security;
    }

    record Revealed(UUID id, String accountNumber) {
    }

    @Transactional
    public Revealed reveal(UUID id) {
        access.requireAny(BankAccountService.READ);
        if (access.scopeOf(UNMASK).isEmpty()) {
            security.signal(SecurityEvents.Kind.UNMASK_DENIED, "PCSO bank account " + id);
            throw new Errors.Forbidden(UNMASK);
        }
        var account = accounts.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Bank account"));
        access.requireRecord(BankAccountService.READ, account.getOrgUnitId(), account.getFundCode(), "Bank account");
        // unmasking is allowed for the accounts of the user's offices and fund (Inc 164)
        if (!access.can(UNMASK, AccessGuard.Scope.of(account.getOrgUnitId(), account.getFundCode()))) {
            security.signal(SecurityEvents.Kind.UNMASK_DENIED, "PCSO bank account " + id);
            throw new Errors.Forbidden(UNMASK);
        }
        audit.record(AuditEntry.of("cashmanagement", "bank-account", "BANK_ACCOUNT_REVEALED").object("BankAccount", id)
                .transactionRef(account.getCode()).severity(AuditEntry.Severity.HIGH).build());
        return new Revealed(id, account.getAccountNumber());
    }
}

@RestController
@RequestMapping("/api/v1/cash")
class PcsoBankAccountRevealController {

    private final PcsoBankAccountReveal reveal;

    PcsoBankAccountRevealController(PcsoBankAccountReveal reveal) {
        this.reveal = reveal;
    }

    @PostMapping("/bank-accounts/{id}/reveal")
    public PcsoBankAccountReveal.Revealed reveal(@PathVariable UUID id) {
        return reveal.reveal(id);
    }
}
