package ph.gov.pcso.fas.workflow;

import java.math.BigDecimal;
import java.util.Set;
import java.util.UUID;

/**
 * Configurable approval routing for any document (TOR 1.17, 1.18, 2.1.17, 8.1; MP §15; C §5).
 *
 * <p>Modules start an instance for a document and learn the outcome through {@link WorkflowEvents.InstanceCompleted},
 * which is published synchronously inside the transaction of the final action. A listener that throws (for example
 * because a business rule no longer holds) rolls that action back.
 */
public interface WorkflowApi {

    /**
     * @param documentType workflow definition key, e.g. {@code IAM_ROLE_GRANT}
     * @param documentRef  the document's public ID; at most one running instance per document
     * @param summary      one line shown to approvers
     * @param amount       drives amount-based routing; null when not applicable
     * @param fundCode     drives fund-based routing and approver scope; null when not applicable
     * @param orgUnitId    approver scope (internal org unit ID); null = approvers need system-wide authority
     * @param excludedUserIds people who must not act on this document beyond the initiator (e.g. a grant's grantee)
     */
    record StartRequest(String documentType, String documentRef, String summary, BigDecimal amount, String currency,
            String fundCode, Long orgUnitId, Set<Long> excludedUserIds) {
    }

    /** Starts the active definition version for {@code documentType}; the caller is the initiator. */
    UUID start(StartRequest request);

    /** Withdraws a running instance. Only its initiator may do this; a reason is required. */
    void cancel(UUID instanceId, String reason);
}
