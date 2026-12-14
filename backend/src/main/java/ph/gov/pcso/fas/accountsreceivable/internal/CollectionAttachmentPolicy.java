package ph.gov.pcso.fas.accountsreceivable.internal;

import java.util.UUID;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.documents.AttachmentAccessPolicy;
import ph.gov.pcso.fas.shared.security.AccessGuard;

/**
 * Who may download the supporting documents of collection activities: holders of {@value AgentService#READ} at the
 * debtor's office (Inc 165). Kept apart from {@link CollectionCaseService} because the attachment service needs every
 * policy at construction time.
 */
@Component
class CollectionAttachmentPolicy implements AttachmentAccessPolicy {

    private final AccessGuard access;
    private final CollectionActionRepository actions;
    private final CollectionCaseRepository cases;
    private final AgentRepository agents;
    private final EmployeeRepository employees;

    CollectionAttachmentPolicy(AccessGuard access, CollectionActionRepository actions, CollectionCaseRepository cases, AgentRepository agents,
            EmployeeRepository employees) {
        this.access = access;
        this.actions = actions;
        this.cases = cases;
        this.agents = agents;
        this.employees = employees;
    }

    @Override
    public String ownerType() {
        return CollectionCaseService.OWNER;
    }

    @Override
    public boolean canRead(String ownerRef) {
        var scope = access.scopeOf(AgentService.READ);
        if (scope.isEmpty() || scope.everything()) {
            return scope.everything();
        }
        UUID id;
        try {
            id = UUID.fromString(ownerRef);
        } catch (IllegalArgumentException | NullPointerException e) {
            return false;
        }
        return actions.findByPublicId(id).flatMap(a -> cases.findById(a.getCaseId())).map(c -> "AGENT".equals(c.getDebtorType())
                ? agents.findById(c.getDebtorId()).map(Agent::getBranchUnitId).orElse(null)
                : employees.findById(c.getDebtorId()).map(Employee::getOrgUnitId).orElse(null))
                .map(scope::allowsUnit).orElse(false);
    }
}
