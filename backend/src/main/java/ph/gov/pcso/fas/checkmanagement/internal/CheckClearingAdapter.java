package ph.gov.pcso.fas.checkmanagement.internal;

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
import ph.gov.pcso.fas.checkmanagement.CheckClearing;
import ph.gov.pcso.fas.shared.error.Errors;

@Component
class CheckClearingAdapter implements CheckClearing {

    private final CheckRepository checks;
    private final AuditTrail audit;

    CheckClearingAdapter(CheckRepository checks, AuditTrail audit) {
        this.checks = checks;
        this.audit = audit;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Outstanding> outstanding(long bankAccountId, LocalDate asOf) {
        return checks.outstanding(bankAccountId, asOf).stream().map(c -> new Outstanding(c.getPublicId(), c.getCheckNo(),
                c.getCheckDate(), c.getPayeeName(), c.getAmount(), c.getStatus().name())).toList();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<UUID> clear(long bankAccountId, String checkNo, BigDecimal amount, LocalDate clearedOn, UUID lineId) {
        if (checkNo == null || checkNo.isBlank()) {
            return Optional.empty();
        }
        var digits = checkNo.trim().replaceFirst("^0+", "");
        // Banks often drop leading zeros; compare numerically.
        var match = checks.outstanding(bankAccountId, clearedOn).stream()
                .filter(c -> c.getCheckNo().replaceFirst("^0+", "").equals(digits) && c.getAmount().compareTo(amount) == 0).findFirst();
        if (match.isEmpty()) {
            return Optional.empty();
        }
        var c = checks.lockByPublicId(match.get().getPublicId()).orElseThrow();
        c.cleared(clearedOn, lineId);
        audit.record(AuditEntry.of("checkmanagement", "checks", "CHECK_CLEARED").object("Check", c.getCheckNo())
                .transactionRef(lineId.toString()).build());
        return Optional.of(c.getPublicId());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void clearById(UUID checkId, long bankAccountId, BigDecimal amount, LocalDate clearedOn, UUID lineId) {
        var c = checks.lockByPublicId(checkId).orElseThrow(() -> new Errors.NotFound("Check"));
        if (c.getBankAccountId() != bankAccountId || c.getAmount().compareTo(amount) != 0) {
            throw new Errors.RuleViolation("MATCH_MISMATCH", "Check " + c.getCheckNo() + " is " + c.getAmount().toPlainString()
                    + " on another bank account or for another amount");
        }
        c.cleared(clearedOn, lineId);
        audit.record(AuditEntry.of("checkmanagement", "checks", "CHECK_CLEARED").object("Check", c.getCheckNo())
                .transactionRef(lineId.toString()).reason("manual match").build());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<String> unclear(UUID lineId) {
        return checks.findByClearedLine(lineId).map(found -> {
            var c = checks.lockByPublicId(found.getPublicId()).orElseThrow();
            c.uncleared();
            audit.record(AuditEntry.of("checkmanagement", "checks", "CHECK_UNCLEARED").object("Check", c.getCheckNo())
                    .transactionRef(lineId.toString()).reason("statement line unmatched").build());
            return c.getCheckNo();
        });
    }
}
