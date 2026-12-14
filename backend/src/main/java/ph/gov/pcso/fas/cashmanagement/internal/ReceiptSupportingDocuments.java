package ph.gov.pcso.fas.cashmanagement.internal;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.documents.SupportingDocumentPolicy;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;

/** Supporting documents of a official receipt (PD 1445 s.4(6)): seen by holders of cash:report:read, added by holders of cash:receipt:issue. */
@Component
class ReceiptSupportingDocuments implements SupportingDocumentPolicy {

    static final String OWNER = "OFFICIAL_RECEIPT";

    private final AccessGuard access;
    private final JdbcClient jdbc;

    ReceiptSupportingDocuments(AccessGuard access, JdbcClient jdbc) {
        this.access = access;
        this.jdbc = jdbc;
    }

    @Override
    public String ownerType() {
        return OWNER;
    }

    @Override
    public String ownerName() {
        return "Official receipt";
    }

    /** The receipt's office and fund, which the checks go by (Inc 164). */
    private AccessGuard.Scope office(String ownerRef) {
        UUID id;
        try {
            id = UUID.fromString(ownerRef);
        } catch (IllegalArgumentException e) {
            throw new Errors.NotFound("Official receipt");
        }
        return jdbc.sql("SELECT org_unit_id, fund_code FROM cash.receipt WHERE public_id = :id").param("id", id)
                .query((rs, n) -> AccessGuard.Scope.of(rs.getLong(1), rs.getString(2))).optional()
                .orElseThrow(() -> new Errors.NotFound("Official receipt"));
    }

    @Override
    public boolean canRead(String ownerRef) {
        return access.can("cash:report:read", office(ownerRef));
    }

    @Override
    public boolean canAttach(String ownerRef) {
        return access.can("cash:receipt:issue", office(ownerRef));
    }
}
