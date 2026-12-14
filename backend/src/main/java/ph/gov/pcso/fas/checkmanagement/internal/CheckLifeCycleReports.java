package ph.gov.pcso.fas.checkmanagement.internal;

import static ph.gov.pcso.fas.checkmanagement.internal.CheckJournalVouchers.instant;
import static ph.gov.pcso.fas.checkmanagement.internal.CheckJournalVouchers.utc;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.cashmanagement.BankAccountDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Monitoring checks from preparation to release and beyond (TOR 15.7, 15.12, 15.5):
 * <ul>
 * <li>the timeline of one check: every status change, signature, custody tag, release (receiver, ID, official receipt),
 * report of checks disbursed, journal and the bank's payment, with how long each stage took;</li>
 * <li>the monitor as of any date: each check's stage on that date (rebuilt from its history, not today's status), how
 * long it has been there, whether it is on hand and reported as disbursed, totals per stage;</li>
 * <li>the list of stale checks as of any date: released checks not paid by the bank by then whose stale period had run,
 * with whether they were tagged and their JEV;</li>
 * <li>the paid tags of vouchers: each voucher (and each of its billings) paid or unpaid, by whom, when and how.</li>
 * </ul>
 */
@Service
class CheckLifeCycleReports {

    private final JdbcClient jdbc;
    private final BankAccountDirectory banks;
    private final StalePeriod stalePeriod;
    private final UserDirectory users;
    private final AccessGuard access;
    private final BusinessClock clock;
    private final CheckJournalVouchers jevs;
    private final ph.gov.pcso.fas.systemconfiguration.ConfigLookup config;

    CheckLifeCycleReports(JdbcClient jdbc, BankAccountDirectory banks, StalePeriod stalePeriod, UserDirectory users, AccessGuard access,
            BusinessClock clock, CheckJournalVouchers jevs, ph.gov.pcso.fas.systemconfiguration.ConfigLookup config) {
        this.config = config;
        this.jdbc = jdbc;
        this.banks = banks;
        this.stalePeriod = stalePeriod;
        this.users = users;
        this.access = access;
        this.clock = clock;
        this.jevs = jevs;
    }

    /** Readable names of the stages (no codes on screen). */
    static final Map<String, String> STAGE = Map.ofEntries(Map.entry("PREPARED", "Prepared, awaiting signatures"),
            Map.entry("PARTLY_SIGNED", "Partly signed"), Map.entry("AVAILABLE", "Available for release"), Map.entry("RELEASED", "Released, outstanding"),
            Map.entry("NEGOTIATED", "Paid by the bank"), Map.entry("STALE_PENDING", "Tagged stale, awaiting approval"), Map.entry("STALE", "Stale"),
            Map.entry("CANCEL_PENDING", "Cancellation awaiting approval"), Map.entry("CANCELLED", "Cancelled or void"));

    private record Row(long id, UUID publicId, String checkNo, long bankId, String payee, BigDecimal amount, LocalDate checkDate, String status,
            Instant preparedAt, Instant releasedAt, String releasedTo, LocalDate clearedOn, String dvNo, String cancelKind, String reason) {
    }

    private record Change(String from, String to, Long by, Instant at, String reason) {
    }

    private List<Row> rows(String where, Map<String, ?> params) {
        return jdbc.sql("""
                SELECT c.id, c.public_id, c.check_no, c.bank_account_id, c.payee_name, c.amount, c.check_date, c.status, c.prepared_at, c.released_at,
                       c.released_to, c.cleared_on, v.dv_no, c.cancel_kind, c.status_reason
                FROM chk.[check] c JOIN ap.disbursement_voucher v ON v.id = c.dv_id JOIN cash.bank_account b ON b.id = c.bank_account_id
                WHERE %s ORDER BY c.check_date, b.code, c.check_no""".formatted(where)).params(params)
                .query((rs, n) -> new Row(rs.getLong(1), UUID.fromString(rs.getString(2)), rs.getString(3), rs.getLong(4), rs.getString(5), rs.getBigDecimal(6),
                        rs.getObject(7, LocalDate.class), rs.getString(8), instant(rs.getObject(9, LocalDateTime.class)),
                        instant(rs.getObject(10, LocalDateTime.class)), rs.getString(11), rs.getObject(12, LocalDate.class), rs.getString(13), rs.getString(14),
                        rs.getString(15))).list();
    }

    private Map<Long, List<Change>> history(List<Long> ids) {
        var out = new HashMap<Long, List<Change>>();
        for (int i = 0; i < ids.size(); i += 1000) {
            jdbc.sql("""
                    SELECT check_id, from_status, to_status, changed_by, changed_at, reason FROM chk.check_status_history
                    WHERE check_id IN (:ids) ORDER BY check_id, changed_at, id""").param("ids", ids.subList(i, Math.min(ids.size(), i + 1000)))
                    .query((rs, n) -> Map.entry(rs.getLong(1), new Change(rs.getString(2), rs.getString(3), rs.getObject(4, Long.class),
                            instant(rs.getObject(5, LocalDateTime.class)), rs.getString(6))))
                    .list().forEach(e -> out.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).add(e.getValue()));
        }
        return out;
    }

    // --- one check's timeline --------------------------------------------------------------------------------------

    record Event(Instant at, LocalDate date, String what, String by, String detail) {
    }

    record Stage(String name, Instant from, Instant to, BigDecimal hours, boolean open) {
    }

    record Timeline(UUID checkId, String checkNo, String bankAccountCode, String payee, BigDecimal amount, LocalDate checkDate, String dvNo, String stage,
            List<String> tags, List<Event> events, List<Stage> stages, List<CheckJournalVouchers.Jev> journalVouchers) {
    }

    @Transactional(readOnly = true)
    public Timeline timeline(UUID checkId) {
        access.requireAny(CheckService.READ);
        var r = rows("c.public_id = :id", Map.of("id", checkId)).stream().findFirst().orElseThrow(() -> new Errors.NotFound("Check"));
        var account = banks.findById(r.bankId()).orElseThrow();
        access.requireRecord(CheckService.READ, account.orgUnitId(), account.fundCode(), "Check"); // Inc 164
        var events = new ArrayList<Event>();
        var changes = history(List.of(r.id())).getOrDefault(r.id(), List.of());
        Instant firstSignature = null;
        Instant available = null;
        for (var c : changes) {
            events.add(new Event(c.at(), null, changeText(c), name(c.by()), c.reason()));
            if (firstSignature == null && "PARTLY_SIGNED".equals(c.to()) && !"PARTLY_SIGNED".equals(c.from()) && c.reason() != null && !c.reason().contains("refused")) {
                firstSignature = c.at();
            }
            if ("AVAILABLE".equals(c.to())) {
                available = c.at();
            }
        }
        jdbc.sql("SELECT custodian, location, note, tagged_by, tagged_at FROM chk.check_on_hand WHERE check_id = :c ORDER BY tagged_at")
                .param("c", r.id()).query((rs, n) -> new Event(instant(rs.getObject(5, LocalDateTime.class)), null, "Tagged on hand",
                        name(rs.getLong(4)), "with " + rs.getString(1) + (rs.getString(2) == null ? "" : " at " + rs.getString(2))
                                + (rs.getString(3) == null ? "" : " (" + rs.getString(3) + ")"))).list().forEach(events::add);
        jdbc.sql("""
                SELECT id_type, id_number, authority, payee_or_no, payee_or_date, recorded_by, recorded_at, or_recorded_by, or_recorded_at
                FROM chk.check_release_detail WHERE check_id = :c""").param("c", r.id()).query((rs, n) -> {
                    var list = new ArrayList<Event>();
                    list.add(new Event(instant(rs.getObject(7, LocalDateTime.class)), null, "Receiver's identification recorded", name(rs.getLong(6)),
                            rs.getString(1) + " " + rs.getString(2) + (rs.getString(3) == null ? "" : "; authority: " + rs.getString(3))));
                    if (rs.getString(4) != null) {
                        list.add(new Event(instant(rs.getObject(9, LocalDateTime.class)), null, "Payee's official receipt recorded",
                                name(rs.getObject(8, Long.class)), "OR " + rs.getString(4) + " dated " + rs.getObject(5, LocalDate.class)));
                    }
                    return list;
                }).list().forEach(events::addAll);
        jdbc.sql("""
                SELECT d.report_no, d.prepared_by, d.prepared_at, d.status, d.decided_by, d.decided_at, x.active
                FROM chk.disbursement_report_check x JOIN chk.disbursement_report d ON d.id = x.report_id WHERE x.check_id = :c ORDER BY d.prepared_at""")
                .param("c", r.id()).query((rs, n) -> {
                    var list = new ArrayList<Event>();
                    list.add(new Event(instant(rs.getObject(3, LocalDateTime.class)), null, "Reported as disbursed", name(rs.getLong(2)),
                            "report of checks disbursed " + rs.getString(1)));
                    if (rs.getObject(5, Long.class) != null) {
                        list.add(new Event(instant(rs.getObject(6, LocalDateTime.class)), null, "RECEIVED".equals(rs.getString(4))
                                ? "Report received by accounting" : "Report returned by accounting", name(rs.getLong(5)), rs.getString(1)));
                    }
                    return list;
                }).list().forEach(events::addAll);
        var journalVouchers = jevs.ofCheck(checkId);
        for (var j : journalVouchers) {
            events.add(new Event(j.preparedAt(), null, "Journal Entry Voucher generated, held for approval", j.preparedBy(), j.description()));
            if (j.decidedAt() != null) {
                events.add(new Event(j.decidedAt(), null, "POSTED".equals(j.status()) ? "Journal Entry Voucher approved and posted" : "Journal Entry Voucher "
                        + j.status().toLowerCase(Locale.ROOT), j.decidedBy(), j.journalNo() == null ? j.decisionReason() : "journal " + j.journalNo()));
            }
        }
        if (r.clearedOn() != null) {
            events.add(new Event(r.clearedOn().atTime(23, 59).atZone(BusinessClock.BUSINESS_ZONE).toInstant(), r.clearedOn(), "Paid by the bank (negotiated)",
                    null, "matched on the bank statement"));
        }
        events.sort(Comparator.comparing(Event::at, Comparator.nullsLast(Comparator.naturalOrder())));
        var now = clock.now();
        var stages = new ArrayList<Stage>();
        var released = r.releasedAt();
        var cleared = r.clearedOn() == null ? null : r.clearedOn().atTime(23, 59).atZone(BusinessClock.BUSINESS_ZONE).toInstant();
        var ended = "CANCELLED".equals(r.status()) || "STALE".equals(r.status());
        var endAt = ended && !changes.isEmpty() ? changes.getLast().at() : now;
        stages.add(stage("Preparation to first signature", r.preparedAt(), firstSignature, endAt));
        if (firstSignature != null || available != null) {
            stages.add(stage("Signing until available", firstSignature != null ? firstSignature : r.preparedAt(), available, endAt));
        }
        if (available != null) {
            stages.add(stage("Available until released", available, released, endAt));
        }
        if (released != null) {
            stages.add(stage("Released until paid by the bank", released, cleared, endAt));
        }
        stages.add(stage("Preparation to release (total)", r.preparedAt(), released, endAt));
        return new Timeline(r.publicId(), r.checkNo(), bankCode(r.bankId()), r.payee(), r.amount(), r.checkDate(), r.dvNo(), stageOf(r.status(), r.clearedOn(), null),
                tags(r), events, stages, journalVouchers);
    }

    private static Stage stage(String name, Instant from, Instant to, Instant now) {
        var end = to == null ? now : to;
        var hours = from == null ? null : BigDecimal.valueOf(Duration.between(from, end).toMinutes()).divide(BigDecimal.valueOf(60), 1, RoundingMode.HALF_UP);
        return new Stage(name, from, to, hours, to == null);
    }

    private List<String> tags(Row r) {
        var out = new ArrayList<String>();
        if (CheckTagging.UNRELEASED.contains(r.status()) && jdbc.sql("SELECT COUNT(*) FROM chk.check_on_hand WHERE check_id = :c").param("c", r.id())
                .query(Long.class).single() > 0) {
            out.add("On hand");
        }
        if ("AVAILABLE".equals(r.status())) {
            out.add("Available");
        }
        if (r.releasedAt() != null) {
            out.add("Released");
        }
        if (jdbc.sql("SELECT COUNT(*) FROM chk.disbursement_report_check WHERE check_id = :c AND active = 1").param("c", r.id()).query(Long.class).single() > 0) {
            out.add("Reported as disbursed");
        }
        if ("CANCELLED".equals(r.status())) {
            out.add("SPOILED".equals(r.cancelKind()) ? "Void" : "VOIDED".equals(r.cancelKind()) ? "Voided after release" : "RETURNED".equals(r.cancelKind())
                    ? "Returned" : "Cancelled");
        }
        if ("CANCEL_PENDING".equals(r.status()) && "VOIDED".equals(r.cancelKind())) {
            out.add("Void after release awaiting approval");
        }
        if ("STALE".equals(r.status())) {
            out.add(r.reason() != null && r.reason().startsWith("Lost") ? "Lost" : "Stale");
        }
        if (r.clearedOn() != null) {
            out.add("Paid by the bank");
        }
        return out;
    }

    private static String changeText(Change c) {
        if (c.from() == null) {
            return "Prepared";
        }
        if ("PARTLY_SIGNED".equals(c.to()) || c.from().equals(c.to())) {
            var r = c.reason() == null ? "" : c.reason();
            return r.contains("refused") ? "Signature refused" : r.contains("signature") && "PARTLY_SIGNED".equals(c.to()) ? "Signed"
                    : r.startsWith("not available") ? "Not available: principal signature missing" : "Note";
        }
        var why = c.reason() == null ? "" : c.reason();
        if ("RELEASED".equals(c.from()) && "CANCEL_PENDING".equals(c.to())) {
            return "Void after release asked (returned uncashed)"; // increment 110
        }
        if ("CANCEL_PENDING".equals(c.from()) && "CANCELLED".equals(c.to()) && why.startsWith("Voided after release")) {
            return "Voided after release (approved); the voucher awaits payment again";
        }
        if ("CANCEL_PENDING".equals(c.from()) && "RELEASED".equals(c.to())) {
            return "Void after release not approved; released again";
        }
        return switch (c.to()) {
            case "PARTLY_SIGNED" -> "Signed";
            case "AVAILABLE" -> "Available for release";
            case "RELEASED" -> "Released";
            case "CANCEL_PENDING" -> "Cancellation or void asked";
            case "CANCELLED" -> "Cancelled or voided";
            case "STALE_PENDING" -> "Tagged stale (or lost), awaiting approval";
            case "STALE" -> "Stale (approved)";
            default -> "Back to " + STAGE.getOrDefault(c.to(), c.to()).toLowerCase(Locale.ROOT);
        };
    }

    // --- monitor as of a date ----------------------------------------------------------------------------------------

    record MonitorRow(UUID checkId, String checkNo, String bankAccountCode, String fundCode, LocalDate checkDate, String dvNo, String payee, BigDecimal amount,
            String stageCode, String stage, LocalDate since, long daysInStage, long daysSincePrepared, boolean onHand, boolean reported, boolean staleDue,
            boolean overTarget) {
    }

    record StageTotal(String stageCode, String stage, int checks, BigDecimal amount, long oldestDays, BigDecimal averageDays) {
    }

    record Monitor(LocalDate asOf, String stalePeriod, Integer targetHours, List<StageTotal> stages, List<MonitorRow> checks) {
    }

    private record State(String status, Instant since) {
    }

    /** The status of a check at the end of a day, from its history. */
    private static State stateAt(List<Change> changes, Instant cutoff) {
        State s = null;
        for (var c : changes) {
            if (c.at() != null && c.at().isBefore(cutoff) && (s == null || !c.to().equals(s.status()))) {
                s = new State(c.to(), c.at());
            }
        }
        return s;
    }

    private static String stageOf(String status, LocalDate clearedOn, LocalDate asOf) {
        if (("RELEASED".equals(status) || "STALE_PENDING".equals(status)) && clearedOn != null && (asOf == null || !clearedOn.isAfter(asOf))) {
            return STAGE.get("NEGOTIATED");
        }
        return STAGE.getOrDefault(status, status);
    }

    /**
     * Every check prepared by the end of {@code asOf} (today if null) in the stage it was in that day: on a bank account
     * or fund, only those still in progress (not paid by the bank, cancelled or stale) unless {@code all}.
     */
    @Transactional(readOnly = true)
    public Monitor monitor(LocalDate asOf, UUID bankAccountId, String fund, boolean all) {
        var visible = access.requireAny(CheckService.READ);
        var d = asOf == null ? clock.today() : asOf;
        var cutoff = d.plusDays(1).atStartOfDay(BusinessClock.BUSINESS_ZONE).toInstant();
        var rows = filtered(d, bankAccountId, fund, visible);
        var hist = history(rows.stream().map(Row::id).toList());
        var onHand = idsWith("SELECT DISTINCT check_id FROM chk.check_on_hand WHERE tagged_at < :t", cutoff);
        var reported = idsWith("""
                SELECT x.check_id FROM chk.disbursement_report_check x JOIN chk.disbursement_report r ON r.id = x.report_id
                WHERE r.prepared_at < :t AND (x.active = 1 OR r.decided_at >= :t)""", cutoff);
        var rule = stalePeriod.on(d).orElse(null);
        Integer target = config.effective(CheckStatusReports.SLA_KEY, d).map(v -> Integer.valueOf(v.value().trim())).orElse(null);
        var out = new ArrayList<MonitorRow>();
        for (var r : rows) {
            var st = stateAt(hist.getOrDefault(r.id(), List.of()), cutoff);
            if (st == null) {
                continue;
            }
            var negotiated = r.clearedOn() != null && !r.clearedOn().isAfter(d) && ("RELEASED".equals(st.status()) || "STALE_PENDING".equals(st.status()));
            var code = negotiated ? "NEGOTIATED" : st.status();
            var finished = negotiated || "CANCELLED".equals(code) || "STALE".equals(code);
            if (finished && !all) {
                continue;
            }
            var since = negotiated ? r.clearedOn() : st.since().atZone(BusinessClock.BUSINESS_ZONE).toLocalDate();
            var prepared = r.preparedAt().atZone(BusinessClock.BUSINESS_ZONE).toLocalDate();
            var unreleased = CheckTagging.UNRELEASED.contains(code);
            var over = unreleased && target != null && Duration.between(r.preparedAt(), cutoff.isAfter(clock.now()) ? clock.now() : cutoff).toHours() > target;
            out.add(new MonitorRow(r.publicId(), r.checkNo(), bankCode(r.bankId()), bankFund(r.bankId()), r.checkDate(), r.dvNo(), r.payee(), r.amount(), code,
                    STAGE.getOrDefault(code, code), since, ChronoUnit.DAYS.between(since, d), ChronoUnit.DAYS.between(prepared, d),
                    unreleased && onHand.contains(r.id()), reported.contains(r.id()),
                    "RELEASED".equals(code) && rule != null && !rule.staleOn(r.checkDate()).isAfter(d), over));
        }
        var totals = new LinkedHashMap<String, List<MonitorRow>>();
        for (var code : List.of("PREPARED", "PARTLY_SIGNED", "AVAILABLE", "RELEASED", "STALE_PENDING", "CANCEL_PENDING", "NEGOTIATED", "STALE", "CANCELLED")) {
            totals.put(code, new ArrayList<>());
        }
        out.forEach(m -> totals.computeIfAbsent(m.stageCode(), k -> new ArrayList<>()).add(m));
        var stages = totals.entrySet().stream().filter(e -> !e.getValue().isEmpty()).map(e -> new StageTotal(e.getKey(), STAGE.getOrDefault(e.getKey(), e.getKey()),
                e.getValue().size(), e.getValue().stream().map(MonitorRow::amount).reduce(BigDecimal.ZERO, BigDecimal::add),
                e.getValue().stream().mapToLong(MonitorRow::daysInStage).max().orElse(0),
                BigDecimal.valueOf(e.getValue().stream().mapToLong(MonitorRow::daysInStage).sum()).divide(BigDecimal.valueOf(e.getValue().size()), 1,
                        RoundingMode.HALF_UP))).toList();
        return new Monitor(d, rule == null ? null : rule.label(), target, stages, out);
    }

    /** {@code visible}: the checks of the user's bank accounts only (Inc 164). */
    private List<Row> filtered(LocalDate d, UUID bankAccountId, String fund, ph.gov.pcso.fas.shared.security.DataScope visible) {
        Long bank = bankAccountId == null ? null : banks.find(bankAccountId).map(BankAccountDirectory.BankAccountRef::id).orElse(-1L);
        var f = fund == null || fund.isBlank() ? null : fund.trim().toUpperCase(Locale.ROOT);
        var inScope = BankAccountDirectory.inScope(visible, "c.bank_account_id", "lc");
        var params = new HashMap<String, Object>(inScope.params());
        params.put("t", utc(d.plusDays(1)));
        params.put("b", new SqlParameterValue(Types.BIGINT, bank));
        params.put("f", new SqlParameterValue(Types.NVARCHAR, f));
        return rows("c.prepared_at < :t AND (:b IS NULL OR c.bank_account_id = :b) AND (:f IS NULL OR b.fund_code = :f) AND " + inScope.sql(), params);
    }

    private java.util.Set<Long> idsWith(String sql, Instant cutoff) {
        return new java.util.HashSet<>(jdbc.sql(sql).param("t", utc(cutoff)).query(Long.class).list());
    }

    // --- stale checks as of a date ---------------------------------------------------------------------------------

    record StaleRow(UUID checkId, String bankAccountCode, String checkNo, LocalDate checkDate, LocalDate releasedOn, String dvNo, String payee,
            BigDecimal amount, LocalDate staleSince, long daysOutstanding, String tagging, LocalDate taggedOn, String journalNo, boolean canTag) {
    }

    record BankTotal(String bankAccountCode, int checks, BigDecimal amount) {
    }

    record StaleList(LocalDate asOf, String stalePeriod, List<StaleRow> checks, List<BankTotal> byBankAccount, BigDecimal total, BigDecimal notYetTagged) {
    }

    /**
     * The stale checks as of a date (TOR 15.7): checks released by then and not paid by the bank by then, whose stale
     * period (in force on that date) had run, and those tagged stale or lost by then, each with its tagging as it stood
     * that day and its JEV.
     */
    @Transactional(readOnly = true)
    public StaleList stale(LocalDate asOf, UUID bankAccountId, String fund) {
        var visible = access.requireAny(CheckService.READ);
        var d = asOf == null ? clock.today() : asOf;
        var cutoff = d.plusDays(1).atStartOfDay(BusinessClock.BUSINESS_ZONE).toInstant();
        var rule = stalePeriod.on(d).orElse(null);
        var rows = filtered(d, bankAccountId, fund, visible).stream().filter(r -> r.releasedAt() != null && r.releasedAt().isBefore(cutoff)).toList();
        var hist = history(rows.stream().map(Row::id).toList());
        var out = new ArrayList<StaleRow>();
        var today = clock.today();
        for (var r : rows) {
            var st = stateAt(hist.getOrDefault(r.id(), List.of()), cutoff);
            if (st == null || !List.of("RELEASED", "STALE_PENDING", "STALE").contains(st.status())) {
                continue;
            }
            var clearedBy = r.clearedOn() != null && !r.clearedOn().isAfter(d);
            if (clearedBy && "RELEASED".equals(st.status())) {
                continue;
            }
            var staleSince = rule == null ? null : rule.staleOn(r.checkDate());
            var due = staleSince != null && !staleSince.isAfter(d);
            if (!due && "RELEASED".equals(st.status())) {
                continue;
            }
            var lost = r.reason() != null && r.reason().startsWith("Lost");
            var tagging = switch (st.status()) {
                case "STALE" -> lost ? "Lost, approved" : "Tagged stale, approved";
                case "STALE_PENDING" -> (lost ? "Reported lost" : "Tagged stale") + ", awaiting approval";
                default -> "Not yet tagged";
            };
            String journalNo = null;
            if (!"RELEASED".equals(st.status())) {
                journalNo = jdbc.sql("SELECT TOP 1 journal_no FROM chk.check_jev WHERE check_id = :c AND status = 'POSTED' AND decided_at < :t ORDER BY id DESC")
                        .param("c", r.id()).param("t", utc(cutoff)).query(String.class).optional().orElse(null);
            }
            var canTag = "RELEASED".equals(r.status()) && r.clearedOn() == null && staleSince != null && !staleSince.isAfter(today);
            out.add(new StaleRow(r.publicId(), bankCode(r.bankId()), r.checkNo(), r.checkDate(), r.releasedAt().atZone(BusinessClock.BUSINESS_ZONE).toLocalDate(),
                    r.dvNo(), r.payee(), r.amount(), staleSince, ChronoUnit.DAYS.between(r.checkDate(), d), tagging,
                    "RELEASED".equals(st.status()) ? null : st.since().atZone(BusinessClock.BUSINESS_ZONE).toLocalDate(), journalNo, canTag));
        }
        var totals = new LinkedHashMap<String, BankTotal>();
        for (var r : out) {
            totals.merge(r.bankAccountCode(), new BankTotal(r.bankAccountCode(), 1, r.amount()),
                    (a, b) -> new BankTotal(a.bankAccountCode(), a.checks() + 1, a.amount().add(b.amount())));
        }
        return new StaleList(d, rule == null ? null : rule.label(), out, List.copyOf(totals.values()),
                out.stream().map(StaleRow::amount).reduce(BigDecimal.ZERO, BigDecimal::add),
                out.stream().filter(r -> "Not yet tagged".equals(r.tagging())).map(StaleRow::amount).reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    // --- paid tags -----------------------------------------------------------------------------------------------

    record Billing(String invoiceNo, LocalDate invoiceDate, BigDecimal amount, String description) {
    }

    record PaidRow(UUID dvId, String dvNo, LocalDate dvDate, String fundCode, String payee, BigDecimal netAmount, boolean paid, LocalDate paidOn,
            String method, String reference, String taggedBy, Instant taggedAt, String releasedTo, String payeeOrNo, LocalDate payeeOrDate,
            List<Billing> billings, String lifted) {
    }

    record PaidRegister(LocalDate from, LocalDate to, List<PaidRow> vouchers, int paid, BigDecimal paidAmount, int unpaid, BigDecimal unpaidAmount) {
    }

    /**
     * Vouchers paid in a period (paid tag date) and, unless {@code status} is PAID, the approved vouchers still unpaid,
     * each with its billings, who tagged it paid and when, how and under which reference (TOR 15.5).
     */
    @Transactional(readOnly = true)
    public PaidRegister paid(LocalDate from, LocalDate to, String fund, String status) {
        // Inc 164: by the voucher's office and fund
        var inScope = ph.gov.pcso.fas.shared.security.OfficeFilter.of(access.requireAny(CheckService.READ), "d.org_unit_id", "d.fund_code", "pd");
        var f = from == null ? clock.today().withDayOfMonth(1) : from;
        var t = to == null ? clock.today() : to;
        var s = status == null || status.isBlank() ? "ALL" : status.trim().toUpperCase(Locale.ROOT);
        var fd = new SqlParameterValue(Types.NVARCHAR, fund == null || fund.isBlank() ? null : fund.trim().toUpperCase(Locale.ROOT));
        var out = new ArrayList<PaidRow>();
        record Head(long id, UUID publicId, String dvNo, LocalDate dvDate, String fund, String payee, BigDecimal net, LocalDate paidOn, String method,
                String ref, Long by, Instant at, String releasedTo, String orNo, LocalDate orDate, Long liftedBy, Instant liftedAt, String liftedReason) {
        }
        var heads = new ArrayList<Head>();
        if (!"UNPAID".equals(s)) {
            heads.addAll(jdbc.sql("""
                    SELECT d.id, d.public_id, d.dv_no, d.dv_date, d.fund_code, d.payee_name, d.net_amount, p.paid_on, p.method, p.payment_ref, p.tagged_by,
                           p.tagged_at, c.released_to, rd.payee_or_no, rd.payee_or_date, p.lifted_by, p.lifted_at, p.lifted_reason
                    FROM chk.paid_tag p JOIN ap.disbursement_voucher d ON d.id = p.dv_id
                    LEFT JOIN chk.[check] c ON c.id = p.check_id LEFT JOIN chk.check_release_detail rd ON rd.check_id = c.id
                    WHERE p.paid_on BETWEEN :f AND :t AND (:fd IS NULL OR d.fund_code = :fd) AND\s""" + inScope.sql() + " ORDER BY p.paid_on, d.dv_no")
                    .params(inScope.params()).param("f", f).param("t", t).param("fd", fd)
                    .query((rs, n) -> new Head(rs.getLong(1), UUID.fromString(rs.getString(2)), rs.getString(3), rs.getObject(4, LocalDate.class), rs.getString(5),
                            rs.getString(6), rs.getBigDecimal(7), rs.getObject(8, LocalDate.class), rs.getString(9), rs.getString(10), rs.getObject(11, Long.class),
                            instant(rs.getObject(12, LocalDateTime.class)), rs.getString(13), rs.getString(14), rs.getObject(15, LocalDate.class),
                            rs.getObject(16, Long.class), instant(rs.getObject(17, LocalDateTime.class)), rs.getString(18))).list());
        }
        if (!"PAID".equals(s)) {
            heads.addAll(jdbc.sql("""
                    SELECT d.id, d.public_id, d.dv_no, d.dv_date, d.fund_code, d.payee_name, d.net_amount
                    FROM ap.disbursement_voucher d WHERE d.status = 'APPROVED' AND (:fd IS NULL OR d.fund_code = :fd) AND\s""" + inScope.sql()
                    + " ORDER BY d.dv_date, d.dv_no").params(inScope.params()).param("fd", fd).query((rs, n) -> new Head(rs.getLong(1), UUID.fromString(rs.getString(2)), rs.getString(3), rs.getObject(4, LocalDate.class),
                            rs.getString(5), rs.getString(6), rs.getBigDecimal(7), null, null, null, null, null, null, null, null, null, null, null)).list());
        }
        for (var h : heads) {
            var billings = jdbc.sql("SELECT invoice_no, invoice_date, amount, description FROM ap.dv_billing WHERE dv_id = :d ORDER BY id").param("d", h.id())
                    .query((rs, n) -> new Billing(rs.getString(1), rs.getObject(2, LocalDate.class), rs.getBigDecimal(3), rs.getString(4))).list();
            // increment 110: a lifted tag (its released check voided) stays as the voucher's payment history
            var lifted = h.liftedAt() == null ? null : "Paid tag lifted on " + h.liftedAt().atZone(BusinessClock.BUSINESS_ZONE).toLocalDate()
                    + (h.liftedBy() == null ? "" : " by " + name(h.liftedBy())) + (h.liftedReason() == null ? "" : ": " + h.liftedReason());
            out.add(new PaidRow(h.publicId(), h.dvNo(), h.dvDate(), h.fund(), h.payee(), h.net(), h.paidOn() != null, h.paidOn(),
                    methodLabel(h.method()), h.ref(), h.by() == null ? null : name(h.by()), h.at(), h.releasedTo(), h.orNo(), h.orDate(), billings, lifted));
        }
        var paid = out.stream().filter(r -> r.paid() && r.lifted() == null).toList();
        var unpaid = out.stream().filter(r -> !r.paid()).toList();
        return new PaidRegister(f, t, out, paid.size(), paid.stream().map(PaidRow::netAmount).reduce(BigDecimal.ZERO, BigDecimal::add), unpaid.size(),
                unpaid.stream().map(PaidRow::netAmount).reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    /** How a voucher was paid, in words. */
    static String methodLabel(String method) {
        return method == null ? null : switch (method) {
            case "CASH" -> "Cash";
            case "CHECK" -> "Check";
            case "ADA" -> "ADA (advice to debit account)";
            case "AUTO_DEBIT" -> "Auto-debit";
            case "BANK_DEBIT" -> "Bank-initiated debit";
            default -> method;
        };
    }

    // --- exports ------------------------------------------------------------------------------------------------------

    String monitorCsv(Monitor m) {
        var sb = new StringBuilder("as_of,bank_account,check_no,check_date,voucher,payee,amount,stage,since,days_in_stage,days_since_prepared,on_hand,"
                + "reported_as_disbursed,stale_due,over_target\n");
        for (var r : m.checks()) {
            sb.append(m.asOf()).append(',').append(csv(r.bankAccountCode())).append(',').append(csv(r.checkNo())).append(',').append(r.checkDate()).append(',')
                    .append(csv(r.dvNo())).append(',').append(csv(r.payee())).append(',').append(r.amount().setScale(2, RoundingMode.HALF_UP).toPlainString())
                    .append(',').append(csv(r.stage())).append(',').append(r.since()).append(',').append(r.daysInStage()).append(',')
                    .append(r.daysSincePrepared()).append(',').append(yes(r.onHand())).append(',').append(yes(r.reported())).append(',')
                    .append(yes(r.staleDue())).append(',').append(yes(r.overTarget())).append('\n');
        }
        return sb.toString();
    }

    String staleCsv(StaleList l) {
        var sb = new StringBuilder("as_of,bank_account,check_no,check_date,released_on,voucher,payee,amount,stale_since,days_outstanding,tagging,tagged_on,journal\n");
        for (var r : l.checks()) {
            sb.append(l.asOf()).append(',').append(csv(r.bankAccountCode())).append(',').append(csv(r.checkNo())).append(',').append(r.checkDate()).append(',')
                    .append(r.releasedOn()).append(',').append(csv(r.dvNo())).append(',').append(csv(r.payee())).append(',')
                    .append(r.amount().setScale(2, RoundingMode.HALF_UP).toPlainString()).append(',').append(r.staleSince() == null ? "" : r.staleSince())
                    .append(',').append(r.daysOutstanding()).append(',').append(csv(r.tagging())).append(',').append(r.taggedOn() == null ? "" : r.taggedOn())
                    .append(',').append(csv(r.journalNo())).append('\n');
        }
        return sb.toString();
    }

    String paidCsv(PaidRegister p) {
        var sb = new StringBuilder("voucher,voucher_date,fund,payee,net_amount,paid,paid_on,method,reference,tagged_by,released_to,payee_or,payee_or_date,"
                + "invoice_no,invoice_date,billing_amount,paid_tag_lifted\n");
        for (var r : p.vouchers()) {
            var bills = r.billings().isEmpty() ? List.of(new Billing("", null, null, null)) : r.billings();
            for (var b : bills) {
                sb.append(csv(r.dvNo())).append(',').append(r.dvDate()).append(',').append(csv(r.fundCode())).append(',').append(csv(r.payee())).append(',')
                        .append(r.netAmount().setScale(2, RoundingMode.HALF_UP).toPlainString()).append(',').append(yes(r.paid())).append(',')
                        .append(r.paidOn() == null ? "" : r.paidOn()).append(',').append(csv(r.method())).append(',').append(csv(r.reference())).append(',')
                        .append(csv(r.taggedBy())).append(',').append(csv(r.releasedTo())).append(',').append(csv(r.payeeOrNo())).append(',')
                        .append(r.payeeOrDate() == null ? "" : r.payeeOrDate()).append(',').append(csv(b.invoiceNo())).append(',')
                        .append(b.invoiceDate() == null ? "" : b.invoiceDate()).append(',')
                        .append(b.amount() == null ? "" : b.amount().setScale(2, RoundingMode.HALF_UP).toPlainString()).append(',')
                        .append(csv(r.lifted())).append('\n');
            }
        }
        return sb.toString();
    }

    private static String yes(boolean b) {
        return b ? "yes" : "no";
    }

    static String csv(String s) {
        if (s == null) {
            return "";
        }
        var t = s.startsWith("=") || s.startsWith("+") || s.startsWith("-") || s.startsWith("@") ? "'" + s : s;
        return t.contains(",") || t.contains("\"") || t.contains("\n") ? "\"" + t.replace("\"", "\"\"") + "\"" : t;
    }

    // --- helpers ---

    private final Map<Long, BankAccountDirectory.BankAccountRef> bankCache = new java.util.concurrent.ConcurrentHashMap<>();

    private String bankCode(long id) {
        return bankCache.computeIfAbsent(id, k -> banks.findById(k).orElseThrow()).code();
    }

    private String bankFund(long id) {
        return bankCache.computeIfAbsent(id, k -> banks.findById(k).orElseThrow()).fundCode();
    }

    private String name(Long userId) {
        return userId == null ? null : users.find(userId).map(UserDirectory.UserRef::displayName).orElse("User " + userId);
    }
}
