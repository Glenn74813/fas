package ph.gov.pcso.fas.accountspayable.internal;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;

/**
 * PCSO's kinds of claim and the supporting documents each needs (setting {@value #KEY}; COA Circular 2012-001 lists
 * the documentary requirements per type of disbursement). Until PCSO approves its list the built-in COA list ({@link #DEFAULTS}) applies.
 */
@Component
class ClaimTypes {

    static final String KEY = "ap.claim-types";

    record ClaimType(String code, String name, List<String> documents) {
    }

    private final ConfigLookup config;
    private final ObjectMapper json;

    ClaimTypes(ConfigLookup config, ObjectMapper json) {
        this.config = config;
        this.json = json;
    }

    /** The approved list on {@code date}; empty when PCSO has not set one. */
    List<ClaimType> on(LocalDate date) {
        return config.effective(KEY, date).map(v -> parse(v.value(), json)).orElse(List.of());
    }

    /** Whether PCSO's own list is approved on {@code date} (the kind of claim is then required on every voucher). */
    boolean approvedOn(LocalDate date) {
        return !on(date).isEmpty();
    }

    /**
     * The list in force (TOR 13.1): PCSO's approved list, else the built-in checklist of COA Circular 2012-001 (documentary
     * requirements for common government transactions). Under the built-in list the kind of claim is optional; once chosen,
     * its documents are required.
     */
    List<ClaimType> effective(LocalDate date) {
        var approved = on(date);
        return approved.isEmpty() ? DEFAULTS : approved;
    }

    Optional<ClaimType> find(String code, LocalDate date) {
        return effective(date).stream().filter(c -> c.code().equals(code)).findFirst();
    }

    private static final String BURS = "Budget Utilization Request and Status (BURS), certified for availability of allotment";

    /**
     * COA Circular No. 2012-001 (Revised guidelines and documentary requirements for common government transactions):
     * the common requirements (existence of lawful and sufficient allotment, certified by the budget officer; availability
     * of cash, certified by the chief accountant on the DV; legality and propriety; complete supporting documents) and the
     * specific ones of the transactions PCSO pays most. A starting list for PCSO to confirm or replace (CL-017).
     */
    static final List<ClaimType> DEFAULTS = List.of(
            new ClaimType("GOODS", "Purchase of goods and supplies", List.of(BURS, "Purchase order or contract", "Sales or charge invoice",
                    "Delivery receipt", "Inspection and Acceptance Report")),
            new ClaimType("REPAIRS", "Repairs and maintenance (labor and materials)", List.of(BURS, "Job order or contract", "Pre-repair inspection report",
                    "Statement of account or billing", "Sales or charge invoice", "Post-repair inspection report", "Certificate of acceptance")),
            new ClaimType("INFRASTRUCTURE", "Infrastructure projects (progress billing)", List.of(BURS, "Contract and notice to proceed",
                    "Statement of work accomplished", "Inspection report", "Certificate of completion (final billing)")),
            new ClaimType("SERVICES", "Consulting and general services", List.of(BURS, "Contract or job order", "Statement of account or billing",
                    "Certificate of services rendered or accomplishment report")),
            new ClaimType("UTILITIES", "Utilities (power, water, telephone, internet)", List.of(BURS, "Statement of account or bill")),
            new ClaimType("RENT", "Rental of space or equipment", List.of(BURS, "Lease contract", "Statement of account or billing")),
            new ClaimType("TRAVEL", "Local travel expenses (reimbursement)", List.of(BURS, "Approved travel order", "Itinerary of travel",
                    "Certificate of travel completed", "Certificate of appearance or attendance", "Receipts or certification of expenses not requiring receipts")),
            new ClaimType("PETTY_CASH", "Replenishment of the petty cash fund", List.of("Report of Paid Petty Cash Vouchers",
                    "Paid petty cash vouchers with their receipts")),
            new ClaimType("REMITTANCE", "Remittance of taxes and contributions", List.of("Return or remittance form", "Schedule or list of payees")));

    static List<ClaimType> parse(String value, ObjectMapper json) {
        List<ClaimType> list;
        try {
            list = json.readValue(value, new TypeReference<List<ClaimType>>() {
            });
        } catch (Exception e) {
            throw new IllegalArgumentException("Give a JSON list of {\"code\": \"SUPPLIES\", \"name\": \"Purchase of supplies\", \"documents\": [\"Sales invoice\"]}");
        }
        var codes = new HashSet<String>();
        for (var c : list) {
            if (c.code() == null || !c.code().matches("^[A-Z][A-Z0-9_]{0,29}$") || c.name() == null || c.name().isBlank()) {
                throw new IllegalArgumentException("Each kind of claim needs an upper-case code of up to 30 characters and a name");
            }
            if (!codes.add(c.code())) {
                throw new IllegalArgumentException(c.code() + " is listed twice");
            }
            if (c.documents() == null || c.documents().stream().anyMatch(d -> d == null || d.isBlank() || d.length() > 200)) {
                throw new IllegalArgumentException(c.code() + ": list its documents, each named in up to 200 characters");
            }
        }
        return list;
    }
}
