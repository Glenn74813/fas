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
        return access.can("ap:dv:read", AccessGuard.Scope.ANY);
    }

    @Override
    public boolean canAttach(String ownerRef) {
        UUID id;
        try {
            id = UUID.fromString(ownerRef);
        } catch (IllegalArgumentException e) {
            throw new Errors.NotFound("Supplier invoice");
        }
        if (jdbc.sql("SELECT COUNT(*) FROM ap.supplier_invoice WHERE public_id = :id").param("id", id).query(Integer.class).single() == 0) {
            throw new Errors.NotFound("Supplier invoice");
        }
        return access.can("ap:invoice:create", AccessGuard.Scope.ANY);
    }
}
