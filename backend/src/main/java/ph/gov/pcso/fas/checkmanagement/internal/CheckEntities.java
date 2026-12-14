package ph.gov.pcso.fas.checkmanagement.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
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

/** Check disbursement entities (chk schema, V3_1). */
final class CheckEntities {
    private CheckEntities() {
    }
}

@Entity
@Table(name = "check_booklet", schema = "chk")
class CheckBooklet extends BaseEntity {

    @Column(name = "bank_account_id", nullable = false, updatable = false)
    private long bankAccountId;
    @Column(name = "first_no", nullable = false, updatable = false)
    private long firstNo;
    @Column(name = "last_no", nullable = false, updatable = false)
    private long lastNo;
    @Column(name = "next_no", nullable = false)
    private long nextNo;
    @Column(name = "digits", nullable = false, updatable = false)
    private int digits;
    @Column(name = "status", nullable = false, length = 10)
    private String status = "ACTIVE";
    @Column(name = "created_by", nullable = false, updatable = false)
    private long createdBy;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected CheckBooklet() {
    }

    CheckBooklet(long bankAccountId, long firstNo, long lastNo, int digits, long by, Instant now) {
        this.bankAccountId = bankAccountId;
        this.firstNo = firstNo;
        this.lastNo = lastNo;
        this.nextNo = firstNo;
        this.digits = digits;
        this.createdBy = by;
        this.createdAt = now;
    }

    /** Takes the next check number, in order, never reused. */
    String take() {
        if (!"ACTIVE".equals(status) || nextNo > lastNo) {
            throw new IllegalStateException("Booklet is used up");
        }
        var n = String.format("%0" + digits + "d", nextNo);
        nextNo++;
        if (nextNo > lastNo) {
            status = "USED_UP";
        }
        return n;
    }

    long getBankAccountId() {
        return bankAccountId;
    }

    long getFirstNo() {
        return firstNo;
    }

    long getLastNo() {
        return lastNo;
    }

    long getNextNo() {
        return nextNo;
    }

    int getDigits() {
        return digits;
    }

    String getStatus() {
        return status;
    }
}

@Entity
@Table(name = "`check`", schema = "chk") // quoted: CHECK is a reserved word
class Check extends BaseEntity {

    enum Status { PREPARED, PARTLY_SIGNED, AVAILABLE, RELEASED, CANCEL_PENDING, CANCELLED, STALE_PENDING, STALE }

    @Column(name = "check_no", nullable = false, updatable = false, length = 20)
    private String checkNo;
    @Column(name = "bank_account_id", nullable = false, updatable = false)
    private long bankAccountId;
    @Column(name = "booklet_id", nullable = false, updatable = false)
    private long bookletId;
    @Column(name = "dv_id", nullable = false, updatable = false)
    private long dvId;
    @Column(name = "payee_name", nullable = false, updatable = false, length = 300)
    private String payeeName;
    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal amount;
    @Column(name = "check_date", nullable = false, updatable = false)
    private LocalDate checkDate;
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private Status status = Status.PREPARED;
    @Column(name = "prepared_by", nullable = false, updatable = false)
    private long preparedBy;
    @Column(name = "prepared_at", nullable = false, updatable = false)
    private Instant preparedAt;
    @Column(name = "signed1_by")
    private Long signed1By;
    @Column(name = "signed1_at")
    private Instant signed1At;
    @Column(name = "signed2_by")
    private Long signed2By;
    @Column(name = "signed2_at")
    private Instant signed2At;
    @Column(name = "signed3_by")
    private Long signed3By;
    @Column(name = "signed3_at")
    private Instant signed3At;
    @Column(name = "released_at")
    private Instant releasedAt;
    @Column(name = "released_by")
    private Long releasedBy;
    @Column(name = "released_to", length = 300)
    private String releasedTo;
    @Column(name = "journal_id", nullable = false, updatable = false)
    private UUID journalId;
    @Column(name = "cancel_journal_id")
    private UUID cancelJournalId;
    @Column(name = "stale_journal_id")
    private UUID staleJournalId;
    @Column(name = "status_reason", length = 1000)
    private String statusReason;
    /** Why an unreleased check was taken back (TOR 10.1.14(6)): SPOILED, RETURNED or CANCELLED. */
    @Column(name = "cancel_kind", length = 10)
    private String cancelKind;
    @Column(name = "cleared_on")
    private LocalDate clearedOn;
    @Column(name = "cleared_line")
    private UUID clearedLine;
    @Column(name = "currency_code", updatable = false, length = 3)
    private String currencyCode;
    @Column(name = "fc_amount", updatable = false, precision = 19, scale = 4)
    private BigDecimal fcAmount;
    @Column(name = "fx_rate", updatable = false, precision = 19, scale = 8)
    private BigDecimal fxRate;
    @Column(name = "fx_rate_reason", updatable = false, length = 500)
    private String fxRateReason;
    @Column(name = "realized_fx", updatable = false, precision = 19, scale = 4)
    private BigDecimal realizedFx;

    protected Check() {
    }

    /**
     * A check paying a foreign-currency voucher (TOR 1.14): its foreign amount, the settlement rate (pesos per unit) and
     * the realized exchange gain (+) or loss (-) posted with it; {@code amount} stays the peso book amount.
     */
    Check foreign(String currency, BigDecimal foreignAmount, BigDecimal rate, String reason, BigDecimal realized) {
        currencyCode = currency;
        fcAmount = foreignAmount;
        fxRate = rate;
        fxRateReason = reason;
        realizedFx = realized;
        return this;
    }

    String getCurrencyCode() {
        return currencyCode == null ? null : currencyCode.trim();
    }

    BigDecimal getFcAmount() {
        return fcAmount;
    }

    BigDecimal getFxRate() {
        return fxRate;
    }

    String getFxRateReason() {
        return fxRateReason;
    }

    BigDecimal getRealizedFx() {
        return realizedFx;
    }

    Check(String checkNo, long bankAccountId, long bookletId, long dvId, String payeeName, BigDecimal amount, LocalDate checkDate,
            long preparedBy, Instant now, UUID journalId) {
        this.checkNo = checkNo;
        this.bankAccountId = bankAccountId;
        this.bookletId = bookletId;
        this.dvId = dvId;
        this.payeeName = payeeName;
        this.amount = amount;
        this.checkDate = checkDate;
        this.preparedBy = preparedBy;
        this.preparedAt = now;
        this.journalId = journalId;
    }

    /**
     * A signature by level 1 (countersign), 2 (principal) or 3 (third signatory, above the amount PCSO sets), as decided
     * through the check-signing workflow (increment 72); the check is available once that workflow is approved
     * ({@link #signaturesComplete()}), TOR 15.17. Each signatory is a different person, other than the preparer.
     */
    void sign(int level, long by, Instant now) {
        if (status != Status.PREPARED && status != Status.PARTLY_SIGNED) {
            throw new Errors.Conflict("CHECK_STATUS", "Check " + checkNo + " is " + status + " and cannot be signed");
        }
        if (by == preparedBy) {
            throw new Errors.SodViolation("SOD-04", "The preparer of a check cannot sign it");
        }
        var already = level == 1 ? signed1By : level == 2 ? signed2By : signed3By;
        if (already != null) {
            throw new Errors.Conflict("ALREADY_SIGNED", "Check " + checkNo + " already has signature " + level);
        }
        for (var other : new Long[] {signed1By, signed2By, signed3By}) {
            if (other != null && other == by) {
                throw new Errors.SodViolation("SOD-04", "Each signature on a check is by a different person");
            }
        }
        switch (level) {
            case 1 -> {
                signed1By = by;
                signed1At = now;
            }
            case 2 -> {
                signed2By = by;
                signed2At = now;
            }
            default -> {
                signed3By = by;
                signed3At = now;
            }
        }
        status = Status.PARTLY_SIGNED;
    }

    /** Every signature the check's amount needs is on it. */
    void signaturesComplete() {
        if (status != Status.PARTLY_SIGNED && status != Status.PREPARED) {
            throw new Errors.Conflict("CHECK_STATUS", "Check " + checkNo + " is " + status + " and cannot become available");
        }
        status = Status.AVAILABLE;
    }

    void release(long by, String to, Instant now) {
        if (status != Status.AVAILABLE) {
            throw new Errors.Conflict("CHECK_STATUS", "Check " + checkNo + " is " + status + "; only a fully signed check is released");
        }
        status = Status.RELEASED;
        releasedBy = by;
        releasedTo = to;
        releasedAt = now;
    }

    Status cancelRequested(String reason) {
        return cancelRequested(reason, "CANCELLED");
    }

    /** {@code kind}: SPOILED (the form is voided), RETURNED (returned unreleased) or CANCELLED (TOR 10.1.14(6)). */
    Status cancelRequested(String reason, String kind) {
        if (status != Status.PREPARED && status != Status.PARTLY_SIGNED && status != Status.AVAILABLE) {
            throw new Errors.Conflict("CHECK_STATUS", "Check " + checkNo + " is " + status + "; only an unreleased check is cancelled");
        }
        var before = status;
        status = Status.CANCEL_PENDING;
        statusReason = reason;
        cancelKind = kind;
        return before;
    }

    /** The cancellation was not approved: the check is back where it was and is no longer spoiled, returned or cancelled. */
    void cancelRefused(Status back) {
        status = back;
        cancelKind = null;
    }

    String getCancelKind() {
        return cancelKind;
    }

    /** Increment 110 (TOR 15.10): a released check returned uncashed is voided, with approval; refused once the bank paid it. */
    void voidRequested(String reason) {
        if (status != Status.RELEASED) {
            throw new Errors.Conflict("CHECK_STATUS", "Check " + checkNo + " is " + status + "; only a released check is voided this way");
        }
        if (clearedOn != null) {
            throw new Errors.Conflict("CHECK_CLEARED", "Check " + checkNo + " was paid by the bank on " + clearedOn + "; it cannot be voided");
        }
        status = Status.CANCEL_PENDING;
        statusReason = reason;
        cancelKind = "VOIDED";
    }

    void staleRequested(String reason) {
        if (status != Status.RELEASED) {
            throw new Errors.Conflict("CHECK_STATUS", "Only a released check can become stale");
        }
        status = Status.STALE_PENDING;
        statusReason = reason;
    }

    /** The bank paid the check (bank reconciliation). */
    void cleared(LocalDate on, UUID line) {
        if (clearedOn != null) {
            throw new Errors.Conflict("CHECK_CLEARED", "Check " + checkNo + " was already cleared on " + clearedOn);
        }
        if (status == Status.CANCELLED || status == Status.CANCEL_PENDING || status == Status.STALE) {
            throw new Errors.Conflict("CHECK_STATUS", "Check " + checkNo + " is " + status + "; the bank should not have paid it");
        }
        clearedOn = on;
        clearedLine = line;
    }

    /** The statement line that cleared it was unmatched (bank reconciliation correction). */
    void uncleared() {
        clearedOn = null;
        clearedLine = null;
    }

    LocalDate getClearedOn() {
        return clearedOn;
    }

    void moveTo(Status next) {
        status = next;
    }

    void cancelled(UUID reversal) {
        status = Status.CANCELLED;
        cancelJournalId = reversal;
    }

    void stale(UUID journal) {
        status = Status.STALE;
        staleJournalId = journal;
    }

    String getCheckNo() {
        return checkNo;
    }

    long getBankAccountId() {
        return bankAccountId;
    }

    long getDvId() {
        return dvId;
    }

    String getPayeeName() {
        return payeeName;
    }

    BigDecimal getAmount() {
        return amount;
    }

    LocalDate getCheckDate() {
        return checkDate;
    }

    Status getStatus() {
        return status;
    }

    long getPreparedBy() {
        return preparedBy;
    }

    Instant getPreparedAt() {
        return preparedAt;
    }

    Long getSigned1By() {
        return signed1By;
    }

    Long getSigned2By() {
        return signed2By;
    }

    Instant getReleasedAt() {
        return releasedAt;
    }

    String getReleasedTo() {
        return releasedTo;
    }

    UUID getJournalId() {
        return journalId;
    }

    String getStatusReason() {
        return statusReason;
    }

    Instant getSigned1At() {
        return signed1At;
    }

    Instant getSigned2At() {
        return signed2At;
    }

    Long getSigned3By() {
        return signed3By;
    }

    Instant getSigned3At() {
        return signed3At;
    }
}

interface CheckBookletRepository extends JpaRepository<CheckBooklet, Long> {
    /** Locking the bank account's active booklet serializes check preparation per account (TOR 15.18). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from CheckBooklet b where b.bankAccountId = :bank and b.status = 'ACTIVE' order by b.firstNo")
    List<CheckBooklet> lockActive(@Param("bank") long bankAccountId);

    List<CheckBooklet> findByBankAccountIdOrderByFirstNoAsc(long bankAccountId);
}

interface CheckRepository extends JpaRepository<Check, Long> {
    Optional<Check> findByPublicId(UUID id);

    Optional<Check> findByClearedLine(UUID line);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Check c where c.publicId = :id")
    Optional<Check> lockByPublicId(@Param("id") UUID id);

    @Query("""
            select c from Check c
            where (:status is null or c.status = :status) and (:bank is null or c.bankAccountId = :bank)
              and c.checkDate between :from and :to order by c.checkDate desc, c.id desc
            """)
    List<Check> search(@Param("status") Check.Status status, @Param("bank") Long bank, @Param("from") LocalDate from,
            @Param("to") LocalDate to, org.springframework.data.domain.Pageable page);

    /** As {@link #search}, limited to the bank accounts {@code banks} (a branch user's, Inc 164); {@code banks} not empty. */
    @Query("""
            select c from Check c
            where (:status is null or c.status = :status) and (:bank is null or c.bankAccountId = :bank) and c.bankAccountId in :banks
              and c.checkDate between :from and :to order by c.checkDate desc, c.id desc
            """)
    List<Check> searchIn(@Param("status") Check.Status status, @Param("bank") Long bank, @Param("banks") java.util.Collection<Long> banks,
            @Param("from") LocalDate from, @Param("to") LocalDate to, org.springframework.data.domain.Pageable page);

    @Query("""
            select c from Check c where c.bankAccountId = :bank and c.clearedOn is null and c.checkDate <= :d
              and c.status in ('PREPARED', 'PARTLY_SIGNED', 'AVAILABLE', 'RELEASED', 'STALE_PENDING') order by c.checkDate, c.checkNo
            """)
    List<Check> outstanding(@Param("bank") long bank, @Param("d") LocalDate asOf);

    @Query("""
            select c from Check c where c.bankAccountId = :bank
              and (c.checkDate = :d or c.clearedOn = :d or (c.releasedAt >= :from and c.releasedAt < :to)) order by c.checkNo
            """)
    List<Check> dayActivity(@Param("bank") long bank, @Param("d") LocalDate day, @Param("from") java.time.Instant from,
            @Param("to") java.time.Instant to);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Check c where c.bankAccountId = :bank and c.checkNo = :no")
    Optional<Check> lockByNumber(@Param("bank") long bank, @Param("no") String checkNo);

    @Query("select coalesce(sum(c.amount), 0) from Check c where c.bankAccountId = :bank and c.status in :statuses")
    BigDecimal total(@Param("bank") long bank, @Param("statuses") List<Check.Status> statuses);
}
