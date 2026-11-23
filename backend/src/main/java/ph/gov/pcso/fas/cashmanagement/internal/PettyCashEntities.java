package ph.gov.pcso.fas.cashmanagement.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.LockModeType;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.persistence.BaseEntity;

/** Petty cash entities (cash schema, V3_2). */
final class PettyCashEntities {
    private PettyCashEntities() {
    }
}

@Entity
@Table(name = "petty_cash_fund", schema = "cash")
class PettyCashFund extends BaseEntity {
    @Column(name = "code", nullable = false, unique = true, updatable = false, length = 30)
    private String code;
    @Column(name = "name", nullable = false, length = 200)
    private String name;
    @Column(name = "fund_code", nullable = false, updatable = false, length = 30)
    private String fundCode;
    @Column(name = "org_unit_id", nullable = false, updatable = false)
    private long orgUnitId;
    @Column(name = "custodian_id", nullable = false)
    private long custodianId;
    @Column(name = "payee_supplier_id", nullable = false)
    private long payeeSupplierId;
    @Column(name = "gl_account_code", nullable = false, updatable = false, length = 50)
    private String glAccountCode;
    @Column(name = "imprest_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal imprestAmount;
    @Column(name = "status", nullable = false, length = 10)
    private String status = "ACTIVE";
    @Column(name = "created_by", nullable = false, updatable = false)
    private long createdBy;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected PettyCashFund() {
    }

    PettyCashFund(String code, String name, String fundCode, long orgUnitId, long custodianId, long payeeSupplierId, String glAccountCode,
            BigDecimal imprest, long by, Instant now) {
        this.code = code;
        this.name = name;
        this.fundCode = fundCode;
        this.orgUnitId = orgUnitId;
        this.custodianId = custodianId;
        this.payeeSupplierId = payeeSupplierId;
        this.glAccountCode = glAccountCode;
        this.imprestAmount = imprest;
        this.createdBy = by;
        this.createdAt = now;
    }

    boolean active() {
        return "ACTIVE".equals(status);
    }

    String getCode() {
        return code;
    }

    String getName() {
        return name;
    }

    String getFundCode() {
        return fundCode;
    }

    long getOrgUnitId() {
        return orgUnitId;
    }

    long getCustodianId() {
        return custodianId;
    }

    long getPayeeSupplierId() {
        return payeeSupplierId;
    }

    String getGlAccountCode() {
        return glAccountCode;
    }

    BigDecimal getImprestAmount() {
        return imprestAmount;
    }

    String getStatus() {
        return status;
    }
}

@Entity
@Table(name = "petty_cash_voucher", schema = "cash")
class PettyCashVoucher extends BaseEntity {

    enum Status { ISSUED, REPLENISHMENT_PENDING, REPLENISHED, CANCELLED }

    @Column(name = "pcv_no", nullable = false, unique = true, updatable = false, length = 60)
    private String pcvNo;
    @Column(name = "number_allocation_id", nullable = false, updatable = false)
    private UUID numberAllocationId;
    @Column(name = "fund_id", nullable = false, updatable = false)
    private long fundId;
    @Column(name = "pcv_date", nullable = false, updatable = false)
    private LocalDate pcvDate;
    @Column(name = "payee", nullable = false, updatable = false, length = 300)
    private String payee;
    @Column(name = "purpose", nullable = false, updatable = false, length = 1000)
    private String purpose;
    @Column(name = "account_code", nullable = false, updatable = false, length = 50)
    private String accountCode;
    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal amount;
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 25)
    private Status status = Status.ISSUED;
    @Column(name = "replenishment_dv")
    private UUID replenishmentDv;
    @Column(name = "issued_by", nullable = false, updatable = false)
    private long issuedBy;
    @Column(name = "issued_at", nullable = false, updatable = false)
    private Instant issuedAt;
    @Column(name = "cancel_reason", length = 1000)
    private String cancelReason;

    protected PettyCashVoucher() {
    }

    PettyCashVoucher(String pcvNo, UUID allocation, long fundId, LocalDate date, String payee, String purpose, String accountCode,
            BigDecimal amount, long by, Instant now) {
        this.pcvNo = pcvNo;
        this.numberAllocationId = allocation;
        this.fundId = fundId;
        this.pcvDate = date;
        this.payee = payee;
        this.purpose = purpose;
        this.accountCode = accountCode;
        this.amount = amount;
        this.issuedBy = by;
        this.issuedAt = now;
    }

    void replenishing(UUID dv) {
        require(Status.ISSUED);
        status = Status.REPLENISHMENT_PENDING;
        replenishmentDv = dv;
    }

    void replenished() {
        require(Status.REPLENISHMENT_PENDING);
        status = Status.REPLENISHED;
    }

    void replenishmentWithdrawn() {
        require(Status.REPLENISHMENT_PENDING);
        status = Status.ISSUED;
        replenishmentDv = null;
    }

    void cancel(String reason) {
        require(Status.ISSUED);
        status = Status.CANCELLED;
        cancelReason = reason;
    }

    private void require(Status s) {
        if (status != s) {
            throw new Errors.Conflict("PCV_STATUS", "Petty cash voucher " + pcvNo + " is " + status);
        }
    }

    String getPcvNo() {
        return pcvNo;
    }

    UUID getNumberAllocationId() {
        return numberAllocationId;
    }

    long getFundId() {
        return fundId;
    }

    LocalDate getPcvDate() {
        return pcvDate;
    }

    String getPayee() {
        return payee;
    }

    String getPurpose() {
        return purpose;
    }

    String getAccountCode() {
        return accountCode;
    }

    BigDecimal getAmount() {
        return amount;
    }

    Status getStatus() {
        return status;
    }

    UUID getReplenishmentDv() {
        return replenishmentDv;
    }

    String getCancelReason() {
        return cancelReason;
    }
}

interface PettyCashFundRepository extends JpaRepository<PettyCashFund, Long> {
    Optional<PettyCashFund> findByPublicId(UUID id);

    Optional<PettyCashFund> findByCode(String code);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select f from PettyCashFund f where f.publicId = :id")
    Optional<PettyCashFund> lockByPublicId(@Param("id") UUID id);

    List<PettyCashFund> findAllByOrderByCodeAsc();
}

interface PettyCashVoucherRepository extends JpaRepository<PettyCashVoucher, Long> {
    Optional<PettyCashVoucher> findByPublicId(UUID id);

    List<PettyCashVoucher> findByFundIdOrderByPcvDateAscIdAsc(long fundId);

    List<PettyCashVoucher> findByFundIdAndStatusOrderByPcvDateAscIdAsc(long fundId, PettyCashVoucher.Status status);

    List<PettyCashVoucher> findByReplenishmentDv(UUID dv);

    @Query("""
            select coalesce(sum(v.amount), 0) from PettyCashVoucher v
            where v.fundId = :fund and v.pcvDate <= :d and v.status in :statuses
            """)
    BigDecimal total(@Param("fund") long fund, @Param("d") LocalDate asOf, @Param("statuses") Collection<PettyCashVoucher.Status> statuses);
}
