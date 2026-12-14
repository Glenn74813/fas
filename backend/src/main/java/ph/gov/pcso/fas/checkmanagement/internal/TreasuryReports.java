package ph.gov.pcso.fas.checkmanagement.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.LedgerApi;
import ph.gov.pcso.fas.accountspayable.DisbursementApi;
import ph.gov.pcso.fas.cashmanagement.BankAccountDirectory;
import ph.gov.pcso.fas.organization.ReportingDimensions;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;

/**
 * Treasury reports on checks and payments (TOR 10.1.14(4), (8), (10), (14); 15.1, 15.4, 15.7):
 * <ul>
 * <li>the Check Disbursement Record of a bank account;</li>
 * <li>checks disbursed (released) with their vouchers' gross, tax and net, which is also the payment register;</li>
 * <li>checks not yet available for release, and the time each preparer's checks took to prepare, sign and release;</li>
 * <li>checks due for stale tagging as of a date;</li>
 * <li>checks issued and released per fund;</li>
 * <li>the cash requirement of approved vouchers against the funds' bank balances.</li>
 * </ul>
 * Dates of release are business dates in Manila.
 */
@Service
class TreasuryReports {

    private final JdbcClient jdbc;
    private final DisbursementApi vouchers;
    private final BankAccountDirectory banks;
    private final LedgerApi ledger;
    private final UserDirectory users;
    private final ConfigLookup config;
    /** Increment 92: the stale period in months or days (TOR 15.7). */
    @org.springframework.beans.factory.annotation.Autowired
    private StalePeriod stalePeriod;
    private final AccessGuard access;
    private final BusinessClock clock;
    private final ReportingDimensions dimensions;

    TreasuryReports(JdbcClient jdbc, DisbursementApi vouchers, BankAccountDirectory banks, LedgerApi ledger, UserDirectory users,
            ConfigLookup config, AccessGuard access, BusinessClock clock, ReportingDimensions dimensions) {
        this.dimensions = dimensions;
        this.jdbc = jdbc;
        this.vouchers = vouchers;
        this.banks = banks;
        this.ledger = ledger;
        this.users = users;
        this.config = config;
        this.access = access;
        this.clock = clock;
    }

    /** One check row as read from the database, with its voucher and bank looked up once. */
    private record Row(long id, UUID publicId, String checkNo, long bankId, long dvId, String payee, BigDecimal amount, LocalDate checkDate,
            String status, long preparedBy, Instant preparedAt, Instant signed1At, Instant signed2At, Instant releasedAt, String releasedTo,
            LocalDate clearedOn, String reason, Long signed1By, Long signed2By, Long signed3By) {
    }

    /** The checks of {@code where} on bank accounts in {@code visible} only (Inc 164). */
    private List<Row> rows(ph.gov.pcso.fas.shared.security.DataScope visible, String where, Map<String, Object> params) {
        var inScope = BankAccountDirectory.inScope(visible, "c.bank_account_id", "tr");
        var all = new HashMap<String, Object>(params);
        all.putAll(inScope.params());
        return rows("(" + where + ") AND " + inScope.sql(), all);
    }

    private List<Row> rows(String where, Map<String, Object> params) {
        return jdbc.sql("""
                SELECT c.id, c.public_id, c.check_no, c.bank_account_id, c.dv_id, c.payee_name, c.amount, c.check_date, c.status, c.prepared_by,
                       c.prepared_at, c.signed1_at, c.signed2_at, c.released_at, c.released_to, c.cleared_on, c.status_reason,
                       c.signed1_by, c.signed2_by, c.signed3_by
                FROM chk.[check] c WHERE %s
                ORDER BY c.check_date, c.bank_account_id, c.check_no
\s""".formatted(where)).params(params).query((rs, n) -> new Row(rs.getLong(1), UUID.fromString(rs.getString(2)), rs.getString(3),
                        rs.getLong(4), rs.getLong(5), rs.getString(6), rs.getBigDecimal(7), rs.getObject(8, LocalDate.class), rs.getString(9),
                        rs.getLong(10), instant(rs.getObject(11, LocalDateTime.class)), instant(rs.getObject(12, LocalDateTime.class)),
                        instant(rs.getObject(13, LocalDateTime.class)), instant(rs.getObject(14, LocalDateTime.class)), rs.getString(15),
                        rs.getObject(16, LocalDate.class), rs.getString(17), rs.getObject(18, Long.class), rs.getObject(19, Long.class),
                        rs.getObject(20, Long.class))).list();
    }

    private static Instant instant(LocalDateTime utc) {
        return utc == null ? null : utc.toInstant(ZoneOffset.UTC);
    }

    /** Lookups shared by one report run. */
    private final class Lookups {
        final Map<Long, DisbursementApi.Payable> dvs = new HashMap<>();
        final Map<Long, BankAccountDirectory.BankAccountRef> bankRefs = new HashMap<>();
        final Map<Long, String> names = new HashMap<>();

        DisbursementApi.Payable dv(long id) {
            return dvs.computeIfAbsent(id, k -> vouchers.findById(k).orElseThrow());
        }

        BankAccountDirectory.BankAccountRef bank(long id) {
            return bankRefs.computeIfAbsent(id, k -> banks.findById(k).orElseThrow());
        }

        String user(long id) {
            return names.computeIfAbsent(id, k -> users.find(k).map(UserDirectory.UserRef::displayName).orElse("user " + k));
        }
    }

    private Long bankId(UUID bankAccountId) {
        return bankAccountId == null ? null : banks.find(bankAccountId).map(BankAccountDirectory.BankAccountRef::id)
                .orElseThrow(() -> new Errors.NotFound("Bank account"));
    }

    private LocalDate manila(Instant i) {
        return i == null ? null : i.atZone(BusinessClock.BUSINESS_ZONE).toLocalDate();
    }

    /** UTC bounds of Manila business dates, for DATETIME2 columns kept in UTC. */
    private static LocalDateTime utcStart(LocalDate d) {
        return d.atStartOfDay(BusinessClock.BUSINESS_ZONE).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
    }

    // --- Check Disbursement Record (TOR 10.1.14(14)) ---

    /** {@code signatories}: who signed the check, countersignature first (TOR 10.1.6). */
    record RecordRow(UUID checkId, LocalDate checkDate, String checkNo, String dvNo, String payee, String particulars, BigDecimal amount,
            String status, BigDecimal runningTotal, String signatories) {
    }

    /** {@code coverage}: the reporting dimension covered (TOR 1.2; checks by their voucher's office), empty for all offices. */
    record CheckDisbursementRecord(String bankAccountCode, String bankName, String fundCode, LocalDate from, LocalDate to, List<RecordRow> rows,
            BigDecimal total, long cancelled, String coverage) {
    }

    /** Every check written on the account in the period, in check-date and number order; cancelled checks are shown but not added. */
    @Transactional(readOnly = true)
    public CheckDisbursementRecord checkDisbursementRecord(UUID bankAccountId, LocalDate from, LocalDate to) {
        return checkDisbursementRecord(bankAccountId, from, to, ReportingDimensions.By.ALL);
    }

    /** As above for the checks of vouchers of the offices under a unit of a reporting dimension (TOR 1.2). */
    @Transactional(readOnly = true)
    public CheckDisbursementRecord checkDisbursementRecord(UUID bankAccountId, LocalDate from, LocalDate to, ReportingDimensions.By dimension) {
        var visible = access.requireAny(CheckService.READ);
        range(from, to);
        var by = dimensions.filter(dimension, to);
        if (bankAccountId == null) {
            throw new Errors.RuleViolation("REQUIRED", "Choose the bank account");
        }
        var bank = banks.find(bankAccountId).orElseThrow(() -> new Errors.NotFound("Bank account"));
        access.requireRecord(CheckService.READ, bank.orgUnitId(), bank.fundCode(), "Bank account"); // Inc 164
        var l = new Lookups();
        var out = new ArrayList<RecordRow>();
        var running = BigDecimal.ZERO;
        long cancelled = 0;
        for (var r : rows(visible, "c.bank_account_id = :bank AND c.check_date BETWEEN :from AND :to", Map.of("bank", bank.id(), "from", from, "to", to))) {
            var dv = l.dv(r.dvId());
            if (!by.includes(dv.orgUnitId())) {
                continue;
            }
            if ("CANCELLED".equals(r.status())) {
                cancelled++;
            } else {
                running = running.add(r.amount());
            }
            out.add(new RecordRow(r.publicId(), r.checkDate(), r.checkNo(), dv.dvNo(), r.payee(), dv.particulars(), r.amount(), r.status(), running,
                    signatories(l, r)));
        }
        return new CheckDisbursementRecord(bank.code(), bank.bankName(), bank.fundCode(), from, to, out, running, cancelled, by.label());
    }

    // --- checks disbursed / payment register (TOR 10.1.14(4); MP-7.2-10) ---

    record DisbursedRow(UUID checkId, LocalDate releasedOn, String bankAccountCode, String checkNo, LocalDate checkDate, String dvNo, LocalDate dvDate,
            String payee, String particulars, String fundCode, BigDecimal gross, BigDecimal tax, BigDecimal net, String releasedTo) {
    }

    record ChecksDisbursed(LocalDate from, LocalDate to, String fundCode, List<DisbursedRow> rows, BigDecimal gross, BigDecimal tax, BigDecimal net,
            String coverage) {
    }

    /** Checks released to payees in the period, with what each voucher paid (gross, taxes withheld, net). */
    @Transactional(readOnly = true)
    public ChecksDisbursed checksDisbursed(UUID bankAccountId, String fundCode, LocalDate from, LocalDate to) {
        return checksDisbursed(bankAccountId, fundCode, from, to, ReportingDimensions.By.ALL);
    }

    @Transactional(readOnly = true)
    public ChecksDisbursed checksDisbursed(UUID bankAccountId, String fundCode, LocalDate from, LocalDate to, ReportingDimensions.By dimension) {
        var visible = access.requireAny(CheckService.READ);
        range(from, to);
        var by = dimensions.filter(dimension, to);
        var fund = upper(fundCode);
        var params = new HashMap<String, Object>();
        params.put("start", utcStart(from));
        params.put("end", utcStart(to.plusDays(1)));
        params.put("bank", new SqlParameterValue(Types.BIGINT, bankId(bankAccountId)));
        var l = new Lookups();
        var out = new ArrayList<DisbursedRow>();
        for (var r : rows(visible, "c.released_at >= :start AND c.released_at < :end AND (:bank IS NULL OR c.bank_account_id = :bank)", params)) {
            var dv = l.dv(r.dvId());
            if (fund != null && !fund.equals(dv.fundCode()) || !by.includes(dv.orgUnitId())) {
                continue;
            }
            out.add(new DisbursedRow(r.publicId(), manila(r.releasedAt()), l.bank(r.bankId()).code(), r.checkNo(), r.checkDate(), dv.dvNo(), dv.dvDate(),
                    r.payee(), dv.particulars(), dv.fundCode(), dv.grossAmount(), dv.taxAmount(), r.amount(), r.releasedTo()));
        }
        out.sort(java.util.Comparator.comparing(DisbursedRow::releasedOn).thenComparing(DisbursedRow::bankAccountCode).thenComparing(DisbursedRow::checkNo));
        return new ChecksDisbursed(from, to, fund, out, sum(out, DisbursedRow::gross), sum(out, DisbursedRow::tax), sum(out, DisbursedRow::net), by.label());
    }

    // --- not yet available for release (TOR 10.1.14(8)) ---

    record PendingRow(UUID checkId, String bankAccountCode, String checkNo, LocalDate checkDate, String dvNo, String payee, BigDecimal amount,
            String waitingFor, long daysSincePrepared, String preparedBy) {
    }

    /** Checks prepared but not fully signed, with the signature each one waits for. */
    @Transactional(readOnly = true)
    public List<PendingRow> notYetAvailable(UUID bankAccountId) {
        return notYetAvailable(bankAccountId, ReportingDimensions.By.ALL);
    }

    @Transactional(readOnly = true)
    public List<PendingRow> notYetAvailable(UUID bankAccountId, ReportingDimensions.By dimension) {
        var visible = access.requireAny(CheckService.READ);
        var by = dimensions.filter(dimension, clock.today());
        var params = new HashMap<String, Object>();
        params.put("bank", new SqlParameterValue(Types.BIGINT, bankId(bankAccountId)));
        var l = new Lookups();
        var today = clock.today();
        return rows(visible, "c.status IN ('PREPARED', 'PARTLY_SIGNED') AND (:bank IS NULL OR c.bank_account_id = :bank)", params).stream()
                .filter(r -> by.includes(l.dv(r.dvId()).orgUnitId()))
                .map(r -> new PendingRow(r.publicId(), l.bank(r.bankId()).code(), r.checkNo(), r.checkDate(), l.dv(r.dvId()).dvNo(), r.payee(), r.amount(),
                        r.signed1At() == null && r.signed2At() == null ? "Both signatures" : r.signed1At() == null ? "Countersignature" : "Principal signature",
                        ChronoUnit.DAYS.between(manila(r.preparedAt()), today), l.user(r.preparedBy()))).toList();
    }

    // --- time monitoring per preparer (TOR 10.1.14(10)) ---

    record PreparerRow(String preparedBy, long checks, BigDecimal amount, BigDecimal avgHoursApprovalToPreparation, BigDecimal avgHoursPreparationToAvailable,
            BigDecimal avgHoursAvailableToRelease, long notYetReleased) {
    }

    record PreparationTimes(LocalDate from, LocalDate to, List<PreparerRow> rows) {
    }

    /**
     * For checks prepared in the period, per preparer: how long after the voucher's approval the check was prepared,
     * how long its signatures took, and how long it waited for release (average hours).
     */
    @Transactional(readOnly = true)
    public PreparationTimes preparationTimes(LocalDate from, LocalDate to) {
        var visible = access.requireAny(CheckService.READ);
        range(from, to);
        var l = new Lookups();
        var byUser = new TreeMap<String, List<Row>>();
        for (var r : rows(visible, "c.prepared_at >= :start AND c.prepared_at < :end AND c.status <> 'CANCELLED'",
                Map.of("start", utcStart(from), "end", utcStart(to.plusDays(1))))) {
            byUser.computeIfAbsent(l.user(r.preparedBy()), k -> new ArrayList<>()).add(r);
        }
        var out = new ArrayList<PreparerRow>();
        byUser.forEach((name, list) -> {
            var approval = new ArrayList<Duration>();
            var signing = new ArrayList<Duration>();
            var release = new ArrayList<Duration>();
            long open = 0;
            for (var r : list) {
                var approved = l.dv(r.dvId()).approvedAt();
                if (approved != null) {
                    approval.add(Duration.between(approved, r.preparedAt()));
                }
                var available = r.signed1At() != null && r.signed2At() != null ? (r.signed1At().isAfter(r.signed2At()) ? r.signed1At() : r.signed2At()) : null;
                if (available != null) {
                    signing.add(Duration.between(r.preparedAt(), available));
                    if (r.releasedAt() != null) {
                        release.add(Duration.between(available, r.releasedAt()));
                    }
                }
                if (r.releasedAt() == null) {
                    open++;
                }
            }
            out.add(new PreparerRow(name, list.size(), list.stream().map(Row::amount).reduce(BigDecimal.ZERO, BigDecimal::add), hours(approval), hours(signing),
                    hours(release), open));
        });
        return new PreparationTimes(from, to, out);
    }

    /** "Countersigned: A; principal: B; third: C", from the signatures on the check. */
    private static String signatories(Lookups l, Row r) {
        var out = new ArrayList<String>();
        if (r.signed1By() != null) {
            out.add("countersigned: " + l.user(r.signed1By()));
        }
        if (r.signed2By() != null) {
            out.add("principal: " + l.user(r.signed2By()));
        }
        if (r.signed3By() != null) {
            out.add("third: " + l.user(r.signed3By()));
        }
        return String.join("; ", out);
    }

    private static BigDecimal hours(List<Duration> ds) {
        if (ds.isEmpty()) {
            return null;
        }
        var minutes = ds.stream().mapToLong(Duration::toMinutes).sum();
        return BigDecimal.valueOf(minutes).divide(BigDecimal.valueOf(60L * ds.size()), 1, RoundingMode.HALF_UP);
    }

    // --- stale monitoring (TOR 15.7) ---

    record StaleRow(UUID checkId, String bankAccountCode, String checkNo, LocalDate checkDate, String payee, BigDecimal amount, String status,
            long daysOutstanding) {
    }

    record StaleMonitor(LocalDate asOf, Integer staleAfterDays, List<StaleRow> due, List<StaleRow> tagged, String coverage) {
    }

    /**
     * As of a date: released checks not yet presented that have passed PCSO's stale period ({@code checks.stale-after-days})
     * and so are due for tagging, and checks already tagged or awaiting approval as stale.
     */
    @Transactional(readOnly = true)
    public StaleMonitor stale(LocalDate asOf) {
        return stale(asOf, ReportingDimensions.By.ALL);
    }

    @Transactional(readOnly = true)
    public StaleMonitor stale(LocalDate asOf, ReportingDimensions.By dimension) {
        var visible = access.requireAny(CheckService.READ);
        var date = asOf == null ? clock.today() : asOf;
        var by = dimensions.filter(dimension, date);
        var rule = stalePeriod.on(date).orElse(null);
        Integer days = rule == null ? null : rule.days() != null ? rule.days() : (int) ChronoUnit.DAYS.between(date.minusMonths(rule.months()), date);
        var l = new Lookups();
        var due = new ArrayList<StaleRow>();
        var tagged = new ArrayList<StaleRow>();
        for (var r : rows(visible, "c.status IN ('RELEASED', 'STALE_PENDING', 'STALE') AND c.cleared_on IS NULL AND c.check_date <= :d", Map.of("d", date))) {
            if (!by.includes(l.dv(r.dvId()).orgUnitId())) {
                continue;
            }
            var row = new StaleRow(r.publicId(), l.bank(r.bankId()).code(), r.checkNo(), r.checkDate(), r.payee(), r.amount(), r.status(),
                    ChronoUnit.DAYS.between(r.checkDate(), date));
            if (!"RELEASED".equals(r.status())) {
                tagged.add(row);
            } else if (rule != null && !rule.staleOn(r.checkDate()).isAfter(date)) {
                due.add(row);
            }
        }
        return new StaleMonitor(date, days, due, tagged, by.label());
    }

    // --- per fund (TOR 15.4) ---

    record FundRow(String fundCode, long prepared, BigDecimal preparedAmount, long released, BigDecimal releasedAmount, long cancelled,
            BigDecimal cancelledAmount, long stale, BigDecimal staleAmount, long outstanding, BigDecimal outstandingAmount) {
    }

    /**
     * Checks issued (dated in the period), released (in the period), cancelled and tagged stale, per fund, with the
     * released checks still outstanding (not yet presented to the bank) at the end of the period.
     */
    @Transactional(readOnly = true)
    public List<FundRow> byFund(LocalDate from, LocalDate to) {
        return byFund(from, to, ReportingDimensions.By.ALL);
    }

    /** As above for the checks of vouchers of the offices under a unit of a reporting dimension (TOR 1.2). */
    @Transactional(readOnly = true)
    public List<FundRow> byFund(LocalDate from, LocalDate to, ReportingDimensions.By dimension) {
        var visible = access.requireAny(CheckService.READ);
        range(from, to);
        var by = dimensions.filter(dimension, to);
        var l = new Lookups();
        var acc = new TreeMap<String, Object[]>();
        java.util.function.Function<String, Object[]> slot = f -> acc.computeIfAbsent(f, k -> new Object[] {0L, BigDecimal.ZERO, 0L, BigDecimal.ZERO, 0L,
                BigDecimal.ZERO, 0L, BigDecimal.ZERO, 0L, BigDecimal.ZERO});
        var endUtc = utcStart(to.plusDays(1)).toInstant(ZoneOffset.UTC);
        var startUtc = utcStart(from).toInstant(ZoneOffset.UTC);
        for (var r : rows(visible, "c.check_date <= :to", Map.of("to", to))) {
            if (!by.includes(l.dv(r.dvId()).orgUnitId())) {
                continue;
            }
            var fund = l.bank(r.bankId()).fundCode();
            var s = slot.apply(fund);
            var inPeriod = !r.checkDate().isBefore(from);
            if (inPeriod && !"CANCELLED".equals(r.status())) {
                add(s, 0, r.amount());
            }
            if (r.releasedAt() != null && !r.releasedAt().isBefore(startUtc) && r.releasedAt().isBefore(endUtc)) {
                add(s, 2, r.amount());
            }
            if (inPeriod && "CANCELLED".equals(r.status())) {
                add(s, 4, r.amount());
            }
            if (inPeriod && "STALE".equals(r.status())) {
                add(s, 6, r.amount());
            }
            if (r.releasedAt() != null && r.releasedAt().isBefore(endUtc) && (r.clearedOn() == null || r.clearedOn().isAfter(to))
                    && ("RELEASED".equals(r.status()) || "STALE_PENDING".equals(r.status()))) {
                add(s, 8, r.amount());
            }
        }
        var out = new ArrayList<FundRow>();
        acc.forEach((fund, s) -> out.add(new FundRow(fund, (Long) s[0], (BigDecimal) s[1], (Long) s[2], (BigDecimal) s[3], (Long) s[4], (BigDecimal) s[5],
                (Long) s[6], (BigDecimal) s[7], (Long) s[8], (BigDecimal) s[9])));
        return out;
    }

    private static void add(Object[] s, int i, BigDecimal amount) {
        s[i] = (Long) s[i] + 1;
        s[i + 1] = ((BigDecimal) s[i + 1]).add(amount);
    }

    // --- cash requirement (TOR 15.1) ---

    record RequirementRow(UUID dvId, String dvNo, LocalDate dvDate, String payee, String particulars, BigDecimal net, long daysWaiting, boolean checkPrepared) {
    }

    record FundRequirement(String fundCode, List<RequirementRow> vouchers, BigDecimal required, BigDecimal bankBalance, BigDecimal shortfall) {
    }

    /**
     * Approved vouchers awaiting payment, per fund, against the book balance of the fund's open bank accounts. A voucher
     * whose payment is under way (its check prepared) is listed but not counted: its check has already reduced the book balance.
     */
    @Transactional(readOnly = true)
    public List<FundRequirement> cashRequirement(String fundCode) {
        var visible = access.requireAny(CheckService.READ);
        var today = clock.today();
        var byFund = new TreeMap<String, List<RequirementRow>>();
        for (var dv : vouchers.approvedUnpaid(fundCode)) {
            if (!visible.allows(dv.orgUnitId(), dv.fundCode())) {
                continue; // Inc 164: the user's offices' vouchers and bank accounts only
            }
            byFund.computeIfAbsent(dv.fundCode(), k -> new ArrayList<>()).add(new RequirementRow(dv.publicId(), dv.dvNo(), dv.dvDate(), dv.payeeName(),
                    dv.particulars(), dv.netAmount(), ChronoUnit.DAYS.between(dv.dvDate(), today), dv.paymentMethod() != null));
        }
        var balances = new LinkedHashMap<String, BigDecimal>();
        for (var b : banks.all()) {
            if (b.active() && (fundCode == null || fundCode.isBlank() || b.fundCode().equalsIgnoreCase(fundCode.trim())) && visible.allows(b.orgUnitId(), b.fundCode())) {
                balances.merge(b.fundCode(), ledger.bookBalance(b.glAccountCode(), b.fundCode()), BigDecimal::add);
                byFund.computeIfAbsent(b.fundCode(), k -> new ArrayList<>());
            }
        }
        var out = new ArrayList<FundRequirement>();
        byFund.forEach((fund, list) -> {
            var required = list.stream().filter(r -> !r.checkPrepared()).map(RequirementRow::net).reduce(BigDecimal.ZERO, BigDecimal::add);
            var balance = balances.getOrDefault(fund, BigDecimal.ZERO);
            out.add(new FundRequirement(fund, list, required, balance, required.subtract(balance).max(BigDecimal.ZERO)));
        });
        return out;
    }

    // --- helpers ---

    private static void range(LocalDate from, LocalDate to) {
        if (from == null || to == null || to.isBefore(from)) {
            throw new Errors.RuleViolation("INVALID_RANGE", "Give a from and to date, from not after to");
        }
    }

    private static <T> BigDecimal sum(List<T> rows, java.util.function.Function<T, BigDecimal> f) {
        return rows.stream().map(f).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static String upper(String s) {
        return s == null || s.isBlank() ? null : s.trim().toUpperCase(Locale.ROOT);
    }
}
