package ph.gov.pcso.fas.operations.internal;

import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.integrity.RetainedRecords;
import ph.gov.pcso.fas.shared.integrity.UnsettledAuditFindings;

/** Every kind of record the modules keep (each lists its own through {@link RetainedRecords}), by code. */
@Component
class RetentionFamilies {

    private final Map<String, RetainedRecords> byCode = new LinkedHashMap<>();
    private final List<UnsettledAuditFindings> findings;

    RetentionFamilies(List<RetainedRecords> families, List<UnsettledAuditFindings> findings) {
        families.stream().sorted(Comparator.comparing(RetainedRecords::name)).forEach(f -> {
            if (byCode.putIfAbsent(f.family(), f) != null) {
                throw new IllegalStateException("Two modules list the record family " + f.family());
            }
        });
        this.findings = findings;
    }

    List<RetainedRecords> all() {
        return List.copyOf(byCode.values());
    }

    RetainedRecords require(String code) {
        var f = code == null ? null : byCode.get(code);
        if (f == null) {
            throw new Errors.RuleViolation("UNKNOWN_FAMILY", "Choose the kind of record");
        }
        return f;
    }

    /** An itemised family (archive and disposal list records one by one). */
    RetainedRecords requireItemised(String code) {
        var f = require(code);
        if (!f.itemised()) {
            throw new Errors.RuleViolation("NOT_ITEMISED", f.name() + " are counted by year only and cannot be archived record by record");
        }
        return f;
    }

    String name(String code) {
        var f = byCode.get(code);
        return f == null ? code : f.name();
    }

    /** Document numbers on COA notices still open or on appeal (upper case). */
    Set<String> unsettledAuditReferences() {
        var out = new HashSet<String>();
        findings.forEach(f -> out.addAll(f.unsettledReferences()));
        return out;
    }
}
