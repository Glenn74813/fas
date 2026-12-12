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

    /**
     * Whether the file carries money: the uploader must then declare the row count and the control total, and the
     * amount read back after commit must equal the file's. True when the type has a control total column.
     */
    default boolean financial() {
        return controlTotalColumn().isPresent();
    }

    /**
     * For uploads that update master data (e.g. the agent master file): the values on file now for the record the row's
     * key names, by template column name, or empty when the record is new. A row equal to what is on file is a
     * duplicate; one that differs is an update whose before values are kept with the upload.
     */
    default Optional<Map<String, String>> onFile(Map<String, String> row) {
        return Optional.empty();
    }

    /** What a committed upload actually wrote, read back from the target tables or journals. */
    record Reconciliation(long rows, java.math.BigDecimal amount) {
    }

    /**
     * Reads back, after commit and in the same transaction, the records the upload {@code jobId} wrote: how many and,
     * for financial uploads, the total of the control column. The pipeline compares them with the file's figures and
     * flags any difference as an exception (TOR 1.19). Empty only for a type that cannot read back.
     */
    default Optional<Reconciliation> reconcile(String jobId) {
        return Optional.empty();
    }

    /**
     * Names for the codes in the rows, for the preview (TOR 2.1.10: the account name beside the account code, the office
     * name beside the office code): one map per row, in order, from column name to the name to show; empty when the
     * type has none. Called on stored rows, so values are those of {@link #validate}; a code with no name is left out.
     */
    default List<Map<String, String>> describe(List<Map<String, String>> rows) {
        return List.of();
    }

    /**
     * For {@link #describe}: each row's names, from the columns given and the function that names a value of that column
     * (null for none).
     */
    static List<Map<String, String>> describeColumns(List<Map<String, String>> rows,
            Map<String, java.util.function.Function<String, String>> namers) {
        var out = new java.util.ArrayList<Map<String, String>>(rows.size());
        for (var row : rows) {
            var names = new java.util.LinkedHashMap<String, String>();
            namers.forEach((column, namer) -> {
                var v = row.get(column);
                var name = v == null || v.isBlank() ? null : namer.apply(v.trim());
                if (name != null && !name.isBlank()) {
                    names.put(column, name);
                }
            });
            out.add(names);
        }
        return out;
    }

    /** Writes all rows, in file order, or throws. */
    void commit(List<Map<String, String>> rows, CommitContext context);

    /**
     * Sample rows for the template and the published format (TOR 9.3), by column name. Empty: the pipeline shows an
     * illustrative row made from the column types and code lists.
     */
    default List<Map<String, String>> sampleRows() {
        return List.of();
    }

    /**
     * The DATE column that says which period a row belongs to, checked against the period stated with an upload (TOR 9.3):
     * by default the first required date column that is not an effectivity date.
     */
    default Optional<String> periodColumn() {
        return columns().stream().filter(c -> c.required() && c.type() == ColumnType.DATE && !c.name().startsWith("effective"))
                .map(Column::name).findFirst();
    }
}
