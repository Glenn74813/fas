package ph.gov.pcso.fas.revenueallocation.internal;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.LockModeType;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ph.gov.pcso.fas.shared.persistence.BaseEntity;

/** A PCSO game (TOR 19.4, 19.8). */
@Entity
@Table(name = "game", schema = "rev")
class Game extends BaseEntity {

    @Column(name = "code", nullable = false, updatable = false, length = 30)
    private String code;
    @Column(name = "name", nullable = false, length = 200)
    private String name;
    @Column(name = "product_line", length = 60)
    private String productLine;
    @Column(name = "active", nullable = false)
    private boolean active = true;
    @Column(name = "created_by", nullable = false, updatable = false)
    private long createdBy;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Game() {
    }

    Game(String code, String name, String productLine, long createdBy, Instant now) {
        this.code = code;
        this.name = name;
        this.productLine = productLine;
        this.createdBy = createdBy;
        this.createdAt = now;
    }

    void update(String name, String productLine, boolean active) {
        this.name = name;
        this.productLine = productLine;
        this.active = active;
    }

    String getCode() {
        return code;
    }

    String getName() {
        return name;
    }

    String getProductLine() {
        return productLine;
    }

    boolean isActive() {
        return active;
    }
}

interface GameRepository extends JpaRepository<Game, Long> {
    Optional<Game> findByCode(String code);

    Optional<Game> findByPublicId(UUID id);

    List<Game> findAllByOrderByCodeAsc();
}

/** Sales of one agent, game and draw, from a sales upload (TOR 25.1.1, 25.1.8). */
@Entity
@Table(name = "sales_line", schema = "rev")
class SalesLine extends BaseEntity {

    @Column(name = "import_job", nullable = false, updatable = false, length = 40)
    private String importJob;
    @Column(name = "business_date", nullable = false, updatable = false)
    private LocalDate businessDate;
    @Column(name = "draw_date", nullable = false, updatable = false)
    private LocalDate drawDate;
    @Column(name = "sales_type", nullable = false, updatable = false, length = 8)
    private String salesType;
    @Column(name = "game_code", nullable = false, updatable = false, length = 30)
    private String gameCode;
    @Column(name = "agent_id", nullable = false, updatable = false)
    private long agentId;
    @Column(name = "branch_unit_id", nullable = false, updatable = false)
    private long branchUnitId;
    @Column(name = "gross_sales", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal grossSales;
    @Column(name = "deductions", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal deductions;
    @Column(name = "net_due", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal netDue;
    @Column(name = "rule_version", nullable = false)
    private UUID ruleVersion;
    @Column(name = "journal_id")
    private UUID journalId;
    @Column(name = "recognized_journal_id")
    private UUID recognizedJournalId;
    @Column(name = "recognized_on")
    private LocalDate recognizedOn;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    /** Who entered or imported the line (TOR 1.8); null for lines from before it was kept. */
    @Column(name = "created_by", updatable = false)
    private Long createdBy;

    @OneToMany(cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    @JoinColumn(name = "sales_line_id", nullable = false, updatable = false)
    private List<AllocationLine> allocation = new ArrayList<>();

    protected SalesLine() {
    }

    SalesLine(String importJob, LocalDate businessDate, LocalDate drawDate, String gameCode, long agentId, long branchUnitId,
            BigDecimal grossSales, BigDecimal deductions, UUID ruleVersion, List<AllocationLine> allocation, Instant now) {
        this.importJob = importJob;
        this.businessDate = businessDate;
        this.drawDate = drawDate;
        this.salesType = drawDate.isAfter(businessDate) ? "ADVANCE" : "DRAWN";
        this.gameCode = gameCode;
        this.agentId = agentId;
        this.branchUnitId = branchUnitId;
        this.grossSales = grossSales;
        this.deductions = deductions;
        this.netDue = grossSales.subtract(deductions);
        this.ruleVersion = ruleVersion;
        this.allocation.addAll(allocation);
        this.createdAt = now;
        this.createdBy = ph.gov.pcso.fas.shared.context.RequestContext.current().actorUserId();
    }

    Long getCreatedBy() {
        return createdBy;
    }

    Instant getCreatedAt() {
        return createdAt;
    }

    /** An approved reallocation: the shares by the ratios now approved for the sales date replace the old ones. */
    void reallocated(UUID version, List<AllocationLine> shares) {
        ruleVersion = version;
        allocation.clear();
        allocation.addAll(shares);
    }

    void posted(UUID journal) {
        this.journalId = journal;
    }

    void recognized(UUID journal, LocalDate on) {
        this.recognizedJournalId = journal;
        this.recognizedOn = on;
    }

    boolean advance() {
        return "ADVANCE".equals(salesType);
    }

    String getImportJob() {
        return importJob;
    }

    LocalDate getBusinessDate() {
        return businessDate;
    }

    LocalDate getDrawDate() {
        return drawDate;
    }

    String getSalesType() {
        return salesType;
    }

    String getGameCode() {
        return gameCode;
    }

    long getAgentId() {
        return agentId;
    }

    long getBranchUnitId() {
        return branchUnitId;
    }

    BigDecimal getGrossSales() {
        return grossSales;
    }

    BigDecimal getDeductions() {
        return deductions;
    }

    BigDecimal getNetDue() {
        return netDue;
    }

    UUID getRuleVersion() {
        return ruleVersion;
    }

    UUID getJournalId() {
        return journalId;
    }

    UUID getRecognizedJournalId() {
        return recognizedJournalId;
    }

    LocalDate getRecognizedOn() {
        return recognizedOn;
    }

    List<AllocationLine> getAllocation() {
        return allocation;
    }
}

/** One fund/category's share of a sales line (TOR 19.7, 19.9). */
@Entity
@Table(name = "allocation_line", schema = "rev")
class AllocationLine {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "fund_code", nullable = false, updatable = false, length = 30)
    private String fundCode;
    @Column(name = "category", nullable = false, updatable = false, length = 30)
    private String category;
    @Column(name = "rate", nullable = false, updatable = false, precision = 9, scale = 8)
    private BigDecimal rate;
    @Column(name = "gross_share", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal grossShare;
    @Column(name = "deduction_share", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal deductionShare;
    @Column(name = "net_share", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal netShare;

    protected AllocationLine() {
    }

    AllocationLine(AllocationRules.Share s) {
        this.fundCode = s.fund();
        this.category = s.category();
        this.rate = s.rate();
        this.grossShare = s.gross();
        this.deductionShare = s.deduction();
        this.netShare = s.net();
    }

    String getFundCode() {
        return fundCode;
    }

    String getCategory() {
        return category;
    }

    BigDecimal getRate() {
        return rate;
    }

    BigDecimal getGrossShare() {
        return grossShare;
    }

    BigDecimal getDeductionShare() {
        return deductionShare;
    }

    BigDecimal getNetShare() {
        return netShare;
    }
}

interface SalesLineRepository extends JpaRepository<SalesLine, Long> {
    boolean existsByAgentIdAndGameCodeAndBusinessDateAndDrawDate(long agentId, String gameCode, LocalDate businessDate, LocalDate drawDate);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from SalesLine s where s.gameCode = :game and s.businessDate = :d order by s.id")
    List<SalesLine> lockGameDate(@Param("game") String game, @Param("d") LocalDate date);

    @Query("select s from SalesLine s where s.businessDate between :from and :to order by s.businessDate, s.id")
    List<SalesLine> between(@Param("from") LocalDate from, @Param("to") LocalDate to);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select s from SalesLine s where s.salesType = 'ADVANCE' and s.recognizedJournalId is null and s.drawDate <= :d
            order by s.drawDate, s.id""")
    List<SalesLine> lockAdvanceDrawnBy(@Param("d") LocalDate date);

    @Query("select s from SalesLine s where s.salesType = 'ADVANCE' and s.businessDate between :from and :to order by s.businessDate, s.id")
    List<SalesLine> advanceSoldBetween(@Param("from") LocalDate from, @Param("to") LocalDate to);
}
