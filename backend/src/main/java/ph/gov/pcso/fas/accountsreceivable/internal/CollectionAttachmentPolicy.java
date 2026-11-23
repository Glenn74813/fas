package ph.gov.pcso.fas.accountsreceivable.internal;

import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.documents.AttachmentAccessPolicy;
import ph.gov.pcso.fas.shared.security.AccessGuard;

/**
 * Who may download the supporting documents of collection activities: holders of {@value AgentService#READ}. Kept apart
 * from {@link CollectionCaseService} because the attachment service needs every policy at construction time.
 */
@Component
class CollectionAttachmentPolicy implements AttachmentAccessPolicy {

    private final AccessGuard access;

    CollectionAttachmentPolicy(AccessGuard access) {
        this.access = access;
    }

    @Override
    public String ownerType() {
        return CollectionCaseService.OWNER;
    }

    @Override
    public boolean canRead(String ownerRef) {
        return access.can(AgentService.READ, AccessGuard.Scope.ANY);
    }
}
