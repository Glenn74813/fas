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
        try {
            return inScope(UUID.fromString(ownerRef), AgentService.READ);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** Whether the user holds {@code permission} at the request's office for every fund on it (Inc 165). */
    private boolean inScope(UUID id, String permission) {
        var scope = access.scopeOf(permission);
        if (scope.isEmpty() || scope.everything()) {
            return scope.everything();
        }
        var unit = jdbc.sql("SELECT org_unit_id FROM ar.writeoff_request WHERE public_id = :id").param("id", id).query(Long.class).optional();
        if (unit.isEmpty()) {
            return false;
        }
        var funds = jdbc.sql("""
                SELECT DISTINCT l.fund_code FROM ar.writeoff_request_line l JOIN ar.writeoff_request r ON r.id = l.request_id
                WHERE r.public_id = :id""").param("id", id).query(String.class).list();
        return ArScopes.allowsAll(scope, unit.get(), funds);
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
                && inScope(id, WriteOffService.REQUEST);
    }
}
