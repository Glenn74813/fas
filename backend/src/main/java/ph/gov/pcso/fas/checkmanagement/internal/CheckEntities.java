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
    @Column(name = "cleared_on")
    private LocalDate clearedOn;
    @Column(name = "cleared_line")
    private UUID clearedLine;

    protected Check() {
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

    /** Signature by level 1 (countersign) or 2 (principal); available once both have signed (TOR 15.17). */
    void sign(int level, long by, Instant now) {
        if (status != Status.PREPARED && status != Status.PARTLY_SIGNED) {
            throw new Errors.Conflict("CHECK_STATUS", "Check " + checkNo + " is " + status + " and cannot be signed");
        }
        if (by == preparedBy) {
            throw new Errors.SodViolation("SOD-04", "The preparer of a check cannot sign it");
        }
        if (level == 1) {
            if (signed1By != null) {
                throw new Errors.Conflict("ALREADY_SIGNED", "Check " + checkNo + " already has its first signature");
            }
            if (signed2By != null && signed2By == by) {
                throw new Errors.SodViolation("SOD-04", "The two signatures must be by different people");
            }
            signed1By = by;
            signed1At = now;
        } else {
            if (signed2By != null) {
                throw new Errors.Conflict("ALREADY_SIGNED", "Check " + checkNo + " already has its principal signature");
            }
            if (signed1By != null && signed1By == by) {
                throw new Errors.SodViolation("SOD-04", "The two signatures must be by different people");
            }
            signed2By = by;
            signed2At = now;
        }
        status = signed1By != null && signed2By != null ? Status.AVAILABLE : Status.PARTLY_SIGNED;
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
        if (status != Status.PREPARED && status != Status.PARTLY_SIGNED && status != Status.AVAILABLE) {
            throw new Errors.Conflict("CHECK_STATUS", "Check " + checkNo + " is " + status + "; only an unreleased check is cancelled");
        }
        var before = status;
        status = Status.CANCEL_PENDING;
        statusReason = reason;
        return before;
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

    @Query("""
            select c from Check c where c.bankAccountId = :bank and c.clearedOn is null and c.checkDate <= :d
              and c.status in ('PREPARED', 'PARTLY_SIGNED', 'AVAILABLE', 'RELEASED', 'STALE_PENDING') order by c.checkDate, c.checkNo
            """)
    List<Check> outstanding(@Param("bank") long bank, @Param("d") LocalDate asOf);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Check c where c.bankAccountId = :bank and c.checkNo = :no")
    Optional<Check> lockByNumber(@Param("bank") long bank, @Param("no") String checkNo);

    @Query("select coalesce(sum(c.amount), 0) from Check c where c.bankAccountId = :bank and c.status in :statuses")
    BigDecimal total(@Param("bank") long bank, @Param("statuses") List<Check.Status> statuses);
}
