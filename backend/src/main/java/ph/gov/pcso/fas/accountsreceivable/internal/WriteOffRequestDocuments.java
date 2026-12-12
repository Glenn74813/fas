package ph.gov.pcso.fas.accountsreceivable.internal;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.documents.SupportingDocumentPolicy;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;

/**
 * Supporting documents of a write-off request (the documents each ground needs under the write-off policy): seen by
 * holders of ar:agent:read, added by holders of ar:writeoff:request while the request is not yet decided.
 */
@Component
class WriteOffRequestDocuments implements SupportingDocumentPolicy {

    static final String OWNER = "AR_WRITE_OFF_REQUEST";

    private final AccessGuard access;
    private final JdbcClient jdbc;

    WriteOffRequestDocuments(AccessGuard access, JdbcClient jdbc) {
        this.access = access;
        this.jdbc = jdbc;
    }

    @Override
    public String ownerType() {
        return OWNER;
    }

    @Override
    public String ownerName() {
        return "Write-off request";
    }

    @Override
    public boolean canRead(String ownerRef) {
        return access.can(AgentService.READ, AccessGuard.Scope.ANY);
    }

    @Override
    public boolean canAttach(String ownerRef) {
        UUID id;
        try {
            id = UUID.fromString(ownerRef);
        } catch (IllegalArgumentException e) {
            throw new Errors.NotFound("Write-off request");
        }
        var status = jdbc.sql("SELECT status FROM ar.writeoff_request WHERE public_id = :id").param("id", id).query(String.class).optional()
                .orElseThrow(() -> new Errors.NotFound("Write-off request"));
        return ("DRAFT".equals(status) || "PENDING".equals(status) || "AWAITING_COA".equals(status))
                && access.can(WriteOffService.REQUEST, AccessGuard.Scope.ANY);
    }
}
