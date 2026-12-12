package ph.gov.pcso.fas.accounting.internal;

import jakarta.persistence.CascadeType;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.persistence.BaseEntity;
import ph.gov.pcso.fas.shared.time.EffectivePeriod;

/** Chart of accounts, periods and journals (acct schema, V2_0). */
final class AccountingEntities {
    private AccountingEntities() {
    }
}

@Entity
@Table(name = "account", schema = "acct")
class Account extends BaseEntity {

    enum Type { ASSET, LIABILITY, EQUITY, INCOME, EXPENSE }

    @Column(name = "code", nullable = false, unique = true, updatable = false, length = 50)
    private String code;

    @Enumerated(EnumType.STRING)
    @Column(name = "account_type", nullable = false, updatable = false, length = 10)
    private Type type;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", updatable = false)
    private Long createdBy;

    /** A contra account (accumulated depreciation, allowance for impairment …): its normal balance is the opposite of its type's. */
    @Column(name = "contra", nullable = false, updatable = false)
    private boolean contra;

    protected Account() {
    }

    Account(String code, Type type, Instant now, Long by) {
        this(code, type, false, now, by);
    }

    Account(String code, Type type, boolean contra, Instant now, Long by) {
        this.code = code;
        this.type = type;
        this.contra = contra;
        this.createdAt = now;
        this.createdBy = by;
    }

    boolean isContra() {
        return contra;
    }

    String getCode() {
        return code;
    }

    Type getType() {
        return type;
    }

    /** Debit-normal for assets and expenses, credit-normal otherwise; a contra account the other way round. */
    boolean debitNormal() {
        return (type == Type.ASSET || type == Type.EXPENSE) != contra;
    }
}

@Entity
@Table(name = "account_version", schema = "acct")
class AccountVersion extends BaseEntity {

    @Column(name = "account_id", nullable = false, updatable = false)
    private long accountId;

    @Column(name = "name", nullable = false, updatable = false, length = 1000)
    private String name;

    @Column(name = "parent_account_id", updatable = false)
    private Long parentAccountId;

    @Column(name = "postable", nullable = false, updatable = false)
    private boolean postable;

    @Column(name = "control_account", nullable = false, updatable = false)
    private boolean controlAccount;

    @Column(name = "subledger_type", length = 30, updatable = false)
    private String subledgerType;

    @Column(name = "active", nullable = false, updatable = false)
    private boolean active;

    @Column(name = "valid_from", nullable = false, updatable = false)
    private LocalDate validFrom;

    @Column(name = "valid_to")
    private LocalDate validTo;

    @Column(name = "change_reason", nullable = false, updatable = false, length = 500)
    private String changeReason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", updatable = false)
    private Long createdBy;

    protected AccountVersion() {
    }

    AccountVersion(long accountId, String name, Long parentAccountId, boolean postable, boolean controlAccount,
            String subledgerType, boolean active, LocalDate validFrom, String reason, Instant now, Long by) {
        this.accountId = accountId;
        this.name = name;
        this.parentAccountId = parentAccountId;
        this.postable = postable;
        this.controlAccount = controlAccount;
        this.subledgerType = subledgerType;
        this.active = active;
        this.validFrom = validFrom;
        this.changeReason = reason;
        this.createdAt = now;
        this.createdBy = by;
    }

    void endOn(LocalDate lastDay) {
        if (validTo != null) {
            throw new IllegalStateException("Version already ended");
        }
        validTo = lastDay;
    }

    EffectivePeriod period() {
        return new EffectivePeriod(validFrom, validTo);
    }

    long getAccountId() {
        return accountId;
    }

    String getName() {
        return name;
    }

    Long getParentAccountId() {
        return parentAccountId;
    }

    boolean isPostable() {
        return postable;
    }

    boolean isControlAccount() {
        return controlAccount;
    }

    String getSubledgerType() {
        return subledgerType;
    }

    boolean isActive() {
        return active;
    }

    LocalDate getValidFrom() {
        return validFrom;
    }

    LocalDate getValidTo() {
        return validTo;
    }

    String getChangeReason() {
        return changeReason;
    }
}

@Entity
@Table(name = "account_change", schema = "acct")
class AccountChange extends BaseEntity {

    /** DELETE: removal of an unused account created in error (TOR 3.5), approved through its own workflow. */
    enum Kind { CREATE, CHANGE, DELETE }

    enum Status { PENDING_APPROVAL, APPLIED, REJECTED, WITHDRAWN }

    @Column(name = "account_code", nullable = false, updatable = false, length = 50)
    private String accountCode;

    @Enumerated(EnumType.STRING)
    @Column(name = "change_type", nullable = false, updatable = false, length = 10)
    private Kind kind;

    @Column(name = "payload_json", nullable = false, updatable = false)
    private String payloadJson;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private Status status = Status.PENDING_APPROVAL;

    @Column(name = "requested_by", nullable = false, updatable = false)
    private long requestedBy;

    @Column(name = "requested_at", nullable = false, updatable = false)
    private Instant requestedAt;

    @Column(name = "reason", nullable = false, updatable = false, length = 500)
    private String reason;

    @Column(name = "decided_by")
    private Long decidedBy;

    @Column(name = "decided_at")
    private Instant decidedAt;

    @Column(name = "decision_reason", length = 1000)
    private String decisionReason;

    protected AccountChange() {
    }

    AccountChange(String accountCode, Kind kind, String payloadJson, long requestedBy, Instant now, String reason) {
        this.accountCode = accountCode;
        this.kind = kind;
        this.payloadJson = payloadJson;
        this.requestedBy = requestedBy;
        this.requestedAt = now;
        this.reason = reason;
    }

    void decide(Status outcome, Long by, Instant now, String reason) {
        if (status != Status.PENDING_APPROVAL) {
            throw new Errors.Conflict("CHANGE_STATUS", "Change is already " + status);
        }
        status = outcome;
        decidedBy = by;
        decidedAt = now;
        decisionReason = reason;
    }

    String getAccountCode() {
        return accountCode;
    }

    Kind getKind() {
        return kind;
    }

    String getPayloadJson() {
        return payloadJson;
    }

    Status getStatus() {
        return status;
    }

    long getRequestedBy() {
        return requestedBy;
    }

    Instant getRequestedAt() {
        return requestedAt;
    }

    String getReason() {
        return reason;
    }

    String getDecisionReason() {
        return decisionReason;
    }
}

@Entity
@Table(name = "fiscal_year", schema = "acct")
class FiscalYear extends BaseEntity {

    @Column(name = "year_no", nullable = false, unique = true, updatable = false)
    private int yearNo;

    @Column(name = "start_date", nullable = false, updatable = false)
    private LocalDate startDate;

    @Column(name = "end_date", nullable = false, updatable = false)
    private LocalDate endDate;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", updatable = false)
    private Long createdBy;

    protected FiscalYear() {
    }

    @Column(name = "closed_at")
    private Instant closedAt;

    @Column(name = "closed_by")
    private Long closedBy;

    @Column(name = "closing_journal_id")
    private Long closingJournalId;

    FiscalYear(int yearNo, LocalDate start, LocalDate end, Instant now, Long by) {
        this.yearNo = yearNo;
        this.startDate = start;
        this.endDate = end;
        this.createdAt = now;
        this.createdBy = by;
    }

    void close(Long journalId, Long by, Instant now) {
        if (closedAt != null) {
            throw new Errors.Conflict("YEAR_CLOSED", "Fiscal year " + yearNo + " is already closed");
        }
        closingJournalId = journalId;
        closedBy = by;
        closedAt = now;
    }

    boolean isClosed() {
        return closedAt != null;
    }

    Instant getClosedAt() {
        return closedAt;
    }

    Long getClosingJournalId() {
        return closingJournalId;
    }

    int getYearNo() {
        return yearNo;
    }

    LocalDate getStartDate() {
        return startDate;
    }

    LocalDate getEndDate() {
        return endDate;
    }
}

@Entity
@Table(name = "accounting_period", schema = "acct")
class AccountingPeriod extends BaseEntity {

    enum Kind { REGULAR, ADJUSTMENT }

    enum Status { FUTURE, OPEN, SOFT_CLOSED, HARD_CLOSED }

    @Column(name = "fiscal_year_id", nullable = false, updatable = false)
    private long fiscalYearId;

    @Column(name = "period_no", nullable = false, updatable = false)
    private int periodNo;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, updatable = false, length = 10)
    private Kind kind;

    @Column(name = "name", nullable = false, updatable = false, length = 40)
    private String name;

    @Column(name = "start_date", nullable = false, updatable = false)
    private LocalDate startDate;

    @Column(name = "end_date", nullable = false, updatable = false)
    private LocalDate endDate;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 12)
    private Status status = Status.FUTURE;

    protected AccountingPeriod() {
    }

    AccountingPeriod(long fiscalYearId, int periodNo, Kind kind, String name, LocalDate start, LocalDate end) {
        this.fiscalYearId = fiscalYearId;
        this.periodNo = periodNo;
        this.kind = kind;
        this.name = name;
        this.startDate = start;
        this.endDate = end;
    }

    void moveTo(Status next) {
        status = next;
    }

    boolean contains(LocalDate d) {
        return !d.isBefore(startDate) && !d.isAfter(endDate);
    }

    long getFiscalYearId() {
        return fiscalYearId;
    }

    int getPeriodNo() {
        return periodNo;
    }

    Kind getKind() {
        return kind;
    }

    String getName() {
        return name;
    }

    LocalDate getStartDate() {
        return startDate;
    }

    LocalDate getEndDate() {
        return endDate;
    }

    Status getStatus() {
        return status;
    }
}

@Entity
@Table(name = "period_reopen_request", schema = "acct")
class PeriodReopenRequest extends BaseEntity {

    enum Status { PENDING_APPROVAL, APPLIED, REJECTED, WITHDRAWN }

    @Column(name = "period_id", nullable = false, updatable = false)
    private long periodId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private Status status = Status.PENDING_APPROVAL;

    @Column(name = "requested_by", nullable = false, updatable = false)
    private long requestedBy;

    @Column(name = "requested_at", nullable = false, updatable = false)
    private Instant requestedAt;

    @Column(name = "reason", nullable = false, updatable = false, length = 1000)
    private String reason;

    @Column(name = "decided_by")
    private Long decidedBy;

    @Column(name = "decided_at")
    private Instant decidedAt;

    protected PeriodReopenRequest() {
    }

    PeriodReopenRequest(long periodId, long requestedBy, Instant now, String reason) {
        this.periodId = periodId;
        this.requestedBy = requestedBy;
        this.requestedAt = now;
        this.reason = reason;
    }

    void decide(Status outcome, Long by, Instant now) {
        if (status != Status.PENDING_APPROVAL) {
            throw new Errors.Conflict("REOPEN_STATUS", "Request is already " + status);
        }
        status = outcome;
        decidedBy = by;
        decidedAt = now;
    }

    long getPeriodId() {
        return periodId;
    }

    String getReason() {
        return reason;
    }

    Status getStatus() {
        return status;
    }
}

@Entity
@Table(name = "journal", schema = "acct")
class Journal extends BaseEntity {

    enum Type { MANUAL, IMPORTED, SYSTEM, REVERSAL }

    enum Status { DRAFT, PENDING_APPROVAL, POSTED, REJECTED, CANCELLED, REVERSED }

    @Column(name = "journal_no", length = 60)
    private String journalNo;

    @Enumerated(EnumType.STRING)
    @Column(name = "journal_type", nullable = false, updatable = false, length = 12)
    private Type type;

    @Column(name = "source_module", nullable = false, updatable = false, length = 40)
    private String sourceModule;

    @Column(name = "source_ref", length = 100, updatable = false)
    private String sourceRef;

    @Column(name = "document_date", nullable = false)
    private LocalDate documentDate;

    @Column(name = "posting_date", nullable = false)
    private LocalDate postingDate;

    @Column(name = "period_id")
    private Long periodId;

    @Column(name = "adjustment", nullable = false)
    private boolean adjustment;

    @Column(name = "description", nullable = false, length = 2000)
    private String description;

    @Column(name = "currency", nullable = false, length = 3)
    private String currency = "PHP";

    @Column(name = "total_debit", nullable = false, precision = 19, scale = 4)
    private BigDecimal totalDebit = BigDecimal.ZERO;

    @Column(name = "total_credit", nullable = false, precision = 19, scale = 4)
    private BigDecimal totalCredit = BigDecimal.ZERO;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private Status status = Status.DRAFT;

    @Column(name = "prepared_by", updatable = false)
    private Long preparedBy;

    @Column(name = "prepared_at", nullable = false, updatable = false)
    private Instant preparedAt;

    @Column(name = "approved_by")
    private Long approvedBy;

    @Column(name = "approved_at")
    private Instant approvedAt;

    @Column(name = "posted_at")
    private Instant postedAt;

    @Column(name = "reversal_of_id", updatable = false)
    private Long reversalOfId;

    @Column(name = "reversed_by_id")
    private Long reversedById;

    @Column(name = "auto_reverse_on")
    private LocalDate autoReverseOn;

    @Column(name = "idempotency_key", length = 150, updatable = false)
    private String idempotencyKey;

    @Column(name = "decision_reason", length = 1000)
    private String decisionReason;

    @Column(name = "workflow_instance_id")
    private java.util.UUID workflowInstanceId;

    /** REGULAR, ADJUSTING or CLOSING (TOR 2.1.1); see {@link #markEntryKind}. */
    @Column(name = "entry_kind", nullable = false, length = 10)
    private String entryKind = "REGULAR";

    @Column(name = "source_prepared_by", updatable = false)
    private Long sourcePreparedBy;

    @Column(name = "source_prepared_at", updatable = false)
    private Instant sourcePreparedAt;

    @Column(name = "source_approved_by", updatable = false)
    private Long sourceApprovedBy;

    @Column(name = "source_approved_at", updatable = false)
    private Instant sourceApprovedAt;

    @OneToMany(cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    @JoinColumn(name = "journal_id", nullable = false, updatable = false)
    @OrderBy("lineNo")
    private List<JournalLine> lines = new ArrayList<>();

    protected Journal() {
    }

    Journal(Type type, String sourceModule, String sourceRef, LocalDate documentDate, LocalDate postingDate,
            boolean adjustment, String description, Long preparedBy, Instant now, String idempotencyKey) {
        this.type = type;
        this.sourceModule = sourceModule;
        this.sourceRef = sourceRef;
        this.documentDate = documentDate;
        this.postingDate = postingDate;
        this.adjustment = adjustment;
        this.description = description;
        this.preparedBy = preparedBy;
        this.preparedAt = now;
        this.idempotencyKey = idempotencyKey;
        this.entryKind = adjustment ? "ADJUSTING" : "REGULAR";
    }

    /** Replaces header fields and lines of a draft (TOR 1.11/4.2 validation runs on submit and on posting). */
    void editDraft(LocalDate documentDate, LocalDate postingDate, boolean adjustment, String description,
            LocalDate autoReverseOn, List<JournalLine> newLines) {
        requireStatus(Status.DRAFT);
        this.documentDate = documentDate;
        this.postingDate = postingDate;
        this.adjustment = adjustment;
        this.description = description;
        this.autoReverseOn = autoReverseOn;
        if (!"CLOSING".equals(entryKind)) {
            entryKind = adjustment || autoReverseOn != null ? "ADJUSTING" : "REGULAR"; // an accrual is an adjusting entry
        }
        this.lines.clear();
        this.lines.addAll(newLines);
        recomputeTotals();
    }

    /** Removes a draft's lines; flush before adding replacements so their line numbers are free again. */
    void clearLines() {
        requireStatus(Status.DRAFT);
        lines.clear();
        recomputeTotals();
    }

    void addLine(JournalLine line) {
        lines.add(line);
        recomputeTotals();
    }

    void recomputeTotals() {
        totalDebit = lines.stream().map(JournalLine::getDebit).reduce(BigDecimal.ZERO, BigDecimal::add);
        totalCredit = lines.stream().map(JournalLine::getCredit).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    void submitted() {
        requireStatus(Status.DRAFT);
        status = Status.PENDING_APPROVAL;
    }

    void posted(String journalNo, long periodId, Long approvedBy, Instant now) {
        if (status != Status.DRAFT && status != Status.PENDING_APPROVAL) {
            throw new Errors.Conflict("JOURNAL_STATUS", "Journal is " + status + " and cannot be posted");
        }
        this.journalNo = journalNo;
        this.periodId = periodId;
        this.approvedBy = approvedBy;
        this.approvedAt = now;
        this.postedAt = now;
        this.status = Status.POSTED;
    }

    void rejected(String reason) {
        requireStatus(Status.PENDING_APPROVAL);
        status = Status.REJECTED;
        decisionReason = reason;
    }

    /** Returned for correction: back to draft so the preparer can fix and resubmit. */
    void returned(String reason) {
        requireStatus(Status.PENDING_APPROVAL);
        status = Status.DRAFT;
        decisionReason = "Returned for correction: " + reason;
    }

    void cancel(String reason) {
        if (status != Status.DRAFT && status != Status.PENDING_APPROVAL) {
            throw new Errors.Conflict("JOURNAL_STATUS", "Only drafts and pending journals can be cancelled");
        }
        status = Status.CANCELLED;
        decisionReason = reason;
    }

    void reversedBy(long reversalJournalId) {
        requireStatus(Status.POSTED);
        if (reversedById != null) {
            throw new Errors.Conflict("ALREADY_REVERSED", "Journal is already reversed");
        }
        reversedById = reversalJournalId;
        status = Status.REVERSED;
    }

    void markReversalOf(long originalId) {
        this.reversalOfId = originalId;
    }

    /** The source document's preparer and approver and their times, before the journal is first saved (TOR 1.7). */
    void sourceApproval(Long preparedBy, Instant preparedAt, Long approvedBy, Instant approvedAt) {
        this.sourcePreparedBy = preparedBy;
        this.sourcePreparedAt = preparedAt;
        this.sourceApprovedBy = approvedBy;
        this.sourceApprovedAt = approvedAt;
    }

    Long getSourcePreparedBy() {
        return sourcePreparedBy;
    }

    Instant getSourcePreparedAt() {
        return sourcePreparedAt;
    }

    Long getSourceApprovedBy() {
        return sourceApprovedBy;
    }

    Instant getSourceApprovedAt() {
        return sourceApprovedAt;
    }

    private void requireStatus(Status expected) {
        if (status != expected) {
            throw new Errors.Conflict("JOURNAL_STATUS", "Journal is " + status + ", expected " + expected);
        }
    }

    String getJournalNo() {
        return journalNo;
    }

    Type getType() {
        return type;
    }

    String getSourceModule() {
        return sourceModule;
    }

    String getSourceRef() {
        return sourceRef;
    }

    LocalDate getDocumentDate() {
        return documentDate;
    }

    LocalDate getPostingDate() {
        return postingDate;
    }

    Long getPeriodId() {
        return periodId;
    }

    boolean isAdjustment() {
        return adjustment;
    }

    String getDescription() {
        return description;
    }

    String getCurrency() {
        return currency;
    }

    BigDecimal getTotalDebit() {
        return totalDebit;
    }

    BigDecimal getTotalCredit() {
        return totalCredit;
    }

    Status getStatus() {
        return status;
    }

    Long getPreparedBy() {
        return preparedBy;
    }

    Instant getPreparedAt() {
        return preparedAt;
    }

    Long getApprovedBy() {
        return approvedBy;
    }

    Instant getApprovedAt() {
        return approvedAt;
    }

    Instant getPostedAt() {
        return postedAt;
    }

    Long getReversalOfId() {
        return reversalOfId;
    }

    Long getReversedById() {
        return reversedById;
    }

    /**
     * Marks a journal not yet posted as an adjusting entry (a period-end adjustment) or the year-end closing entry
     * (TOR 2.1.1). Journals posted to an adjustment period and accruals are adjusting entries by themselves.
     */
    void markEntryKind(String kind) {
        if (status != Status.DRAFT && status != Status.PENDING_APPROVAL) {
            throw new Errors.Conflict("JOURNAL_STATUS", "The kind of a posted journal does not change");
        }
        if (!"REGULAR".equals(kind) && !"ADJUSTING".equals(kind) && !"CLOSING".equals(kind)) {
            throw new IllegalArgumentException("Entry kind " + kind);
        }
        this.entryKind = kind;
    }

    String getEntryKind() {
        return entryKind;
    }

    LocalDate getAutoReverseOn() {
        return autoReverseOn;
    }

    void setAutoReverseOn(LocalDate d) {
        this.autoReverseOn = d;
    }

    String getDecisionReason() {
        return decisionReason;
    }

    java.util.UUID getWorkflowInstanceId() {
        return workflowInstanceId;
    }

    void setWorkflowInstanceId(java.util.UUID id) {
        this.workflowInstanceId = id;
    }

    List<JournalLine> getLines() {
        return lines;
    }
}

@Entity
@Table(name = "journal_line", schema = "acct")
class JournalLine {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Written through {@link Journal#getLines()}; read-only here. */
    @Column(name = "journal_id", insertable = false, updatable = false)
    private Long journalId;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    @Column(name = "account_id", nullable = false, updatable = false)
    private long accountId;

    @Column(name = "fund_code", nullable = false, updatable = false, length = 30)
    private String fundCode;

    @Column(name = "org_unit_id", nullable = false, updatable = false)
    private long orgUnitId;

    @Column(name = "description", length = 1000, updatable = false)
    private String description;

    @Column(name = "debit", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal debit;

    @Column(name = "credit", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal credit;

    @Column(name = "subledger_type", length = 30, updatable = false)
    private String subledgerType;

    @Column(name = "subledger_ref", length = 100, updatable = false)
    private String subledgerRef;

    @Column(name = "fc_currency", length = 3, updatable = false)
    private String fcCurrency;

    @Column(name = "fc_debit", updatable = false, precision = 19, scale = 4)
    private BigDecimal fcDebit;

    @Column(name = "fc_credit", updatable = false, precision = 19, scale = 4)
    private BigDecimal fcCredit;

    @Column(name = "fx_rate", updatable = false, precision = 19, scale = 8)
    private BigDecimal fxRate;

    /** Administrator-defined segment values of the line (TOR 3.1, 3.6): segment code to value code (V9_5). */
    @ElementCollection(fetch = FetchType.LAZY)
    @CollectionTable(name = "journal_line_segment", schema = "acct", joinColumns = @JoinColumn(name = "journal_line_id"))
    @MapKeyColumn(name = "segment_code", length = 30)
    @Column(name = "value_code", length = 30, nullable = false)
    private java.util.Map<String, String> segments = new java.util.TreeMap<>();

    protected JournalLine() {
    }

    JournalLine(int lineNo, long accountId, String fundCode, long orgUnitId, String description,
            BigDecimal debit, BigDecimal credit, String subledgerType, String subledgerRef) {
        this.lineNo = lineNo;
        this.accountId = accountId;
        this.fundCode = fundCode;
        this.orgUnitId = orgUnitId;
        this.description = description;
        this.debit = debit;
        this.credit = credit;
        this.subledgerType = subledgerType;
        this.subledgerRef = subledgerRef;
    }

    Long getJournalId() {
        return journalId;
    }

    int getLineNo() {
        return lineNo;
    }

    long getAccountId() {
        return accountId;
    }

    String getFundCode() {
        return fundCode;
    }

    long getOrgUnitId() {
        return orgUnitId;
    }

    String getDescription() {
        return description;
    }

    BigDecimal getDebit() {
        return debit;
    }

    BigDecimal getCredit() {
        return credit;
    }

    String getSubledgerType() {
        return subledgerType;
    }

    /** Records the foreign amount and the rate the PHP amount was computed with (revaluation lines: zero foreign amounts). */
    JournalLine foreign(String currency, BigDecimal debit, BigDecimal credit, BigDecimal rate) {
        this.fcCurrency = currency;
        this.fcDebit = debit;
        this.fcCredit = credit;
        this.fxRate = rate;
        return this;
    }

    /** The same foreign amounts on a copy of this line (Dr/Cr swapped when {@code swap}). */
    JournalLine foreignFrom(JournalLine other, boolean swap) {
        segments.putAll(other.segments); // the copy or reversal keeps the segment values too
        return other.fcCurrency == null ? this
                : foreign(other.fcCurrency, swap ? other.fcCredit : other.fcDebit, swap ? other.fcDebit : other.fcCredit, other.fxRate);
    }

    /** Sets the segment values of a new line (never of a saved one: those are immutable once submitted). */
    JournalLine segments(java.util.Map<String, String> values) {
        if (values != null) {
            segments.putAll(values);
        }
        return this;
    }

    java.util.Map<String, String> getSegments() {
        return java.util.Collections.unmodifiableMap(segments);
    }

    String getFcCurrency() {
        return fcCurrency;
    }

    BigDecimal getFcDebit() {
        return fcDebit;
    }

    BigDecimal getFcCredit() {
        return fcCredit;
    }

    BigDecimal getFxRate() {
        return fxRate;
    }

    String getSubledgerRef() {
        return subledgerRef;
    }
}

@Entity
@Table(name = "year_end_request", schema = "acct")
class YearEndRequest extends BaseEntity {

    enum Status { PENDING_APPROVAL, APPLIED, REJECTED, WITHDRAWN }

    @Column(name = "year_no", nullable = false, updatable = false)
    private int yearNo;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private Status status = Status.PENDING_APPROVAL;

    @Column(name = "reason", nullable = false, updatable = false, length = 1000)
    private String reason;

    @Column(name = "requested_by", nullable = false, updatable = false)
    private long requestedBy;

    @Column(name = "requested_at", nullable = false, updatable = false)
    private Instant requestedAt;

    @Column(name = "decided_by")
    private Long decidedBy;

    @Column(name = "decided_at")
    private Instant decidedAt;

    protected YearEndRequest() {
    }

    YearEndRequest(int yearNo, String reason, long by, Instant now) {
        this.yearNo = yearNo;
        this.reason = reason;
        this.requestedBy = by;
        this.requestedAt = now;
    }

    void decide(Status outcome, Long by, Instant now) {
        if (status != Status.PENDING_APPROVAL) {
            throw new Errors.Conflict("YEAR_END_STATUS", "Request is already " + status);
        }
        status = outcome;
        decidedBy = by;
        decidedAt = now;
    }

    int getYearNo() {
        return yearNo;
    }

    Status getStatus() {
        return status;
    }

    String getReason() {
        return reason;
    }

    long getRequestedBy() {
        return requestedBy;
    }
}

@Entity
@Table(name = "recurring_journal", schema = "acct")
class RecurringJournal extends BaseEntity {

    enum Frequency { MONTHLY, QUARTERLY, ANNUALLY }

    @Column(name = "name", nullable = false, length = 200)
    private String name;

    @Column(name = "description", nullable = false, length = 2000)
    private String description;

    @Column(name = "owner_id", nullable = false, updatable = false)
    private long ownerId;

    @Enumerated(EnumType.STRING)
    @Column(name = "frequency", nullable = false, length = 10)
    private Frequency frequency;

    @Column(name = "next_run_date", nullable = false)
    private LocalDate nextRunDate;

    @Column(name = "end_date")
    private LocalDate endDate;

    @Column(name = "active", nullable = false)
    private boolean active = true;

    @Column(name = "lines_json", nullable = false)
    private String linesJson;

    @Column(name = "last_journal_id")
    private Long lastJournalId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected RecurringJournal() {
    }

    RecurringJournal(String name, String description, long ownerId, Frequency frequency, LocalDate firstRun, LocalDate endDate,
            String linesJson, Instant now) {
        this.name = name;
        this.description = description;
        this.ownerId = ownerId;
        this.frequency = frequency;
        this.nextRunDate = firstRun;
        this.endDate = endDate;
        this.linesJson = linesJson;
        this.createdAt = now;
    }

    /** Records a run and schedules the next one; deactivates after the end date. */
    void ran(long journalId) {
        lastJournalId = journalId;
        nextRunDate = switch (frequency) {
            case MONTHLY -> nextRunDate.plusMonths(1);
            case QUARTERLY -> nextRunDate.plusMonths(3);
            case ANNUALLY -> nextRunDate.plusYears(1);
        };
        if (endDate != null && nextRunDate.isAfter(endDate)) {
            active = false;
        }
    }

    void deactivate() {
        active = false;
    }

    /** Changes future runs; drafts already created are not touched. */
    void edit(String name, String description, Frequency frequency, LocalDate nextRun, LocalDate endDate, String linesJson) {
        if (!active) {
            throw new Errors.Conflict("TEMPLATE_STOPPED", "A stopped template cannot be changed; create a new one");
        }
        this.name = name;
        this.description = description;
        this.frequency = frequency;
        this.nextRunDate = nextRun;
        this.endDate = endDate;
        this.linesJson = linesJson;
    }

    String getName() {
        return name;
    }

    String getDescription() {
        return description;
    }

    long getOwnerId() {
        return ownerId;
    }

    Frequency getFrequency() {
        return frequency;
    }

    LocalDate getNextRunDate() {
        return nextRunDate;
    }

    LocalDate getEndDate() {
        return endDate;
    }

    boolean isActive() {
        return active;
    }

    String getLinesJson() {
        return linesJson;
    }

    Long getLastJournalId() {
        return lastJournalId;
    }
}

@Entity
@Table(name = "posting_rule", schema = "acct")
class PostingRule extends BaseEntity {

    enum Status { PENDING_APPROVAL, APPROVED, REJECTED, WITHDRAWN }

    @Column(name = "event_type", nullable = false, updatable = false, length = 40)
    private String eventType;

    @Column(name = "account_role", nullable = false, updatable = false, length = 40)
    private String accountRole;

    @Column(name = "fund_code", updatable = false, length = 30)
    private String fundCode;

    @Column(name = "subtype", updatable = false, length = 40)
    private String subtype;

    @Column(name = "account_code", nullable = false, updatable = false, length = 50)
    private String accountCode;

    @Column(name = "description", updatable = false, length = 300)
    private String description;

    @Column(name = "effective_from", nullable = false, updatable = false)
    private LocalDate effectiveFrom;

    @Column(name = "effective_to")
    private LocalDate effectiveTo;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private Status status = Status.PENDING_APPROVAL;

    @Column(name = "reason", nullable = false, updatable = false, length = 1000)
    private String reason;

    @Column(name = "requested_by", nullable = false, updatable = false)
    private long requestedBy;

    @Column(name = "requested_at", nullable = false, updatable = false)
    private Instant requestedAt;

    @Column(name = "decided_by")
    private Long decidedBy;

    @Column(name = "decided_at")
    private Instant decidedAt;

    protected PostingRule() {
    }

    PostingRule(String eventType, String accountRole, String fundCode, String subtype, String accountCode, String description,
            LocalDate effectiveFrom, String reason, long by, Instant now) {
        this.eventType = eventType;
        this.accountRole = accountRole;
        this.fundCode = fundCode;
        this.subtype = subtype;
        this.accountCode = accountCode;
        this.description = description;
        this.effectiveFrom = effectiveFrom;
        this.reason = reason;
        this.requestedBy = by;
        this.requestedAt = now;
    }

    void decide(Status outcome, Long by, Instant now) {
        if (status != Status.PENDING_APPROVAL) {
            throw new Errors.Conflict("RULE_STATUS", "Rule is already " + status);
        }
        status = outcome;
        decidedBy = by;
        decidedAt = now;
    }

    void endOn(LocalDate last) {
        effectiveTo = last;
    }

    boolean sameKey(PostingRule o) {
        return eventType.equals(o.eventType) && accountRole.equals(o.accountRole)
                && java.util.Objects.equals(fundCode, o.fundCode) && java.util.Objects.equals(subtype, o.subtype);
    }

    String getEventType() {
        return eventType;
    }

    String getAccountRole() {
        return accountRole;
    }

    String getFundCode() {
        return fundCode;
    }

    String getSubtype() {
        return subtype;
    }

    String getAccountCode() {
        return accountCode;
    }

    String getDescription() {
        return description;
    }

    LocalDate getEffectiveFrom() {
        return effectiveFrom;
    }

    LocalDate getEffectiveTo() {
        return effectiveTo;
    }

    Status getStatus() {
        return status;
    }

    String getReason() {
        return reason;
    }
}
