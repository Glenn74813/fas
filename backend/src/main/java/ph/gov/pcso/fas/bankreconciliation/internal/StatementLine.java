package ph.gov.pcso.fas.bankreconciliation.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.LockModeType;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.persistence.BaseEntity;

/** One line of a bank statement (brec schema, V3_2). */
@Entity
@Table(name = "statement_line", schema = "brec")
class StatementLine extends BaseEntity {

    @Column(name = "bank_account_id", nullable = false, updatable = false)
    private long bankAccountId;
    @Column(name = "txn_date", nullable = false, updatable = false)
    private LocalDate txnDate;
    @Column(name = "description", updatable = false, length = 500)
    private String description;
    @Column(name = "reference", updatable = false, length = 60)
    private String reference;
    @Column(name = "debit", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal debit;
    @Column(name = "credit", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal credit;
    @Column(name = "balance", updatable = false, precision = 19, scale = 4)
    private BigDecimal balance;
    @Column(name = "bank_ref", nullable = false, updatable = false, length = 100)
    private String bankRef;
    @Column(name = "import_job", nullable = false, updatable = false, length = 40)
    private String importJob;
    @Column(name = "status", nullable = false, length = 10)
    private String status = "UNMATCHED";
    @Column(name = "match_kind", length = 10)
    private String matchKind;
    @Column(name = "match_ref", length = 100)
    private String matchRef;
    @Column(name = "match_note", length = 1000)
    private String matchNote;
    @Column(name = "matched_by")
    private Long matchedBy;
    @Column(name = "matched_at")
    private Instant matchedAt;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "unmatched_by")
    private Long unmatchedBy;

    @Column(name = "unmatched_at")
    private Instant unmatchedAt;

    @Column(name = "unmatch_reason", length = 500)
    private String unmatchReason;

    /** A bank-side item booked by an adjusting journal prepared here (TOR 18; GAM): its kind, the account and the journal. */
    @Column(name = "adjusting_kind", length = 12)
    private String adjustingKind;

    @Column(name = "adjusting_account", length = 50)
    private String adjustingAccount;

    @Column(name = "adjusting_journal_id")
    private java.util.UUID adjustingJournalId;

    void adjusting(String kind, String account, java.util.UUID journalId) {
        if (!"UNMATCHED".equals(status)) {
            throw new ph.gov.pcso.fas.shared.error.Errors.Conflict("LINE_MATCHED", "Only an unmatched line is booked by an adjusting journal");
        }
        this.adjustingKind = kind;
        this.adjustingAccount = account;
        this.adjustingJournalId = journalId;
    }

    String getAdjustingKind() {
        return adjustingKind;
    }

    String getAdjustingAccount() {
        return adjustingAccount;
    }

    java.util.UUID getAdjustingJournalId() {
        return adjustingJournalId;
    }

    protected StatementLine() {
    }

    StatementLine(long bankAccountId, LocalDate txnDate, String description, String reference, BigDecimal debit, BigDecimal credit,
            BigDecimal balance, String bankRef, String importJob, Instant now) {
        this.bankAccountId = bankAccountId;
        this.txnDate = txnDate;
        this.description = description;
        this.reference = reference;
        this.debit = debit;
        this.credit = credit;
        this.balance = balance;
        this.bankRef = bankRef;
        this.importJob = importJob;
        this.createdAt = now;
    }

    /** Undoes a match (a wrong automatic or manual match); the reason is kept on the line. */
    void unmatched(long by, Instant now, String reason) {
        if (!"MATCHED".equals(status)) {
            throw new Errors.Conflict("LINE_NOT_MATCHED", "This statement line is not matched");
        }
        status = "UNMATCHED";
        matchKind = null;
        matchRef = null;
        matchNote = null;
        matchedBy = null;
        matchedAt = null;
        unmatchedBy = by;
        unmatchedAt = now;
        unmatchReason = reason;
    }

    String getUnmatchReason() {
        return unmatchReason;
    }

    void matched(String kind, String ref, String note, Long by, Instant now) {
        if (!"UNMATCHED".equals(status)) {
            throw new Errors.Conflict("LINE_MATCHED", "This statement line is already matched (" + matchKind + " " + matchRef + ")");
        }
        status = "MATCHED";
        matchKind = kind;
        matchRef = ref;
        matchNote = note;
        matchedBy = by;
        matchedAt = now;
    }

    /** A credit not yet matched to anything (e.g. a gateway payout waiting for its settlement report). */
    boolean isUnmatchedCredit() {
        return !isDebit() && "UNMATCHED".equals(status) && adjustingJournalId == null;
    }

    boolean isDebit() {
        return debit.signum() > 0;
    }

    BigDecimal amount() {
        return isDebit() ? debit : credit;
    }

    long getBankAccountId() {
        return bankAccountId;
    }

    LocalDate getTxnDate() {
        return txnDate;
    }

    String getDescription() {
        return description;
    }

    String getReference() {
        return reference;
    }

    BigDecimal getDebit() {
        return debit;
    }

    BigDecimal getCredit() {
        return credit;
    }

    BigDecimal getBalance() {
        return balance;
    }

    String getBankRef() {
        return bankRef;
    }

    String getStatus() {
        return status;
    }

    String getMatchKind() {
        return matchKind;
    }

    String getMatchRef() {
        return matchRef;
    }

    String getMatchNote() {
        return matchNote;
    }
}

interface StatementLineRepository extends JpaRepository<StatementLine, Long> {
    Optional<StatementLine> findByPublicId(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from StatementLine l where l.publicId = :id")
    Optional<StatementLine> lockByPublicId(@Param("id") UUID id);

    boolean existsByBankAccountIdAndBankRef(long bankAccountId, String bankRef);

    @Query("""
            select l from StatementLine l where l.bankAccountId = :bank and l.txnDate between :from and :to
              and (:status is null or l.status = :status) order by l.txnDate, l.id
            """)
    List<StatementLine> search(@Param("bank") long bank, @Param("from") LocalDate from, @Param("to") LocalDate to,
            @Param("status") String status);

    @Query("select l from StatementLine l where l.bankAccountId = :bank and l.status = 'UNMATCHED' and l.txnDate <= :d order by l.txnDate, l.id")
    List<StatementLine> unmatched(@Param("bank") long bank, @Param("d") LocalDate asOf);

    /** The bank's own running balance on the last line on or before the date that carries one. */
    @Query("""
            select l from StatementLine l where l.bankAccountId = :bank and l.txnDate <= :d and l.balance is not null
            order by l.txnDate desc, l.id desc
            """)
    List<StatementLine> withBalance(@Param("bank") long bank, @Param("d") LocalDate asOf, org.springframework.data.domain.Pageable page);
}
