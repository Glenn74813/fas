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
        try {
            return inScope(UUID.fromString(ownerRef), "ar:agent:read");
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** Whether the user holds {@code permission} for the cash advance's office and fund (Inc 165). */
    private boolean inScope(UUID id, String permission) {
        var scope = access.scopeOf(permission);
        if (scope.isEmpty() || scope.everything()) {
            return scope.everything();
        }
        return jdbc.sql("""
                SELECT c.org_unit_id, c.fund_code FROM ar.liquidation l JOIN ar.cash_advance c ON c.id = l.cash_advance_id WHERE l.public_id = :id""")
                .param("id", id).query((rs, n) -> scope.allows(rs.getLong(1), rs.getString(2))).optional().orElse(false);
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
        return inScope(id, "ar:employee:manage");
    }
}
