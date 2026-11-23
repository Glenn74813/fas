package ph.gov.pcso.fas.audit.internal;

import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import ph.gov.pcso.fas.shared.integrity.IntegrityCheck;

/** The audit trail's hash chain as a recovery check (MP 19-07): after a restore, no entry is missing or altered. */
@Configuration(proxyBeanMethods = false)
class AuditChecks {

    @Bean
    IntegrityCheck auditChainIntact(AuditVerifier verifier) {
        return IntegrityCheck.of("AUDIT_CHAIN", "Audit", "The audit trail's hash chain is unbroken: no entry is missing or altered",
                "Stop and report to the security administrator and COA: restore the audit trail from the last backup whose chain verifies.", () -> {
                    var r = verifier.verify();
                    return r.intact() ? List.of() : List.of("entry #" + r.firstBrokenSeq() + ": " + r.problem());
                });
    }
}
