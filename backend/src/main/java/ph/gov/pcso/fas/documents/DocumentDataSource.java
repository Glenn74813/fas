package ph.gov.pcso.fas.documents;

import java.util.List;
import java.util.Map;

/**
 * Supplies the fields of the printable documents a module owns (TOR 1.22): the forms, letters and slips rendered
 * through PCSO's approved, versioned templates. Values are already formatted for print (amounts with centavos, dates);
 * lists of lines are {@code List<Map<String, Object>>}. The source applies its own access checks.
 */
public interface DocumentDataSource {

    /** A document type this source fills, e.g. {@code DISBURSEMENT_VOUCHER}, with a readable name and the fields it offers. */
    record DocumentType(String code, String name, String refHint, List<String> fields, String placeholderTemplate) {

        /** A type with no built-in format: it prints only once PCSO approves a template for it. */
        public DocumentType(String code, String name, String refHint, List<String> fields) {
            this(code, name, refHint, fields, null);
        }

        /**
         * The same type with a built-in placeholder format: a classpath template (e.g. {@code documents/placeholders/X.html})
         * printed, with a note saying so, while no approved version is in force. An approved version always wins.
         */
        public DocumentType withPlaceholder(String classpathTemplate) {
            return new DocumentType(code, name, refHint, fields, classpathTemplate);
        }
    }

    List<DocumentType> documentTypes();

    /**
     * The key under which {@link #data} names the document's approval workflows and references ({@link Trail}). The print
     * then fills who prepared, submitted, checked, approved, issued, accepted and posted it from the approval history and
     * the audit trail ({@link #SIGNATORY_FIELDS}). Without it, the reader printing is the preparer (a report, a register).
     */
    String TRAIL = "_trail";

    /**
     * The key under which {@link #data} may give the document's date (a {@link java.time.LocalDate}). The template version
     * in force on that date prints it (TOR 1.22). Without it, the printed {@code date} field (or another date field such
     * as {@code issueDate}), the as-of date or period end of the reference, or today is used.
     */
    String DOCUMENT_DATE = "_documentDate";

    /**
     * The key under which {@link #data} marks a document that is not final (e.g. a journal not yet approved and posted),
     * with the words to print (e.g. "DRAFT — NOT APPROVED"). Such a print is watermarked with them and logged as a draft
     * copy, not as the original or a reprint (TOR 4.9).
     */
    String NOT_FINAL = "_notFinal";

    /**
     * The key under which {@link #data} asks for the printed fields to be moved on the form, as {@code "<top>;<left>"} in
     * millimetres (e.g. a check on pre-printed check stock, TOR 15.19): the filled template is shifted by that much.
     */
    String PRINT_OFFSET = "_printOffsetMm";

    /** A document's approval workflows (e.g. {@code INV_RIS}) and its references (its ID and, once numbered, its number). */
    record Trail(List<String> workflowTypes, List<String> refs) {
    }

    /** Fields every printed document has, filled from its trail (names and dates). */
    List<String> SIGNATORY_FIELDS = List.of("preparedBy", "preparedOn", "submittedBy", "submittedOn", "checkedBy", "checkedOn", "approvedBy", "approvedOn",
            "issuedBy", "issuedOn", "acceptedBy", "acceptedOn", "postedBy", "postedOn", "approvals[step, name, date]");

    /**
     * Fields every printed document has for the BIR (RMC 5-2021 Annex B items 1.p and 4): the taxpayer's registered name,
     * address and TIN line, the software name and version, and on invoices the Acknowledgment Certificate, its date and
     * the series range. With {@code printedBy} and {@code printedAt} they are the header of every book and report.
     */
    List<String> BIR_FIELDS = List.of("taxpayerName", "taxpayerAddress", "taxpayerTin", "softwareName", "softwareVersion", "acNumber", "acDate",
            "invoiceSeries");

    /**
     * The fields of one document. {@code ref} identifies it (e.g. the voucher's ID); {@code params} carries options a
     * type documents in its {@link DocumentType#refHint()} (e.g. an as-of date).
     */
    Map<String, Object> data(String documentType, String ref, Map<String, String> params);

    /** Synthetic fields for previewing a template while it is edited (never real data). */
    Map<String, Object> sample(String documentType);

    /**
     * Workflow document types whose history ({@code GET /api/v1/documents/timeline}) a reader may see with the given
     * read permission, e.g. {@code AP_DV → ap:dv:read}. Others need the audit permission.
     */
    default Map<String, String> timelinePermissions() {
        return Map.of();
    }

    /**
     * References of other documents that belong to this document's history under {@code workflowType}: e.g. a check's
     * void-after-release request, approved under its own ID (increment 131). Called with the references the reader gave
     * (the document's ID and number); none by default.
     */
    default List<String> relatedRefs(String workflowType, List<String> refs) {
        return List.of();
    }
}
