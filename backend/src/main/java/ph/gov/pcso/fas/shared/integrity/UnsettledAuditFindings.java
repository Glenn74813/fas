package ph.gov.pcso.fas.shared.integrity;

import java.util.Set;

/**
 * The documents COA still has a say on (TOR 1.13; NAP GRDS: financial records are disposed of only when post-audited
 * and finally settled): the references named on notices of suspension, disallowance or charge that are still open or
 * on appeal. Implemented by the COA audit findings module, read by records retention without reading its tables.
 */
public interface UnsettledAuditFindings {

    /** The document numbers on open or appealed notices, upper-cased and trimmed. */
    Set<String> unsettledReferences();
}
