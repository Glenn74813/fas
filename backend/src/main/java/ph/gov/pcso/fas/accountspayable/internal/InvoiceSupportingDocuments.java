package ph.gov.pcso.fas.accountspayable.internal;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.documents.SupportingDocumentPolicy;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;

/** Supporting documents of a supplier invoice (PD 1445 s.4(6)): seen by holders of ap:dv:read, added by holders of ap:invoice:create. */
@Component
class InvoiceSupportingDocuments implements SupportingDocumentPolicy {

    static final String OWNER = "SUPPLIER_INVOICE";

    private final AccessGuard access;
    private final JdbcClient jdbc;

    InvoiceSupportingDocuments(AccessGuard access, JdbcClient jdbc) {
        this.access = access;
        this.jdbc = jdbc;
    }

    @Override
    public String ownerType() {
        return OWNER;
    }

    @Override
    public String ownerName() {
        return "Supplier invoice";
    }

    @Override
    public boolean canRead(String ownerRef) {
        try {
            var at = office(UUID.fromString(ownerRef));
            return at != null && access.scopeOf("ap:dv:read").allows((Long) at[0], (String) at[1]); // its office's readers (Inc 165)
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** The record's office and fund, or null when there is none. */
    private Object[] office(UUID id) {
        return jdbc.sql("SELECT org_unit_id, fund_code FROM ap.supplier_invoice WHERE public_id = :id").param("id", id)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2)}).optional().orElse(null);
    }

    @Override
    public boolean canAttach(String ownerRef) {
        UUID id;
        try {
            id = UUID.fromString(ownerRef);
        } catch (IllegalArgumentException e) {
            throw new Errors.NotFound("Supplier invoice");
        }
        var at = office(id);
        if (at == null) {
            throw new Errors.NotFound("Supplier invoice");
        }
        var scope = access.scopeOf("ap:invoice:create");
        if (!scope.isEmpty() && !scope.allows((Long) at[0], (String) at[1])) {
            throw access.outOfScope("ap:invoice:create", "Supplier invoice");
        }
        return !scope.isEmpty();
    }
}
