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
import java.util.Comparator;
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
import ph.gov.pcso.fas.cashmanagement.BankMovements;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.organization.ReportingDimensions;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.workflow.WorkflowApi;

/**
 * The check reports of TOR 10.1.14 that follow each check through its life, for any period and by bank account, fund
 * and office (the voucher's, or any unit of a reporting dimension above it):
 * <ul>
 * <li>(6) checks spoiled, returned and cancelled, with why, who asked and who approved;</li>
 * <li>(7) checks available for release (signed, on hand), with their signatories and how long they have waited;</li>
 * <li>(8) checks not yet available for release, with the reason (the signature each waits for, or a refusal);</li>
 * <li>(9) the status of every check as at a date: prepared, signed and on hand, released and outstanding, negotiated
 * (paid by the bank), stale or lost, spoiled, returned, cancelled;</li>
 * <li>(10), (11) time monitoring of check preparation per user: from the voucher's approval (its receipt by the cash
 * division) to the check's preparation, signatures and release, each check and the averages per preparer, against
 * the target time PCSO approves ({@value #SLA_KEY});</li>
 * <li>(14) the Checks and Advices to Debit Account Disbursements Record of a bank account (GAM App. 34): deposits,
 * checks issued, transfers out and the book balance running.</li>
 * </ul>
 */
@Service
class CheckStatusReports {

    static final String SLA_KEY = "checks.preparation-sla-hours";
    /** WORKING_HOURS: the target counts office hours on working days (the workflow calendar); ELAPSED_HOURS (default): every hour. */
    static final String SLA_BASIS_KEY = "checks.preparation-sla-basis";

    /** The approved office hours and holidays, for a target in working hours (CL-083). */
    private ph.gov.pcso.fas.workflow.WorkingHours workingHours;

    @org.springframework.beans.factory.annotation.Autowired
    void workingHours(ph.gov.pcso.fas.workflow.WorkingHours workingHours) {
        this.workingHours = workingHours;
    }

    private final JdbcClient jdbc;
    private final DisbursementApi vouchers;
    private final BankAccountDirectory banks;
    private final BankMovements movements;
    private final LedgerApi ledger;
    private final UserDirectory users;
    private final OrgDirectory org;
    private final ConfigLookup config;
    private final AccessGuard access;
    private final BusinessClock clock;
    private final ReportingDimensions dimensions;
    private final WorkflowApi workflow;

    CheckStatusReports(JdbcClient jdbc, DisbursementApi vouchers, BankAccountDirectory banks, BankMovements movements, LedgerApi ledger,
            UserDirectory users, OrgDirectory org, ConfigLookup config, AccessGuard access, BusinessClock clock, ReportingDimensions dimensions,
            WorkflowApi workflow) {
        this.jdbc = jdbc;
        this.vouchers = vouchers;
        this.banks = banks;
        this.movements = movements;
        this.ledger = ledger;
        this.users = users;
        this.org = org;
        this.config = config;
        this.access = access;
        this.clock = clock;
        this.dimensions = dimensions;
        this.workflow = workflow;
    }

    /** What the filters of every report say: bank account, fund (the bank account's) and office (the voucher's). */
    record Filters(UUID bankAccountId, String fundCode, ReportingDimensions.By dimension) {

        static Filters of(UUID bank, String fund, ReportingDimensions.By by) {
            return new Filters(bank, fund == null || fund.isBlank() ? null : fund.trim().toUpperCase(Locale.ROOT), by == null ? ReportingDimensions.By.ALL : by);
        }
    }

    private record Row(long id, UUID publicId, String checkNo, long bankId, long dvId, String payee, BigDecimal amount, LocalDate checkDate, String status,
            long preparedBy, Instant preparedAt, Long signed1By, Instant signed1At, Long signed2By, Instant signed2At, Long signed3By, Instant signed3At,
            Instant releasedAt, Long releasedBy, String releasedTo, LocalDate clearedOn, String reason, String cancelKind) {
    }

    /** The checks of {@code where} on the run's bank accounts in scope (Inc 164); {@code params} from {@link Run#params()}. */
    private List<Row> rows(Run run, String where, Map<String, Object> params) {
        return rows("(" + where + ") AND " + run.inScope.sql(), params);
    }

    private List<Row> rows(String where, Map<String, Object> params) {
        return jdbc.sql("""
                SELECT c.id, c.public_id, c.check_no, c.bank_account_id, c.dv_id, c.payee_name, c.amount, c.check_date, c.status, c.prepared_by, c.prepared_at,
                       c.signed1_by, c.signed1_at, c.signed2_by, c.signed2_at, c.signed3_by, c.signed3_at, c.released_at, c.released_by, c.released_to,
                       c.cleared_on, c.status_reason, c.cancel_kind
                FROM chk.[check] c WHERE %s
                ORDER BY c.check_date, c.bank_account_id, c.check_no""".formatted(where)).params(params)
                .query((rs, n) -> new Row(rs.getLong(1), UUID.fromString(rs.getString(2)), rs.getString(3), rs.getLong(4), rs.getLong(5), rs.getString(6),
                        rs.getBigDecimal(7), rs.getObject(8, LocalDate.class), rs.getString(9), rs.getLong(10), instant(rs.getObject(11, LocalDateTime.class)),
                        rs.getObject(12, Long.class), instant(rs.getObject(13, LocalDateTime.class)), rs.getObject(14, Long.class),
                        instant(rs.getObject(15, LocalDateTime.class)), rs.getObject(16, Long.class), instant(rs.getObject(17, LocalDateTime.class)),
                        instant(rs.getObject(18, LocalDateTime.class)), rs.getObject(19, Long.class), rs.getString(20), rs.getObject(21, LocalDate.class),
                        rs.getString(22), rs.getString(23))).list();
    }

    /** One status change of a check, from its history. */
    private record Change(long checkId, String from, String to, Long by, Instant at, String reason) {
    }

    private Map<Long, List<Change>> history(List<Row> rows) {
        var out = new HashMap<Long, List<Change>>();
        if (rows.isEmpty()) {
            return out;
        }
        var ids = rows.stream().map(Row::id).toList();
        for (int i = 0; i < ids.size(); i += 1000) {
            jdbc.sql("""
                    SELECT check_id, from_status, to_status, changed_by, changed_at, reason FROM chk.check_status_history
                    WHERE check_id IN (:ids) ORDER BY check_id, changed_at, id""").param("ids", ids.subList(i, Math.min(ids.size(), i + 1000)))
                    .query((rs, n) -> new Change(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getObject(4, Long.class),
                            instant(rs.getObject(5, LocalDateTime.class)), rs.getString(6)))
                    .list().forEach(c -> out.computeIfAbsent(c.checkId(), k -> new ArrayList<>()).add(c));
        }
        return out;
    }

    private static Instant instant(LocalDateTime utc) {
        return utc == null ? null : utc.toInstant(ZoneOffset.UTC);
    }

    private static LocalDateTime utcStart(LocalDate d) {
        return d.atStartOfDay(BusinessClock.BUSINESS_ZONE).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
    }

    private static LocalDate manila(Instant i) {
        return i == null ? null : i.atZone(BusinessClock.BUSINESS_ZONE).toLocalDate();
    }

    /** Lookups shared by one report run, and the filters applied to each check. */
    private final class Run {
        final Map<Long, DisbursementApi.Payable> dvs = new HashMap<>();
        final Map<Long, BankAccountDirectory.BankAccountRef> bankRefs = new HashMap<>();
        final Map<Long, String> names = new HashMap<>();
        final Map<Long, String> offices = new HashMap<>();
        final ReportingDimensions.Filter by;
        final Filters filters;
        final Long bankId;
        final ph.gov.pcso.fas.shared.security.OfficeFilter inScope;

        Run(Filters f, LocalDate asOf, ph.gov.pcso.fas.shared.security.DataScope visible) {
            this.filters = f;
            this.by = dimensions.filter(f.dimension(), asOf);
            var chosen = f.bankAccountId() == null ? null : banks.find(f.bankAccountId()).orElseThrow(() -> new Errors.NotFound("Bank account"));
            if (chosen != null && !visible.allows(chosen.orgUnitId(), chosen.fundCode())) {
                throw access.outOfScope(CheckService.READ, "Bank account"); // Inc 164
            }
            this.bankId = chosen == null ? null : chosen.id();
            this.inScope = BankAccountDirectory.inScope(visible, "c.bank_account_id", "sr");
        }

        DisbursementApi.Payable dv(long id) {
            return dvs.computeIfAbsent(id, k -> vouchers.findById(k).orElseThrow());
        }

        BankAccountDirectory.BankAccountRef bank(long id) {
            return bankRefs.computeIfAbsent(id, k -> banks.findById(k).orElseThrow());
        }

        String user(Long id) {
            return id == null ? null : names.computeIfAbsent(id, k -> users.find(k).map(UserDirectory.UserRef::displayName).orElse("user " + k));
        }

        String office(long unitId) {
            return offices.computeIfAbsent(unitId, k -> org.unit(k).map(OrgDirectory.UnitRef::code).orElse(""));
        }

        /** Whether the check passes the bank account, fund and office filters. */
        boolean wanted(Row r) {
            return (bankId == null || bankId == r.bankId()) && (filters.fundCode() == null || filters.fundCode().equals(bank(r.bankId()).fundCode()))
                    && by.includes(dv(r.dvId()).orgUnitId());
        }

        Map<String, Object> params() {
            var p = new HashMap<String, Object>();
            p.put("bank", new SqlParameterValue(Types.BIGINT, bankId));
            p.putAll(inScope.params());
            return p;
        }
    }

    /** Who signed the check and when, countersignature first. */
    record Signature(int level, String role, String signedBy, Instant signedAt) {
    }

    private static List<Signature> signatures(Run run, Row r) {
        var out = new ArrayList<Signature>();
        if (r.signed1By() != null) {
            out.add(new Signature(1, "Countersignature", run.user(r.signed1By()), r.signed1At()));
        }
        if (r.signed2By() != null) {
            out.add(new Signature(2, "Principal signature", run.user(r.signed2By()), r.signed2At()));
        }
        if (r.signed3By() != null) {
            out.add(new Signature(3, "Third signature", run.user(r.signed3By()), r.signed3At()));
        }
        return out;
    }

    private static String level(int level) {
        return level == 1 ? "countersignature" : level == 2 ? "principal signature" : "third signature";
    }

    // --- (9) status of checks as at a date -------------------------------------------------------------------------

    /** The status categories of TOR 10.1.14(9), in report order. */
    static final Map<String, String> CATEGORIES = categories();

    private static Map<String, String> categories() {
        var m = new LinkedHashMap<String, String>();
        m.put("PREPARED", "Prepared, awaiting signatures");
        m.put("ON_HAND", "Signed, unreleased (on hand)");
        m.put("RELEASED", "Released, not yet negotiated");
        m.put("NEGOTIATED", "Negotiated (paid by the bank)");
        m.put("STALE_PENDING", "Stale or lost, awaiting approval");
        m.put("STALE", "Stale or lost");
        m.put("CANCEL_PENDING", "Cancellation awaiting approval");
        m.put("SPOILED", "Spoiled");
        m.put("RETURNED", "Returned");
        m.put("CANCELLED", "Cancelled");
        return m;
    }

    record StatusRow(UUID checkId, String category, String bankAccountCode, String fundCode, String office, String checkNo, LocalDate checkDate,
            String dvNo, String payee, BigDecimal amount, Instant releasedAt, String releasedTo, LocalDate clearedOn, long daysOutstanding, String note) {
    }

    record StatusTotal(String category, String label, long checks, BigDecimal amount) {
    }

    record StatusReport(LocalDate from, LocalDate to, List<StatusTotal> totals, List<StatusRow> rows, long checks, BigDecimal amount, String coverage) {
    }

    /**
     * Every check dated from {@code from} to {@code to}, with its status as at the end of {@code to} (from its status
     * history; a released check the bank paid by then is negotiated), totalled per status.
     */
    @Transactional(readOnly = true)
    public StatusReport status(LocalDate from, LocalDate to, Filters filters) {
        var visible = access.requireAny(CheckService.READ);
        range(from, to);
        var run = new Run(filters, to, visible);
        var p = run.params();
        p.put("from", from);
        p.put("to", to);
        var list = rows(run, "c.check_date BETWEEN :from AND :to AND (:bank IS NULL OR c.bank_account_id = :bank)", p).stream().filter(run::wanted).toList();
        var history = history(list);
        var end = utcStart(to.plusDays(1)).toInstant(ZoneOffset.UTC);
        var out = new ArrayList<StatusRow>();
        var totals = new LinkedHashMap<String, Object[]>();
        CATEGORIES.keySet().forEach(k -> totals.put(k, new Object[] {0L, BigDecimal.ZERO}));
        for (var r : list) {
            var status = r.status();
            for (var c : history.getOrDefault(r.id(), List.of())) {
                if (c.at().isBefore(end)) {
                    status = c.to();
                }
            }
            var category = switch (status) {
                case "PREPARED", "PARTLY_SIGNED" -> "PREPARED";
                case "AVAILABLE" -> "ON_HAND";
                case "RELEASED" -> r.clearedOn() != null && !r.clearedOn().isAfter(to) ? "NEGOTIATED" : "RELEASED";
                case "STALE_PENDING" -> "STALE_PENDING";
                case "STALE" -> "STALE";
                case "CANCEL_PENDING" -> "CANCEL_PENDING";
                default -> r.cancelKind() == null ? "CANCELLED" : r.cancelKind();
            };
            var dv = run.dv(r.dvId());
            var bank = run.bank(r.bankId());
            var note = switch (category) {
                case "NEGOTIATED" -> "Paid by the bank on " + r.clearedOn();
                case "SPOILED", "RETURNED", "CANCELLED", "CANCEL_PENDING", "STALE", "STALE_PENDING" -> r.reason();
                default -> null;
            };
            out.add(new StatusRow(r.publicId(), category, bank.code(), bank.fundCode(), run.office(dv.orgUnitId()), r.checkNo(), r.checkDate(), dv.dvNo(),
                    r.payee(), r.amount(), r.releasedAt() != null && r.releasedAt().isBefore(end) ? r.releasedAt() : null,
                    r.releasedAt() != null && r.releasedAt().isBefore(end) ? r.releasedTo() : null,
                    "NEGOTIATED".equals(category) ? r.clearedOn() : null, ChronoUnit.DAYS.between(r.checkDate(), to), note));
            var t = totals.get(category);
            t[0] = (Long) t[0] + 1;
            t[1] = ((BigDecimal) t[1]).add(r.amount());
        }
        out.sort(Comparator.comparing((StatusRow x) -> new ArrayList<>(CATEGORIES.keySet()).indexOf(x.category())).thenComparing(StatusRow::checkDate)
                .thenComparing(StatusRow::bankAccountCode).thenComparing(StatusRow::checkNo));
        var sums = new ArrayList<StatusTotal>();
        totals.forEach((k, t) -> sums.add(new StatusTotal(k, CATEGORIES.get(k), (Long) t[0], (BigDecimal) t[1])));
        return new StatusReport(from, to, sums, out, out.size(), out.stream().map(StatusRow::amount).reduce(BigDecimal.ZERO, BigDecimal::add), run.by.label());
    }

    // --- (6) spoiled, returned and cancelled ---------------------------------------------------------------------------

    record CancelRow(UUID checkId, String kind, String bankAccountCode, String fundCode, String office, String checkNo, LocalDate checkDate, String dvNo,
            String payee, BigDecimal amount, String reason, String requestedBy, Instant requestedAt, String approvedBy, Instant approvedAt, String status) {
    }

    record CancelReport(LocalDate from, LocalDate to, List<CancelRow> rows, List<StatusTotal> totals, String coverage) {
    }

    /**
     * Checks spoiled, returned or cancelled in the period (by the date the request was made), approved or still awaiting
     * approval, with the reason, the requester and the approver.
     */
    @Transactional(readOnly = true)
    public CancelReport cancelled(LocalDate from, LocalDate to, Filters filters) {
        var visible = access.requireAny(CheckService.READ);
        range(from, to);
        var run = new Run(filters, to, visible);
        var p = run.params();
        p.put("start", utcStart(from));
        p.put("end", utcStart(to.plusDays(1)));
        var list = rows(run, """
                c.status IN ('CANCEL_PENDING', 'CANCELLED') AND (:bank IS NULL OR c.bank_account_id = :bank)
                AND EXISTS (SELECT 1 FROM chk.check_status_history h WHERE h.check_id = c.id AND h.to_status = 'CANCEL_PENDING'
                            AND h.changed_at >= :start AND h.changed_at < :end)""", p).stream().filter(run::wanted).toList();
        var history = history(list);
        var out = new ArrayList<CancelRow>();
        var totals = new LinkedHashMap<String, Object[]>();
        for (var k : List.of("SPOILED", "RETURNED", "CANCELLED")) {
            totals.put(k, new Object[] {0L, BigDecimal.ZERO});
        }
        for (var r : list) {
            Change asked = null;
            Change done = null;
            for (var c : history.getOrDefault(r.id(), List.of())) {
                if ("CANCEL_PENDING".equals(c.to())) {
                    asked = c;
                } else if ("CANCELLED".equals(c.to())) {
                    done = c;
                }
            }
            var dv = run.dv(r.dvId());
            var bank = run.bank(r.bankId());
            var kind = r.cancelKind() == null ? "CANCELLED" : r.cancelKind();
            out.add(new CancelRow(r.publicId(), kind, bank.code(), bank.fundCode(), run.office(dv.orgUnitId()), r.checkNo(), r.checkDate(), dv.dvNo(),
                    r.payee(), r.amount(), r.reason(), asked == null ? null : run.user(asked.by()), asked == null ? null : asked.at(),
                    done == null ? null : run.user(done.by()), done == null ? null : done.at(), r.status()));
            if ("CANCELLED".equals(r.status())) {
                var t = totals.get(kind);
                t[0] = (Long) t[0] + 1;
                t[1] = ((BigDecimal) t[1]).add(r.amount());
            }
        }
        var sums = new ArrayList<StatusTotal>();
        totals.forEach((k, t) -> sums.add(new StatusTotal(k, CATEGORIES.get(k), (Long) t[0], (BigDecimal) t[1])));
        return new CancelReport(from, to, out, sums, run.by.label());
    }

    // --- (7) available for release, (8) not yet available ----------------------------------------------------------

    record ReleaseRow(UUID checkId, String bankAccountCode, String fundCode, String office, String checkNo, LocalDate checkDate, String dvNo, String payee,
            BigDecimal amount, String preparedBy, Instant preparedAt, List<Signature> signatures, String reason, Instant since, long daysWaiting) {
    }

    record ReleaseReport(LocalDate asOf, List<ReleaseRow> rows, long checks, BigDecimal amount, String coverage) {
    }

    /** Checks signed by every signatory their amount needs and not yet released: on hand, available for release. */
    @Transactional(readOnly = true)
    public ReleaseReport availableForRelease(Filters filters) {
        var visible = access.requireAny(CheckService.READ);
        var today = clock.today();
        var run = new Run(filters, today, visible);
        var list = rows(run, "c.status = 'AVAILABLE' AND (:bank IS NULL OR c.bank_account_id = :bank)", run.params()).stream().filter(run::wanted).toList();
        var history = history(list);
        var out = new ArrayList<ReleaseRow>();
        for (var r : list) {
            var since = history.getOrDefault(r.id(), List.of()).stream().filter(c -> "AVAILABLE".equals(c.to())).map(Change::at).reduce((a, b) -> b)
                    .orElse(r.preparedAt());
            out.add(release(run, r, "Signed; ready for release", since, today));
        }
        return new ReleaseReport(today, out, out.size(), out.stream().map(ReleaseRow::amount).reduce(BigDecimal.ZERO, BigDecimal::add), run.by.label());
    }

    /**
     * Checks prepared but not yet available for release, with the reason: the signature each waits for (and the step of
     * how many), a signature refused, or a cancellation awaiting approval.
     */
    @Transactional(readOnly = true)
    public ReleaseReport notYetAvailable(Filters filters) {
        var visible = access.requireAny(CheckService.READ);
        var today = clock.today();
        var run = new Run(filters, today, visible);
        var list = rows(run, "c.status IN ('PREPARED', 'PARTLY_SIGNED', 'CANCEL_PENDING') AND (:bank IS NULL OR c.bank_account_id = :bank)", run.params())
                .stream().filter(run::wanted).toList();
        var history = history(list);
        var out = new ArrayList<ReleaseRow>();
        for (var r : list) {
            var changes = history.getOrDefault(r.id(), List.of());
            var since = changes.isEmpty() ? r.preparedAt() : changes.get(changes.size() - 1).at();
            String reason;
            if ("CANCEL_PENDING".equals(r.status())) {
                reason = words(r.cancelKind() == null ? "CANCELLED" : r.cancelKind()) + " — cancellation awaiting approval: " + r.reason();
            } else {
                var open = workflow.openStep(CheckService.SIGN_WORKFLOW, r.publicId().toString());
                if (open.isPresent()) {
                    var o = open.get();
                    reason = "Waiting for the " + level(CheckService.levelOf(o.approverPermission(), o.stepNo())) + " (signature " + o.stepNo() + " of "
                            + o.stepCount() + ")";
                } else {
                    var refused = changes.stream().filter(c -> c.reason() != null && c.reason().endsWith("refused")).map(Change::reason).reduce((a, b) -> b);
                    reason = refused.map(x -> "Signing refused (" + x + "): cancel the check and prepare another").orElse("Waiting for signatures");
                }
            }
            out.add(release(run, r, reason, since, today));
        }
        return new ReleaseReport(today, out, out.size(), out.stream().map(ReleaseRow::amount).reduce(BigDecimal.ZERO, BigDecimal::add), run.by.label());
    }

    private ReleaseRow release(Run run, Row r, String reason, Instant since, LocalDate today) {
        var dv = run.dv(r.dvId());
        var bank = run.bank(r.bankId());
        return new ReleaseRow(r.publicId(), bank.code(), bank.fundCode(), run.office(dv.orgUnitId()), r.checkNo(), r.checkDate(), dv.dvNo(), r.payee(),
                r.amount(), run.user(r.preparedBy()), r.preparedAt(), signatures(run, r), reason, since, ChronoUnit.DAYS.between(manila(since), today));
    }

    private static String words(String code) {
        var s = code.toLowerCase(Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    // --- (10), (11) time monitoring per user ---------------------------------------------------------------------------

    /**
     * One check: the voucher's approval (received by the cash division), preparation, signatures, availability and release,
     * and the hours between them; {@code totalHours} from the voucher's approval to the release (or to now while unreleased).
     */
    record TimeRow(UUID checkId, String preparedBy, String bankAccountCode, String checkNo, String dvNo, String payee, BigDecimal amount,
            Instant voucherApprovedAt, Instant preparedAt, List<Signature> signatures, Instant availableAt, Instant releasedAt, BigDecimal hoursToPrepare,
            BigDecimal hoursToSign, BigDecimal hoursToRelease, BigDecimal totalHours, boolean released, Boolean withinTarget, BigDecimal workingHours) {
    }

    /** Per preparer: checks, average hours of each stage and in all, and how many met the target. */
    record UserTimes(String preparedBy, long checks, BigDecimal amount, BigDecimal avgHoursToPrepare, BigDecimal avgHoursToSign,
            BigDecimal avgHoursToRelease, BigDecimal avgTotalHours, long notYetReleased, long overTarget, BigDecimal percentWithinTarget) {
    }

    /** {@code targetBasis}: WORKING_HOURS (office hours on working days) or ELAPSED_HOURS, how the target is counted. */
    record TimeMonitor(LocalDate from, LocalDate to, Integer targetHours, List<UserTimes> users, UserTimes overall, List<TimeRow> checks, String coverage,
            String targetBasis) {
    }

    /**
     * For checks prepared in the period (cancelled ones left out): each check's times, and per preparer the averages and
     * the checks over the target time from the voucher's approval to release.
     */
    @Transactional(readOnly = true)
    public TimeMonitor timeMonitor(LocalDate from, LocalDate to, Filters filters) {
        var visible = access.requireAny(CheckService.READ);
        range(from, to);
        var run = new Run(filters, to, visible);
        Integer target = config.effective(SLA_KEY, to).map(v -> Integer.parseInt(v.value().trim())).orElse(null);
        var basis = config.effective(SLA_BASIS_KEY, to).map(v -> v.value().trim().toUpperCase()).filter("WORKING_HOURS"::equals).orElse("ELAPSED_HOURS");
        var working = "WORKING_HOURS".equals(basis) && workingHours != null ? workingHours.workingMinutes() : null;
        var p = run.params();
        p.put("start", utcStart(from));
        p.put("end", utcStart(to.plusDays(1)));
        var list = rows(run, "c.prepared_at >= :start AND c.prepared_at < :end AND c.status NOT IN ('CANCELLED', 'CANCEL_PENDING') "
                + "AND (:bank IS NULL OR c.bank_account_id = :bank)", p).stream().filter(run::wanted).toList();
        var history = history(list);
        var now = clock.now();
        var rows = new ArrayList<TimeRow>();
        for (var r : list) {
            var dv = run.dv(r.dvId());
            var available = history.getOrDefault(r.id(), List.of()).stream().filter(c -> "AVAILABLE".equals(c.to())).map(Change::at).findFirst().orElse(null);
            var approved = dv.approvedAt();
            var end = r.releasedAt() != null ? r.releasedAt() : now;
            var total = approved == null ? null : hours(Duration.between(approved, end));
            var workingTotal = working == null || approved == null ? null : hours(Duration.ofMinutes(working.applyAsLong(approved, end)));
            var measured = working == null ? total : workingTotal;
            Boolean within = target == null || measured == null ? null : measured.compareTo(BigDecimal.valueOf(target)) <= 0;
            rows.add(new TimeRow(r.publicId(), run.user(r.preparedBy()), run.bank(r.bankId()).code(), r.checkNo(), dv.dvNo(), r.payee(), r.amount(), approved,
                    r.preparedAt(), signatures(run, r), available, r.releasedAt(), approved == null ? null : hours(Duration.between(approved, r.preparedAt())),
                    available == null ? null : hours(Duration.between(r.preparedAt(), available)),
                    available == null || r.releasedAt() == null ? null : hours(Duration.between(available, r.releasedAt())), total, r.releasedAt() != null, within,
                    workingTotal));
        }
        var byUser = new TreeMap<String, List<TimeRow>>();
        rows.forEach(x -> byUser.computeIfAbsent(x.preparedBy(), k -> new ArrayList<>()).add(x));
        var users = new ArrayList<UserTimes>();
        byUser.forEach((name, xs) -> users.add(times(name, xs)));
        rows.sort(Comparator.comparing(TimeRow::preparedBy).thenComparing(TimeRow::preparedAt));
        return new TimeMonitor(from, to, target, users, times("All preparers", rows), rows, run.by.label(), basis);
    }

    private static UserTimes times(String name, List<TimeRow> xs) {
        var judged = xs.stream().filter(x -> x.withinTarget() != null).toList();
        var over = judged.stream().filter(x -> !x.withinTarget()).count();
        return new UserTimes(name, xs.size(), xs.stream().map(TimeRow::amount).reduce(BigDecimal.ZERO, BigDecimal::add), avg(xs, TimeRow::hoursToPrepare),
                avg(xs, TimeRow::hoursToSign), avg(xs, TimeRow::hoursToRelease), avg(xs.stream().filter(TimeRow::released).toList(), TimeRow::totalHours),
                xs.stream().filter(x -> !x.released()).count(), over, judged.isEmpty() ? null
                        : BigDecimal.valueOf(100L * (judged.size() - over)).divide(BigDecimal.valueOf(judged.size()), 1, RoundingMode.HALF_UP));
    }

    private static BigDecimal avg(List<TimeRow> xs, java.util.function.Function<TimeRow, BigDecimal> f) {
        var vs = xs.stream().map(f).filter(java.util.Objects::nonNull).toList();
        return vs.isEmpty() ? null : vs.stream().reduce(BigDecimal.ZERO, BigDecimal::add).divide(BigDecimal.valueOf(vs.size()), 1, RoundingMode.HALF_UP);
    }

    private static BigDecimal hours(Duration d) {
        return BigDecimal.valueOf(Math.max(0, d.toMinutes())).divide(BigDecimal.valueOf(60), 1, RoundingMode.HALF_UP);
    }

    // --- (14) Checks and ADA Disbursements Record (App. 34) ---------------------------------------------------------

    /** {@code deposit}: deposits and transfers in; {@code check}: checks issued; {@code ada}: transfers out and other debits. */
    record CheckAdaRow(LocalDate date, String dvNo, LocalDate dvDate, String checkNo, LocalDate checkDate, LocalDate releasedOn, String payee,
            String nature, BigDecimal deposit, BigDecimal check, BigDecimal ada, BigDecimal balance, String status, String signatories, UUID checkId) {
    }

    record CheckAdaRecord(String bankAccountCode, String bankName, String fundCode, String glAccountCode, LocalDate from, LocalDate to, BigDecimal opening,
            List<CheckAdaRow> rows, BigDecimal deposits, BigDecimal checks, BigDecimal adas, BigDecimal closing, BigDecimal closingPerBooks) {
    }

    /**
     * The bank account's record for the period: its book balance at the start; the collections deposited and the transfers
     * in; the checks written (cancelled ones shown, not counted) and the transfers out; the balance after each line; and a
     * last line for the other entries in the account per books (bank charges, interest, transfers of allocated
     * collections …), so it closes on the book balance. The book balance is the cash account's for the fund, which is
     * the bank account's alone when each bank account has its own cash account, as the chart intends.
     */
    @Transactional(readOnly = true)
    public CheckAdaRecord checkAdaRecord(UUID bankAccountId, LocalDate from, LocalDate to) {
        var visible = access.requireAny(CheckService.READ);
        range(from, to);
        if (bankAccountId == null) {
            throw new Errors.RuleViolation("REQUIRED", "Choose the bank account");
        }
        var bank = banks.find(bankAccountId).orElseThrow(() -> new Errors.NotFound("Bank account"));
        var run = new Run(Filters.of(bankAccountId, null, null), to, visible);
        var opening = ledger.bookBalanceAsOf(bank.glAccountCode(), bank.fundCode(), from.minusDays(1));
        var closingBooks = ledger.bookBalanceAsOf(bank.glAccountCode(), bank.fundCode(), to);
        var lines = new ArrayList<CheckAdaRow>();
        for (var m : movements.movements(bank.id(), from, to)) {
            var in = !"TRANSFER_OUT".equals(m.kind());
            lines.add(new CheckAdaRow(m.date(), m.reference(), null, null, null, null, null, m.particulars(), in ? m.amount() : null, null,
                    in ? null : m.amount(), null, m.kind(), null, null));
        }
        var p = run.params();
        p.put("from", from);
        p.put("to", to);
        for (var r : rows(run, "c.bank_account_id = :bank AND c.check_date BETWEEN :from AND :to", p)) {
            var dv = run.dv(r.dvId());
            var cancelled = "CANCELLED".equals(r.status());
            lines.add(new CheckAdaRow(r.checkDate(), dv.dvNo(), dv.dvDate(), r.checkNo(), r.checkDate(), manila(r.releasedAt()), r.payee(), dv.particulars(),
                    null, cancelled ? BigDecimal.ZERO : r.amount(), null, null, r.status(), String.join("; ", signatures(run, r).stream()
                            .map(s -> s.role().toLowerCase(Locale.ROOT) + ": " + s.signedBy()).toList()), r.publicId()));
        }
        lines.sort(Comparator.comparing(CheckAdaRow::date).thenComparing(x -> x.checkNo() == null ? 0 : 1)
                .thenComparing(x -> x.checkNo() == null ? x.dvNo() : x.checkNo()));
        var out = new ArrayList<CheckAdaRow>();
        var running = opening;
        var deposits = BigDecimal.ZERO;
        var checks = BigDecimal.ZERO;
        var adas = BigDecimal.ZERO;
        for (var x : lines) {
            if (x.deposit() != null) {
                running = running.add(x.deposit());
                deposits = deposits.add(x.deposit());
            }
            if (x.check() != null) {
                running = running.subtract(x.check());
                checks = checks.add(x.check());
            }
            if (x.ada() != null) {
                running = running.subtract(x.ada());
                adas = adas.add(x.ada());
            }
            out.add(new CheckAdaRow(x.date(), x.dvNo(), x.dvDate(), x.checkNo(), x.checkDate(), x.releasedOn(), x.payee(), x.nature(), x.deposit(), x.check(),
                    x.ada(), running, x.status(), x.signatories(), x.checkId()));
        }
        var other = closingBooks.subtract(running);
        if (other.signum() != 0) {
            var inflow = other.signum() > 0;
            out.add(new CheckAdaRow(to, "Per books", null, null, null, null, null, "Other entries in the account per books in the period",
                    inflow ? other : null, null, inflow ? null : other.negate(), closingBooks, "PER_BOOKS", null, null));
            if (inflow) {
                deposits = deposits.add(other);
            } else {
                adas = adas.add(other.negate());
            }
        }
        return new CheckAdaRecord(bank.code(), bank.bankName(), bank.fundCode(), bank.glAccountCode(), from, to, opening, out, deposits, checks, adas,
                closingBooks, closingBooks);
    }

    private static void range(LocalDate from, LocalDate to) {
        if (from == null || to == null || to.isBefore(from)) {
            throw new Errors.RuleViolation("INVALID_RANGE", "Give a from and to date, from not after to");
        }
    }
}
