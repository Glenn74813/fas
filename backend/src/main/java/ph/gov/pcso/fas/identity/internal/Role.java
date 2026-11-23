package ph.gov.pcso.fas.identity.internal;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import java.util.HashSet;
import java.util.Set;
import ph.gov.pcso.fas.shared.persistence.BaseEntity;

/** A named set of permissions (F §2). Baseline roles are seeded by migration as templates for PCSO to adjust. */
@Entity
@Table(name = "role", schema = "iam")
class Role extends BaseEntity {

    @Column(name = "code", nullable = false, unique = true, length = 60)
    private String code;

    @Column(name = "name", nullable = false, length = 200)
    private String name;

    @Column(name = "description", length = 1000)
    private String description;

    @Column(name = "active", nullable = false)
    private boolean active = true;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "role_permission", schema = "iam", joinColumns = @JoinColumn(name = "role_id"))
    @Column(name = "permission_code", length = 100)
    private Set<String> permissions = new HashSet<>();

    protected Role() {
    }

    String getCode() {
        return code;
    }

    String getName() {
        return name;
    }

    String getDescription() {
        return description;
    }

    boolean isActive() {
        return active;
    }

    Set<String> getPermissions() {
        return Set.copyOf(permissions);
    }
}
