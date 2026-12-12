package ph.gov.pcso.fas.imports.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.persistence.BaseEntity;

/** Upload history (TOR 9.2): one job per uploaded file, with every row kept for preview and error reports. */
final class ImportEntities {
    private ImportEntities() {
    }
}

@Entity
@Table(name = "import_job", schema = "imp")
class ImportJob extends BaseEntity {

    enum Status { FILE_REJECTED, HAS_ERRORS, VALIDATED, PENDING_APPROVAL, COMMITTED, REJECTED, CANCELLED }

    @Column(name = "type_code", nullable = false, updatable = false, length = 40)
    private String typeCode;

    @Column(name = "file_name", nullable = false, updatable = false, length = 255)
    private String fileName;

    @Column(name = "attachment_id", nullable = false, updatable = false)
    private UUID attachmentId;

    @Column(name = "file_sha256", nullable = false, updatable = false, length = 64)
    private String fileSha256;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private Status status;

    @Column(name = "file_errors", length = 4000, updatable = false)
    private String fileErrors;

    @Column(name = "total_rows", nullable = false, updatable = false)
    private int totalRows;

    @Column(name = "valid_rows", nullable = false, updatable = false)
    private int validRows;

    @Column(name = "invalid_rows", nullable = false, updatable = false)
    private int invalidRows;

    @Column(name = "duplicate_rows", nullable = false, updatable = false)
    private int duplicateRows;

    @Column(name = "declared_rows", updatable = false)
    private Integer declaredRows;

    @Column(name = "declared_total", precision = 19, scale = 4, updatable = false)
    private BigDecimal declaredTotal;

    @Column(name = "computed_total", precision = 19, scale = 4, updatable = false)
    private BigDecimal computedTotal;

    @Column(name = "uploaded_by", nullable = false, updatable = false)
    private long uploadedBy;

    @Column(name = "uploaded_at", nullable = false, updatable = false)
    private Instant uploadedAt;

    @Column(name = "decided_by")
    private Long decidedBy;

    @Column(name = "decided_at")
    private Instant decidedAt;

    @Column(name = "decision_reason", length = 1000)
    private String decisionReason;

    @Column(name = "committed_rows")
    private Integer committedRows;

    @Column(name = "declared_hash", precision = 38, scale = 0, updatable = false)
    private BigDecimal declaredHash;

    @Column(name = "hash_total", precision = 38, scale = 0, updatable = false)
    private BigDecimal hashTotal;

    /** MATCHED, MISMATCH or NOT_AVAILABLE once committed (TOR 1.19: reconciliation after commit). */
    @Column(name = "reconciliation", length = 14)
    private String reconciliation;

    @Column(name = "reconciled_rows")
    private Integer reconciledRows;

    @Column(name = "reconciled_total", precision = 19, scale = 4)
    private BigDecimal reconciledTotal;

    @Column(name = "reconciliation_note", length = 1000)
    private String reconciliationNote;

    @Column(name = "reconciled_at")
    private Instant reconciledAt;

    @Column(name = "recon_resolved_by")
    private Long reconResolvedBy;

    @Column(name = "recon_resolved_at")
    private Instant reconResolvedAt;

    @Column(name = "recon_resolution", length = 1000)
    private String reconResolution;

    // TOR 9.3: the details the uploader stated with the file, and the version of the required format it was checked against
    @Column(name = "upload_reference", length = 60, updatable = false)
    private String uploadReference;

    @Column(name = "upload_period", length = 7, updatable = false)
    private String uploadPeriod;

    @Column(name = "fund_code", length = 30, updatable = false)
    private String fundCode;

    @Column(name = "office_code", length = 30, updatable = false)
    private String officeCode;

    @Column(name = "remarks", length = 1000, updatable = false)
    private String remarks;

    @Column(name = "format_version", updatable = false)
    private Integer formatVersion;

    /** FILE (uploaded) or API (a batch posted by a system client); set by the database default and the batch service. */
    @Column(name = "channel", insertable = false, updatable = false, length = 10)
    private String channel;

    protected ImportJob() {
    }

    /** The details stated with the upload (TOR 9.3), before the job is first saved. */
    ImportJob details(UploadDetails d, Integer formatVersion) {
        this.uploadReference = d.reference();
        this.uploadPeriod = d.period() == null ? null : d.period().toString();
        this.fundCode = d.fundCode();
        this.officeCode = d.officeCode();
        this.remarks = d.remarks();
        this.formatVersion = formatVersion;
        return this;
    }

    String getUploadReference() {
        return uploadReference;
    }

    String getUploadPeriod() {
        return uploadPeriod;
    }

    String getFundCode() {
        return fundCode;
    }

    String getOfficeCode() {
        return officeCode;
    }

    String getRemarks() {
        return remarks;
    }

    Integer getFormatVersion() {
        return formatVersion;
    }

    String getChannel() {
        return channel == null ? "FILE" : channel;
    }

    ImportJob(String typeCode, String fileName, UUID attachmentId, String sha, ImportValidator.Result result,
            Integer declaredRows, BigDecimal declaredTotal, BigDecimal declaredHash, long uploadedBy, Instant now) {
        this(typeCode, fileName, attachmentId, sha, result, declaredRows, declaredTotal, uploadedBy, now);
        this.declaredHash = declaredHash;
        this.hashTotal = result.hashTotal();
    }

    ImportJob(String typeCode, String fileName, UUID attachmentId, String sha, ImportValidator.Result result,
            Integer declaredRows, BigDecimal declaredTotal, long uploadedBy, Instant now) {
        this.typeCode = typeCode;
        this.fileName = fileName;
        this.attachmentId = attachmentId;
        this.fileSha256 = sha;
        this.declaredRows = declaredRows;
        this.declaredTotal = declaredTotal;
        this.uploadedBy = uploadedBy;
        this.uploadedAt = now;
        this.totalRows = result.rows().size();
        this.validRows = (int) result.count(ImportValidator.RowStatus.VALID);
        this.invalidRows = (int) result.count(ImportValidator.RowStatus.INVALID);
        this.duplicateRows = (int) result.count(ImportValidator.RowStatus.DUPLICATE);
        this.computedTotal = result.controlTotal();
        this.fileErrors = result.fileErrors().isEmpty() ? null : clip(String.join("\n", result.fileErrors()));
        this.status = !result.fileErrors().isEmpty() && result.rows().isEmpty() ? Status.FILE_REJECTED
                : result.submittable() ? Status.VALIDATED : Status.HAS_ERRORS;
    }

    void submitted() {
        require(Status.VALIDATED);
        status = Status.PENDING_APPROVAL;
    }

    void committed(long approver, Instant now, String reason, int rows) {
        require(Status.PENDING_APPROVAL);
        status = Status.COMMITTED;
        decidedBy = approver;
        decidedAt = now;
        decisionReason = reason;
        committedRows = rows;
    }

    /** What was read back after commit, compared with the file's figures. */
    void reconciled(String outcome, Integer rows, BigDecimal total, String note, Instant now) {
        require(Status.COMMITTED);
        reconciliation = outcome;
        reconciledRows = rows;
        reconciledTotal = total;
        reconciliationNote = note;
        reconciledAt = now;
    }

    /** A reconciliation difference explained and closed by someone with a note. */
    void reconciliationResolved(long by, Instant now, String note) {
        if (!"MISMATCH".equals(reconciliation) || reconResolvedAt != null) {
            throw new Errors.Conflict("NOT_A_RECONCILIATION_EXCEPTION", "This upload has no open reconciliation difference");
        }
        reconResolvedBy = by;
        reconResolvedAt = now;
        reconResolution = note;
    }

    BigDecimal getDeclaredHash() {
        return declaredHash;
    }

    BigDecimal getHashTotal() {
        return hashTotal;
    }

    String getReconciliation() {
        return reconciliation;
    }

    Integer getReconciledRows() {
        return reconciledRows;
    }

    BigDecimal getReconciledTotal() {
        return reconciledTotal;
    }

    String getReconciliationNote() {
        return reconciliationNote;
    }

    Instant getReconciledAt() {
        return reconciledAt;
    }

    Long getReconResolvedBy() {
        return reconResolvedBy;
    }

    Instant getReconResolvedAt() {
        return reconResolvedAt;
    }

    String getReconResolution() {
        return reconResolution;
    }

    void rejected(Long approver, Instant now, String reason) {
        require(Status.PENDING_APPROVAL);
        status = Status.REJECTED;
        decidedBy = approver;
        decidedAt = now;
        decisionReason = reason;
    }

    /** Returned for correction: the uploader fixes the file and uploads it again as a new job. */
    void returned(Long approver, Instant now, String reason) {
        rejected(approver, now, "Returned for correction: " + reason);
    }

    void cancel(Instant now, String reason) {
        if (status != Status.VALIDATED && status != Status.HAS_ERRORS && status != Status.PENDING_APPROVAL) {
            throw new Errors.Conflict("IMPORT_STATUS", "This upload is already " + status);
        }
        status = Status.CANCELLED;
        decidedAt = now;
        decisionReason = reason;
    }

    private void require(Status expected) {
        if (status != expected) {
            throw new Errors.Conflict("IMPORT_STATUS", "This upload is " + status + ", expected " + expected);
        }
    }

    private static String clip(String s) {
        return s.length() <= 4000 ? s : s.substring(0, 3997) + "...";
    }

    String getTypeCode() {
        return typeCode;
    }

    String getFileName() {
        return fileName;
    }

    UUID getAttachmentId() {
        return attachmentId;
    }

    String getFileSha256() {
        return fileSha256;
    }

    Status getStatus() {
        return status;
    }

    String getFileErrors() {
        return fileErrors;
    }

    int getTotalRows() {
        return totalRows;
    }

    int getValidRows() {
        return validRows;
    }

    int getInvalidRows() {
        return invalidRows;
    }

    int getDuplicateRows() {
        return duplicateRows;
    }

    Integer getDeclaredRows() {
        return declaredRows;
    }

    BigDecimal getDeclaredTotal() {
        return declaredTotal;
    }

    BigDecimal getComputedTotal() {
        return computedTotal;
    }

    long getUploadedBy() {
        return uploadedBy;
    }

    Instant getUploadedAt() {
        return uploadedAt;
    }

    Long getDecidedBy() {
        return decidedBy;
    }

    Instant getDecidedAt() {
        return decidedAt;
    }

    String getDecisionReason() {
        return decisionReason;
    }

    Integer getCommittedRows() {
        return committedRows;
    }
}

@Entity
@Table(name = "import_row", schema = "imp")
class ImportRow {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "job_id", nullable = false, updatable = false)
    private long jobId;

    @Column(name = "row_no", nullable = false, updatable = false)
    private int rowNo;

    @Column(name = "status", nullable = false, updatable = false, length = 10)
    private String status;

    /** The normalized values as JSON (column → value), in template column order. */
    @Column(name = "values_json", nullable = false, updatable = false)
    private String valuesJson;

    @Column(name = "errors", length = 2000, updatable = false)
    private String errors;

    @Column(name = "duplicate_key", length = 200, updatable = false)
    private String duplicateKey;

    /** NEW or UPDATE for uploads that update master data. */
    @Column(name = "change_kind", length = 10, updatable = false)
    private String changeKind;

    /** The record's values before the upload changed it: as validated, then as found when the upload was committed. */
    @Column(name = "before_json")
    private String beforeJson;

    protected ImportRow() {
    }

    ImportRow(long jobId, int rowNo, String status, String valuesJson, String errors, String duplicateKey, String changeKind, String beforeJson) {
        this(jobId, rowNo, status, valuesJson, errors, duplicateKey);
        this.changeKind = changeKind;
        this.beforeJson = beforeJson;
    }

    String getChangeKind() {
        return changeKind;
    }

    String getBeforeJson() {
        return beforeJson;
    }

    void before(String json) {
        this.beforeJson = json;
    }

    ImportRow(long jobId, int rowNo, String status, String valuesJson, String errors, String duplicateKey) {
        this.jobId = jobId;
        this.rowNo = rowNo;
        this.status = status;
        this.valuesJson = valuesJson;
        this.errors = errors;
        this.duplicateKey = duplicateKey;
    }

    int getRowNo() {
        return rowNo;
    }

    String getStatus() {
        return status;
    }

    String getValuesJson() {
        return valuesJson;
    }

    String getErrors() {
        return errors;
    }
}

interface ImportJobRepository extends JpaRepository<ImportJob, Long> {
    Optional<ImportJob> findByPublicId(UUID publicId);

    @Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select j from ImportJob j where j.publicId = :id")
    Optional<ImportJob> lockByPublicId(@Param("id") UUID id);

    List<ImportJob> findTop200ByOrderByUploadedAtDesc();

    List<ImportJob> findTop200ByUploadedByOrderByUploadedAtDesc(long uploadedBy);

    List<ImportJob> findTop500ByReconciliationOrderByReconciledAtDesc(String reconciliation);

    boolean existsByTypeCodeAndFileSha256AndStatusIn(String typeCode, String sha, List<ImportJob.Status> statuses);
}

interface ImportRowRepository extends JpaRepository<ImportRow, Long> {
    List<ImportRow> findByJobIdOrderByRowNoAsc(long jobId);

    List<ImportRow> findByJobIdAndStatusOrderByRowNoAsc(long jobId, String status);
}
