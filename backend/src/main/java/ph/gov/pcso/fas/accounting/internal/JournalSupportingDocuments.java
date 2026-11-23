package ph.gov.pcso.fas.accounting.internal;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.documents.SupportingDocumentPolicy;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;

/** Supporting documents of a journal entry voucher (PD 1445 s.4(6)): seen by holders of acct:journal:read, added by holders of acct:journal:create. */
@Component
class JournalSupportingDocuments implements SupportingDocumentPolicy {

    static final String OWNER = "JOURNAL";

    private final AccessGuard access;
    private final JdbcClient jdbc;

    JournalSupportingDocuments(AccessGuard access, JdbcClient jdbc) {
        this.access = access;
        this.jdbc = jdbc;
    }

    @Override
    public String ownerType() {
        return OWNER;
    }

    @Override
    public String ownerName() {
        return "Journal entry voucher";
    }

    @Override
    public boolean canRead(String ownerRef) {
        return access.can("acct:journal:read", AccessGuard.Scope.ANY);
    }

    @Override
    public boolean canAttach(String ownerRef) {
        UUID id;
        try {
            id = UUID.fromString(ownerRef);
        } catch (IllegalArgumentException e) {
            throw new Errors.NotFound("Journal entry voucher");
        }
        if (jdbc.sql("SELECT COUNT(*) FROM acct.journal WHERE public_id = :id").param("id", id).query(Integer.class).single() == 0) {
            throw new Errors.NotFound("Journal entry voucher");
        }
        return access.can("acct:journal:create", AccessGuard.Scope.ANY);
    }
}
