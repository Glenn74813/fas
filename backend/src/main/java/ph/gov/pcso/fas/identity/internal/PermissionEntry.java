package ph.gov.pcso.fas.identity.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** A permission code (read-only reference data seeded by each module's migrations). */
@Entity
@Table(name = "permission", schema = "iam")
class PermissionEntry {

    @Id
    @Column(name = "code", length = 100)
    private String code;

    @Column(name = "module", nullable = false, length = 40)
    private String module;

    @Column(name = "description", nullable = false, length = 400)
    private String description;

    protected PermissionEntry() {
    }

    String getCode() {
        return code;
    }

    String getModule() {
        return module;
    }

    String getDescription() {
        return description;
    }
}
