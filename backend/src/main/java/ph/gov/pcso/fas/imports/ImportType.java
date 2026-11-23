package ph.gov.pcso.fas.imports;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * One kind of upload (journal lines, bank statements, sales, org units …), plugged into the standard pipeline
 * (MP §18, TOR 1.19, 9.2-9.3, 27.5.7-27.5.9): template → format/size → required columns → field rules → reference
 * rules → duplicates → control totals → preview and error summary → approval → controlled commit → history →
 * rejected-row detail → correction by re-upload → audit → reconciliation after commit.
 *
 * <p>Implemented by the module that owns the data. The pipeline calls {@link #commit} only after approval, inside
 * the approver's transaction; it must write every row or throw, never a partial batch.
 */
public interface ImportType {

    enum ColumnType { TEXT, CODE, DECIMAL, INTEGER, DATE }

    record Column(String name, boolean required, ColumnType type, int maxLength, String description) {
    }

    /** What earlier valid rows of the same file established (for references within the file). */
    record ValidationContext(Set<String> earlierKeys, LocalDate today) {
    }

    /** @param approverUserId who approved the upload; for journals, that approval is the journal approval */
    record CommitContext(long uploaderUserId, Long approverUserId, String jobId) {
    }

    String code();

    String name();

    /** Held by the uploader; the approval workflow decides who approves. */
    String requiredPermission();

    List<Column> columns();

    /**
     * Reference and business-rule checks on a row whose column types already parsed. Values are trimmed strings
     * (dates as ISO yyyy-MM-dd, decimals in plain notation); absent optional values are empty strings.
     */
    List<String> validate(Map<String, String> row, ValidationContext context);

    /** Business key used for duplicate detection within the file and against committed data. */
    String duplicateKey(Map<String, String> row);

    /** True if a row with this key was already committed earlier (prevents duplicate posting, MP §18). */
    boolean alreadyCommitted(String duplicateKey);

    /**
     * Checks that span rows (e.g. each journal in the file balances), run on the rows that passed {@link #validate}.
     * Any error rejects the whole file.
     */
    default List<String> validateFile(List<Map<String, String>> validRows) {
        return List.of();
    }

    /** A DECIMAL column whose sum is the file's control total, if this type has one. */
    default Optional<String> controlTotalColumn() {
        return Optional.empty();
    }

    /** Writes all rows, in file order, or throws. */
    void commit(List<Map<String, String>> rows, CommitContext context);
}
