package ph.gov.pcso.fas.revenueallocation.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.LockModeType;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.imports.ImportType;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.persistence.BaseEntity;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;

/** A prize won in a draw, and whether it was claimed (TOR 19.11). */
@Entity
@Table(name = "prize", schema = "rev")
class Prize extends BaseEntity {
    @Column(name = "import_job", nullable = false, updatable = false, length = 40)
    private String importJob;
    @Column(name = "prize_ref", nullable = false, updatable = false, length = 60)
    private String prizeRef;
    @Column(name = "draw_date", nullable = false, updatable = false)
    private LocalDate drawDate;
    @Column(name = "game_code", nullable = false, updatable = false, length = 30)
    private String gameCode;
    @Column(name = "tier", updatable = false, length = 60)
    private String tier;
    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal amount;
    @Column(name = "branch_unit_id", updatable = false)
    private Long branchUnitId;
    @Column(name = "claimed_on")
    private LocalDate claimedOn;
    @Column(name = "claim_job", length = 40)
    private String claimJob;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "forfeiture_journal_id")
    private java.util.UUID forfeitureJournalId;
    @Column(name = "forfeiture_booked_on")
    private LocalDate forfeitureBookedOn;

    protected Prize() {
    }

    Prize(String importJob, String prizeRef, LocalDate drawDate, String gameCode, String tier, BigDecimal amount, Long branchUnitId, Instant now) {
        this.importJob = importJob;
        this.prizeRef = prizeRef;
        this.drawDate = drawDate;
        this.gameCode = gameCode;
        this.tier = tier;
        this.amount = amount;
        this.branchUnitId = branchUnitId;
        this.createdAt = now;
    }

    void claimed(LocalDate on, String job) {
        if (claimedOn != null) {
            throw new Errors.Conflict("PRIZE_CLAIMED", "Prize " + prizeRef + " was already claimed on " + claimedOn);
        }
        claimedOn = on;
        claimJob = job;
    }

    /** The forfeiture has been booked to the receiving fund (TOR 19.11; CL-073). */
    void forfeitureBooked(java.util.UUID journalId, LocalDate on) {
        if (forfeitureJournalId != null) {
            throw new Errors.Conflict("FORFEITURE_BOOKED", "The forfeiture of prize " + prizeRef + " was already booked on " + forfeitureBookedOn);
        }
        forfeitureJournalId = journalId;
        forfeitureBookedOn = on;
    }

    java.util.UUID getForfeitureJournalId() {
        return forfeitureJournalId;
    }

    LocalDate getForfeitureBookedOn() {
        return forfeitureBookedOn;
    }

    String getPrizeRef() {
        return prizeRef;
    }

    LocalDate getDrawDate() {
        return drawDate;
    }

    String getGameCode() {
        return gameCode;
    }

    String getTier() {
        return tier;
    }

    BigDecimal getAmount() {
        return amount;
    }

    Long getBranchUnitId() {
        return branchUnitId;
    }

    LocalDate getClaimedOn() {
        return claimedOn;
    }
}

interface PrizeRepository extends JpaRepository<Prize, Long> {
    Optional<Prize> findByPrizeRef(String ref);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Prize p where p.prizeRef = :ref")
    Optional<Prize> lockByPrizeRef(@Param("ref") String ref);

    @Query("select p from Prize p where p.claimedOn is null and p.drawDate <= :d order by p.drawDate, p.id")
    List<Prize> unclaimedDrawnBy(@Param("d") LocalDate date);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Prize p where p.claimedOn is null and p.forfeitureJournalId is null and p.drawDate <= :d order by p.drawDate, p.id")
    List<Prize> lockUnbookedDrawnBy(@Param("d") LocalDate date);
}

/** The approved claim period ({@value #KEY}, CL-073), read for the draw date. */
@Component
class PrizeClaimPeriod {

    static final String KEY = "rev.prize-claim-days";

    private final ConfigLookup config;

    PrizeClaimPeriod(ConfigLookup config) {
        this.config = config;
    }

    Optional<Integer> days(LocalDate drawDate) {
        return config.effective(KEY, drawDate).map(v -> Integer.valueOf(v.value().trim()));
    }

    /** The last day a prize from this draw may be claimed. */
    LocalDate deadline(LocalDate drawDate) {
        return drawDate.plusDays(days(drawDate).orElseThrow(() -> new Errors.RuleViolation("NO_CLAIM_PERIOD",
                "PCSO has not approved the prize claim period (" + KEY + ")")));
    }
}

/**
 * Forfeitures as of a date (TOR 19.11): prizes still unclaimed after the approved claim period from their draw.
 * They are booked to the receiving fund by {@link ForfeitureBooking} under the approved {@code rev.forfeiture-treatment}.
 */
@Service
class ForfeitureService {

    private final PrizeRepository prizes;
    private final PrizeClaimPeriod period;
    private final OrgDirectory org;
    private final AccessGuard access;
    private final BusinessClock clock;

    ForfeitureService(PrizeRepository prizes, PrizeClaimPeriod period, OrgDirectory org, AccessGuard access, BusinessClock clock) {
        this.prizes = prizes;
        this.period = period;
        this.org = org;
        this.access = access;
        this.clock = clock;
    }

    /** {@code bookedOn}: when the forfeiture was booked to the receiving fund (TOR 19.11), null while it is not. */
    record ForfeitedPrize(String prizeRef, String gameCode, LocalDate drawDate, String tier, BigDecimal amount, LocalDate forfeitedOn, String branchCode,
            LocalDate bookedOn) {
    }

    record Report(LocalDate asOf, List<ForfeitedPrize> forfeited, Map<String, BigDecimal> forfeitedByGame, BigDecimal totalForfeited,
            BigDecimal stillClaimable, int stillClaimableCount, BigDecimal notYetBooked) {
    }

    @Transactional(readOnly = true)
    public Report report(LocalDate asOf) {
        var visible = access.requireAny(GameService.READ);
        var d = asOf == null ? clock.today() : asOf;
        var rows = new ArrayList<ForfeitedPrize>();
        var byGame = new TreeMap<String, BigDecimal>();
        var claimable = BigDecimal.ZERO;
        int claimableCount = 0;
        for (var p : prizes.unclaimedDrawnBy(d)) {
            // a branch sees the prizes won at its offices (Inc 165); a prize with no branch is head office's
            if (!visible.everything() && (p.getBranchUnitId() == null || !visible.allowsUnit(p.getBranchUnitId()))) {
                continue;
            }
            var deadline = period.deadline(p.getDrawDate());
            if (deadline.isBefore(d)) {
                rows.add(new ForfeitedPrize(p.getPrizeRef(), p.getGameCode(), p.getDrawDate(), p.getTier(), p.getAmount(), deadline.plusDays(1),
                        p.getBranchUnitId() == null ? null : org.unit(p.getBranchUnitId()).orElseThrow().code(), p.getForfeitureBookedOn()));
                byGame.merge(p.getGameCode(), p.getAmount(), BigDecimal::add);
            } else {
                claimable = claimable.add(p.getAmount());
                claimableCount++;
            }
        }
        return new Report(d, rows, byGame, byGame.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add), claimable, claimableCount,
                rows.stream().filter(r -> r.bookedOn() == null).map(ForfeitedPrize::amount).reduce(BigDecimal.ZERO, BigDecimal::add));
    }
}

/** Prizes won per draw, from the systems provider (TOR 19.11; format CL-069). */
@Component
class PrizeImport implements ImportType {

    private final PrizeRepository prizes;
    private final GameRepository games;
    private final OrgDirectory org;
    private final BusinessClock clock;

    private final JdbcClient jdbc;

    PrizeImport(PrizeRepository prizes, GameRepository games, OrgDirectory org, BusinessClock clock, JdbcClient jdbc) {
        this.jdbc = jdbc;
        this.prizes = prizes;
        this.games = games;
        this.org = org;
        this.clock = clock;
    }


    /** What the upload wrote, read back after commit (TOR 1.19). */
    @Override
    public java.util.Optional<Reconciliation> reconcile(String jobId) {
        return java.util.Optional.of(jdbc.sql("SELECT COUNT(*), COALESCE(SUM(amount), 0) FROM rev.prize WHERE import_job = :j").param("j", jobId).query((rs, n) -> new Reconciliation(rs.getLong(1), rs.getBigDecimal(2))).single());
    }

    @Override
    public String code() {
        return "PRIZES";
    }

    @Override
    public String name() {
        return "Prizes won";
    }

    @Override
    public String requiredPermission() {
        return "rev:prize:upload";
    }

    @Override
    public List<Column> columns() {
        return List.of(new Column("prize_ref", true, ColumnType.TEXT, 60, "Unique reference of the winning ticket or prize"),
                new Column("draw_date", true, ColumnType.DATE, 10, "Draw date"),
                new Column("game_code", true, ColumnType.CODE, 30, "FAS game code"),
                new Column("tier", false, ColumnType.TEXT, 60, "Prize tier, e.g. jackpot, second prize"),
                new Column("amount", true, ColumnType.DECIMAL, 20, "Prize amount"),
                new Column("branch_code", false, ColumnType.CODE, 30, "Branch where the ticket was sold"));
    }

    @Override
    public List<String> validate(Map<String, String> row, ValidationContext ctx) {
        var errors = new ArrayList<String>();
        if (games.findByCode(row.get("game_code").toUpperCase(Locale.ROOT)).isEmpty()) {
            errors.add("Unknown game " + row.get("game_code"));
        }
        if (LocalDate.parse(row.get("draw_date")).isAfter(ctx.today())) {
            errors.add("The draw date is in the future");
        }
        if (new BigDecimal(row.get("amount")).signum() <= 0) {
            errors.add("The amount must be positive");
        }
        var branch = row.getOrDefault("branch_code", "");
        if (!branch.isEmpty() && org.unitByCodeOn(branch, ctx.today()).isEmpty()) {
            errors.add("Unknown branch " + branch);
        }
        return errors;
    }

    @Override
    public String duplicateKey(Map<String, String> row) {
        return row.get("prize_ref");
    }

    @Override
    public boolean alreadyCommitted(String key) {
        return prizes.findByPrizeRef(key).isPresent();
    }

    @Override
    public Optional<String> controlTotalColumn() {
        return Optional.of("amount");
    }

    @Override
    public void commit(List<Map<String, String>> rows, CommitContext ctx) {
        for (var r : rows) {
            var branch = r.getOrDefault("branch_code", "");
            prizes.save(new Prize(ctx.jobId(), r.get("prize_ref"), LocalDate.parse(r.get("draw_date")), r.get("game_code").toUpperCase(Locale.ROOT),
                    r.get("tier").isEmpty() ? null : r.get("tier"), new BigDecimal(r.get("amount")),
                    branch.isEmpty() ? null : org.unitByCodeOn(branch, clock.today()).orElseThrow().id(), clock.now()));
        }
    }
}

/** Prize claims paid, which take prizes out of the forfeiture report (TOR 19.11). Claims after the claim period are refused. */
@Component
class PrizeClaimImport implements ImportType {

    private final PrizeRepository prizes;
    private final PrizeClaimPeriod period;

    private final JdbcClient jdbc;

    PrizeClaimImport(PrizeRepository prizes, PrizeClaimPeriod period, JdbcClient jdbc) {
        this.prizes = prizes;
        this.period = period;
        this.jdbc = jdbc;
    }

    /** What the upload wrote, read back after commit (TOR 1.19). */
    @Override
    public java.util.Optional<Reconciliation> reconcile(String jobId) {
        return java.util.Optional.of(jdbc.sql("SELECT COUNT(*) FROM rev.prize WHERE claim_job = :j").param("j", jobId).query((rs, n) -> new Reconciliation(rs.getLong(1), null)).single());
    }

    @Override
    public String code() {
        return "PRIZE_CLAIMS";
    }

    @Override
    public String name() {
        return "Prize claims";
    }

    @Override
    public String requiredPermission() {
        return "rev:prize:upload";
    }

    @Override
    public List<Column> columns() {
        return List.of(new Column("prize_ref", true, ColumnType.TEXT, 60, "Reference of the prize claimed"),
                new Column("claimed_on", true, ColumnType.DATE, 10, "Date the prize was claimed"));
    }

    @Override
    public List<String> validate(Map<String, String> row, ValidationContext ctx) {
        var errors = new ArrayList<String>();
        var p = prizes.findByPrizeRef(row.get("prize_ref"));
        var on = LocalDate.parse(row.get("claimed_on"));
        if (p.isEmpty()) {
            errors.add("No prize " + row.get("prize_ref") + " was uploaded");
            return errors;
        }
        if (p.get().getClaimedOn() != null) {
            errors.add("Prize " + row.get("prize_ref") + " was already claimed on " + p.get().getClaimedOn());
        }
        if (on.isBefore(p.get().getDrawDate()) || on.isAfter(ctx.today())) {
            errors.add("The claim date must be between the draw date and today");
        } else {
            try {
                var deadline = period.deadline(p.get().getDrawDate());
                if (on.isAfter(deadline)) {
                    errors.add("Claimed after the claim period ended on " + deadline + "; the prize is forfeited");
                }
            } catch (Errors.RuleViolation e) {
                errors.add(e.getMessage());
            }
        }
        return errors;
    }

    @Override
    public String duplicateKey(Map<String, String> row) {
        return row.get("prize_ref");
    }

    @Override
    public boolean alreadyCommitted(String key) {
        return prizes.findByPrizeRef(key).map(p -> p.getClaimedOn() != null).orElse(false);
    }

    @Override
    public void commit(List<Map<String, String>> rows, CommitContext ctx) {
        for (var r : rows) {
            prizes.lockByPrizeRef(r.get("prize_ref")).orElseThrow().claimed(LocalDate.parse(r.get("claimed_on")), ctx.jobId());
        }
    }
}
