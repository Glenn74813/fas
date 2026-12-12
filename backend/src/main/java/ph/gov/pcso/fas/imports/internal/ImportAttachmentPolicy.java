package ph.gov.pcso.fas.imports.internal;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.documents.AttachmentAccessPolicy;
import ph.gov.pcso.fas.imports.ImportType;
import ph.gov.pcso.fas.shared.security.AccessGuard;

/**
 * Who may download an uploaded import file (TOR 9.2: the original file stays downloadable from the upload history):
 * holders of {@value ImportService#READ_ALL}, and those who may upload that kind of file (the file's owner reference is
 * its upload type). Kept apart from {@link ImportService} because the attachment service needs every policy at
 * construction time; the upload types are looked up only when a download is asked for.
 */
@Component
class ImportAttachmentPolicy implements AttachmentAccessPolicy {

    private final AccessGuard access;
    private final ObjectProvider<ImportType> types;

    ImportAttachmentPolicy(AccessGuard access, ObjectProvider<ImportType> types) {
        this.access = access;
        this.types = types;
    }

    @Override
    public String ownerType() {
        return ImportService.OWNER;
    }

    @Override
    public boolean canRead(String ownerRef) {
        if (access.can(ImportService.READ_ALL, AccessGuard.Scope.ANY)) {
            return true;
        }
        return types.stream().anyMatch(t -> t.code().equals(ownerRef) && access.can(t.requiredPermission(), AccessGuard.Scope.ANY));
    }
}
