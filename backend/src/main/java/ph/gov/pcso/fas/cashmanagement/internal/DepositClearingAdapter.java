package ph.gov.pcso.fas.cashmanagement.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.cashmanagement.DepositClearing;
import ph.gov.pcso.fas.shared.error.Errors;

@Component
class DepositClearingAdapter implements DepositClearing {

    private final DepositRepository deposits;
    private final AuditTrail audit;

    DepositClearingAdapter(DepositRepository deposits, AuditTrail audit) {
        this.deposits = deposits;
        this.audit = audit;
    }

    @Override
    @Transactional(readOnly = true)
    public List<InTransit> inTransit(long bankAccountId, LocalDate asOf) {
        return deposits.inTransit(bankAccountId, asOf).stream()
                .map(d -> new InTransit(d.getPublicId(), d.getDepositNo(), d.getDepositDate(), d.getTotalAmount())).toList();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<UUID> clear(long bankAccountId, BigDecimal amount, LocalDate creditedOn, UUID lineId) {
        var candidates = deposits.inTransit(bankAccountId, creditedOn).stream().filter(d -> d.getTotalAmount().compareTo(amount) == 0).toList();
        if (candidates.size() != 1) {
            return Optional.empty();
        }
        var d = deposits.lockByPublicId(candidates.get(0).getPublicId()).orElseThrow();
        d.cleared(creditedOn, lineId);
        audit.record(AuditEntry.of("cashmanagement", "deposits", "DEPOSIT_CLEARED").object("Deposit", d.getDepositNo())
                .transactionRef(lineId.toString()).build());
        return Optional.of(d.getPublicId());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void clearById(UUID depositId, long bankAccountId, BigDecimal amount, LocalDate creditedOn, UUID lineId) {
        var d = deposits.lockByPublicId(depositId).orElseThrow(() -> new Errors.NotFound("Deposit"));
        if (d.getBankAccountId() != bankAccountId || d.getTotalAmount().compareTo(amount) != 0) {
            throw new Errors.RuleViolation("MATCH_MISMATCH", "Deposit " + d.getDepositNo() + " is " + d.getTotalAmount().toPlainString()
                    + " on another bank account or for another amount");
        }
        d.cleared(creditedOn, lineId);
        audit.record(AuditEntry.of("cashmanagement", "deposits", "DEPOSIT_CLEARED").object("Deposit", d.getDepositNo())
                .transactionRef(lineId.toString()).reason("manual match").build());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<String> unclear(UUID lineId) {
        return deposits.findByClearedLine(lineId).map(found -> {
            var d = deposits.lockByPublicId(found.getPublicId()).orElseThrow();
            d.uncleared();
            audit.record(AuditEntry.of("cashmanagement", "deposits", "DEPOSIT_UNCLEARED").object("Deposit", d.getDepositNo())
                    .transactionRef(lineId.toString()).reason("statement line unmatched").build());
            return d.getDepositNo();
        });
    }
}
