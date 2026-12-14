package ph.gov.pcso.fas.suppliers.internal;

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
 * Reveals a supplier's full bank account number (MP-16.2-03, MP-16.2-05; TOR 27.6.16). Numbers are masked in every
 * view; revealing one needs {@code sup:bank:unmask} and is audited. An attempt without the right is audited, refused and
 * alerts the security administrators.
 */
@Service
class SupplierBankAccountReveal {

    static final String UNMASK = "sup:bank:unmask";

    private final SupplierRepository suppliers;
    private final SupplierBankAccountRepository banks;
    private final AccessGuard access;
    private final AuditTrail audit;
    private final SecurityEvents security;

    SupplierBankAccountReveal(SupplierRepository suppliers, SupplierBankAccountRepository banks, AccessGuard access, AuditTrail audit, SecurityEvents security) {
        this.suppliers = suppliers;
        this.banks = banks;
        this.access = access;
        this.audit = audit;
        this.security = security;
    }

    record Revealed(UUID id, String accountNumber) {
    }

    @Transactional
    public Revealed reveal(String code, UUID bankAccountId) {
        access.requireAny(SupplierService.READ);
        if (!access.can(UNMASK, AccessGuard.Scope.ANY)) {
            security.signal(SecurityEvents.Kind.UNMASK_DENIED, "Supplier " + code + " bank account " + bankAccountId);
            throw new Errors.Forbidden(UNMASK);
        }
        var supplier = suppliers.findByCode(code).orElseThrow(() -> new Errors.NotFound("Supplier " + code));
        var bank = banks.findByPublicId(bankAccountId).filter(b -> b.getSupplierId() == supplier.getId())
                .orElseThrow(() -> new Errors.NotFound("Bank account"));
        audit.record(AuditEntry.of("suppliers", "bank-account", "BANK_ACCOUNT_REVEALED").object("SupplierBankAccount", bankAccountId)
                .transactionRef(code).severity(AuditEntry.Severity.HIGH).build());
        return new Revealed(bankAccountId, bank.getAccountNumber());
    }
}

@RestController
@RequestMapping("/api/v1/suppliers")
class SupplierBankAccountRevealController {

    private final SupplierBankAccountReveal reveal;

    SupplierBankAccountRevealController(SupplierBankAccountReveal reveal) {
        this.reveal = reveal;
    }

    @PostMapping("/{code}/bank-accounts/{id}/reveal")
    public SupplierBankAccountReveal.Revealed reveal(@PathVariable String code, @PathVariable UUID id) {
        return reveal.reveal(code, id);
    }
}
