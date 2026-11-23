package ph.gov.pcso.fas.imports.internal;

import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.documents.AttachmentAccessPolicy;
import ph.gov.pcso.fas.shared.security.AccessGuard;

/**
 * Who may download an uploaded import file: holders of {@value ImportService#READ_ALL}. Kept apart from
 * {@link ImportService} because the attachment service needs every policy at construction time.
 */
@Component
class ImportAttachmentPolicy implements AttachmentAccessPolicy {

    private final AccessGuard access;

    ImportAttachmentPolicy(AccessGuard access) {
        this.access = access;
    }

    @Override
    public String ownerType() {
        return ImportService.OWNER;
    }

    @Override
    public boolean canRead(String ownerRef) {
        return access.can(ImportService.READ_ALL, AccessGuard.Scope.ANY);
    }
}
