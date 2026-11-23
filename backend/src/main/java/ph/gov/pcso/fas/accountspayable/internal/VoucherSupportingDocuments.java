package ph.gov.pcso.fas.accountspayable.internal;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.documents.SupportingDocumentPolicy;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;

/** Supporting documents of a disbursement voucher (PD 1445 s.4(6)): seen by holders of ap:dv:read, added by holders of ap:dv:create. */
@Component
class VoucherSupportingDocuments implements SupportingDocumentPolicy {

    static final String OWNER = "DISBURSEMENT_VOUCHER";

    private final AccessGuard access;
    private final JdbcClient jdbc;

    VoucherSupportingDocuments(AccessGuard access, JdbcClient jdbc) {
        this.access = access;
        this.jdbc = jdbc;
    }

    @Override
    public String ownerType() {
        return OWNER;
    }

    @Override
    public String ownerName() {
        return "Disbursement voucher";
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
            throw new Errors.NotFound("Disbursement voucher");
        }
        if (jdbc.sql("SELECT COUNT(*) FROM ap.disbursement_voucher WHERE public_id = :id").param("id", id).query(Integer.class).single() == 0) {
            throw new Errors.NotFound("Disbursement voucher");
        }
        return access.can("ap:dv:create", AccessGuard.Scope.ANY);
    }
}
