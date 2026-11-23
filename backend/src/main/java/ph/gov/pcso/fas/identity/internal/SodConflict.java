package ph.gov.pcso.fas.identity.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** A toxic role combination (SOD-10). Rows are maintained by migration/admin; PCSO confirms the matrix (CL-008). */
@Entity
@Table(name = "sod_conflict", schema = "iam")
class SodConflict {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "rule_code", nullable = false, length = 20)
    private String ruleCode;

    @Column(name = "role_a_id", nullable = false)
    private long roleAId;

    @Column(name = "role_b_id", nullable = false)
    private long roleBId;

    @Column(name = "description", nullable = false, length = 500)
    private String description;

    protected SodConflict() {
    }

    GrantPolicy.Conflict toPolicy() {
        return new GrantPolicy.Conflict(ruleCode, roleAId, roleBId, description);
    }
}
