package ph.gov.pcso.fas.systemconfiguration.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;
import ph.gov.pcso.fas.shared.persistence.BaseEntity;

/**
 * A numbering series (e.g. disbursement vouchers, kept per fund). The format pattern is not stored here: it is the
 * approved configuration value {@code numbering.<code>.format}, so format changes go through maker-checker and are
 * effective-dated like any other PCSO rule.
 */
@Entity
@Table(name = "number_series", schema = "cfg")
class NumberSeries extends BaseEntity {

    enum ResetPolicy { NEVER, YEARLY, MONTHLY }

    @Column(name = "code", nullable = false, unique = true, updatable = false, length = 30)
    private String code;

    @Column(name = "name", nullable = false, length = 200)
    private String name;

    @Column(name = "document_type", nullable = false, updatable = false, length = 60)
    private String documentType;

    /** Comma-separated, upper-case dimension names; empty = one counter for the whole series. */
    @Column(name = "scope_dimensions", nullable = false, updatable = false, length = 100)
    private String scopeDimensions;

    @Enumerated(EnumType.STRING)
    @Column(name = "reset_policy", nullable = false, updatable = false, length = 10)
    private ResetPolicy resetPolicy;

    @Column(name = "active", nullable = false)
    private boolean active = true;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", updatable = false)
    private Long createdBy;

    protected NumberSeries() {
    }

    NumberSeries(String code, String name, String documentType, Set<String> dimensions, ResetPolicy reset,
            Instant createdAt, Long createdBy) {
        this.code = code;
        this.name = name;
        this.documentType = documentType;
        this.scopeDimensions = String.join(",", dimensions);
        this.resetPolicy = reset;
        this.createdAt = createdAt;
        this.createdBy = createdBy;
    }

    static String formatKey(String code) {
        return "numbering." + code + ".format";
    }

    Set<String> dimensions() {
        return scopeDimensions.isEmpty() ? Set.of()
                : new LinkedHashSet<>(Arrays.asList(scopeDimensions.split(",")));
    }

    String getCode() {
        return code;
    }

    String getName() {
        return name;
    }

    String getDocumentType() {
        return documentType;
    }

    ResetPolicy getResetPolicy() {
        return resetPolicy;
    }

    boolean isActive() {
        return active;
    }
}
