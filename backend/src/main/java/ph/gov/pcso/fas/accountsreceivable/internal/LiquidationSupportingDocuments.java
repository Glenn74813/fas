package ph.gov.pcso.fas.accountsreceivable.internal;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.documents.SupportingDocumentPolicy;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;

/** Supporting documents of a cash advance liquidation (PD 1445 s.4(6)): seen by holders of ar:agent:read, added by holders of ar:employee:manage. */
@Component
class LiquidationSupportingDocuments implements SupportingDocumentPolicy {

    static final String OWNER = "LIQUIDATION";

    private final AccessGuard access;
    private final JdbcClient jdbc;

    LiquidationSupportingDocuments(AccessGuard access, JdbcClient jdbc) {
        this.access = access;
        this.jdbc = jdbc;
    }

    @Override
    public String ownerType() {
        return OWNER;
    }

    @Override
    public String ownerName() {
        return "Liquidation";
    }

    @Override
    public boolean canRead(String ownerRef) {
        return access.can("ar:agent:read", AccessGuard.Scope.ANY);
    }

    @Override
    public boolean canAttach(String ownerRef) {
        UUID id;
        try {
            id = UUID.fromString(ownerRef);
        } catch (IllegalArgumentException e) {
            throw new Errors.NotFound("Liquidation");
        }
        if (jdbc.sql("SELECT COUNT(*) FROM ar.liquidation WHERE public_id = :id").param("id", id).query(Integer.class).single() == 0) {
            throw new Errors.NotFound("Liquidation");
        }
        return access.can("ar:employee:manage", AccessGuard.Scope.ANY);
    }
}
