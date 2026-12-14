package ph.gov.pcso.fas.checkmanagement.internal;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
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
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The cash balance report (TOR 15.3, 15.6): the cash position as of any date, for each bank account and each fund
 * (operating, charity, prize), rolled forward from the beginning balance of the period:
 *
 * <pre>
 *   beginning balance per books (the day before the period)
 * + collections deposited and transfers in
 * - checks issued / prepared (dated in the period; every check recorded, including those later taken back)
 * + checks cancelled (spoiled, returned or cancelled in the period, issued in the period and never released)
 * + checks voided after being recorded as issued (issued before the period, or already released, then cancelled in it)
 * + checks taken back as stale or lost (approved in the period)
 * - transfers out
 * ± other entries per books (bank charges, interest, adjustments …)
 * = ending balance per books as of the date
 * </pre>
 *
 * Beside it: the checks still unreleased (on hand) and released but not yet paid by the bank on the date. Each figure has
 * its checks behind it ({@link #checks}). Bank accounts are taken under the office that holds them: the report can be
 * run for the offices under a sector, department, branch … (Report by, TOR 1.2) and grouped by any of those dimensions
 * (TOR 15.6, "per department, branch or sector"). The balances are the book balances of the bank accounts' cash accounts
 * for their fund; when two bank accounts share one cash account, the shared balance is shown on each and counted once in
 * the fund's totals.
 */
@Service
class CashBalanceReport {

    /** The check categories of the report, in report order, with their headings. */
    static final Map<String, String> CATEGORIES = categories();

    private static Map<String, String> categories() {
        var m = new LinkedHashMap<String, String>();
        m.put("ISSUED", "Checks issued / prepared");
        m.put("CANCELLED", "Cancelled checks");
        m.put("VOID", "Checks voided after being recorded as issued");
        m.put("STALE", "Stale (or lost) checks taken back");
        m.put("UNRELEASED", "Checks unreleased (on hand) at the date");
        m.put("OUTSTANDING", "Checks released, not yet paid by the bank, at the date");
        return m;
    }

    private static final Set<String> CANCELLED_STATUSES = Set.of("CANCELLED", "VOID", "VOIDED");

    private final JdbcClient jdbc;
    private final BankAccountDirectory banks;
    private final BankMovements movements;
    private final LedgerApi ledger;
    private final DisbursementApi vouchers;
    private final OrgDirectory org;
    private final ReportingDimensions dimensions;
    private final AccessGuard access;
    private final BusinessClock clock;

    CashBalanceReport(JdbcClient jdbc, BankAccountDirectory banks, BankMovements movements, LedgerApi ledger, DisbursementApi vouchers, OrgDirectory org,
            ReportingDimensions dimensions, AccessGuard access, BusinessClock clock) {
        this.jdbc = jdbc;
        this.banks = banks;
        this.movements = movements;
        this.ledger = ledger;
        this.vouchers = vouchers;
        this.org = org;
        this.dimensions = dimensions;
        this.access = access;
        this.clock = clock;
    }

    /** A count of checks and their amount. */
    record Count(long checks, BigDecimal amount) {
        static final Count ZERO = new Count(0, BigDecimal.ZERO);

        Count plus(Count o) {
            return new Count(checks + o.checks, amount.add(o.amount));
        }

        Count plus(BigDecimal a) {
            return new Count(checks + 1, amount.add(a));
        }
    }

    /**
     * One bank account's roll-forward. {@code office}: the office holding the account; {@code group}: the unit of the
     * chosen dimension it falls under; {@code sharedWith}: other bank accounts on the same cash account and fund, whose
     * balance is the same shared figure.
     */
    record AccountRow(UUID bankAccountId, String bankAccountCode, String bankName, String accountName, String fundCode, String office, String group,
            String glAccountCode, BigDecimal beginning, BigDecimal deposits, BigDecimal transfersIn, Count issued, Count cancelled, Count voided,
            Count stale, BigDecimal transfersOut, BigDecimal otherEntries, BigDecimal ending, Count unreleased, Count outstanding,
            List<String> sharedWith) {
    }

    /** Totals of a fund, of a group (unit of a dimension) or of the whole report. */
    record Totals(String key, String label, int accounts, BigDecimal beginning, BigDecimal deposits, BigDecimal transfersIn, Count issued,
            Count cancelled, Count voided, Count stale, BigDecimal transfersOut, BigDecimal otherEntries, BigDecimal ending, Count unreleased,
            Count outstanding) {
    }

    /**
     * {@code coverage}: the offices covered (empty for all); {@code groupBy}: the dimension the accounts are grouped by
     * (empty: by fund only).
     */
    record CashBalance(LocalDate from, LocalDate asOf, String fundCode, String groupBy, String coverage, List<AccountRow> accounts, List<Totals> funds,
            List<Totals> groups, Totals total, List<String> notes) {
    }

    /** One check behind a figure. {@code movedOn}: the date it was issued, cancelled, voided, taken back or released. */
    record CheckLine(UUID checkId, String category, String bankAccountCode, String fundCode, String checkNo, LocalDate checkDate, LocalDate movedOn,
            String dvNo, String payee, String voucherOffice, BigDecimal amount, String statusAsOf, String note) {
    }

    record CheckList(String category, String label, LocalDate from, LocalDate asOf, String coverage, List<CheckLine> checks, Count total) {
    }

    /**
     * The cash balance report from {@code from} (default: the first day of the month of {@code asOf}) to {@code asOf}
     * (default: today), for one fund or all, one bank account or all, grouped by {@code groupBy} (a dimension such as
     * DEPARTMENT, BRANCH or SECTOR; empty for none).
     */
    @Transactional(readOnly = true)
    public CashBalance balance(LocalDate from, LocalDate asOf, String fundCode, UUID bankAccountId, String groupBy, ReportingDimensions.By dimension) {
        var visible = access.requireAny(CheckService.READ);
        var to = asOf == null ? clock.today() : asOf;
        var start = from == null ? to.withDayOfMonth(1) : from;
        if (to.isBefore(start)) {
            throw new Errors.RuleViolation("INVALID_RANGE", "The beginning date must not be after the as-of date");
        }
        var fund = upper(fundCode);
        var group = upper(groupBy);
        var run = new Run(start, to, fund, bankAccountId, dimension, visible);
        var byPair = new HashMap<String, List<BankAccountDirectory.BankAccountRef>>();
        run.accounts.forEach(b -> byPair.computeIfAbsent(b.glAccountCode() + "|" + b.fundCode(), k -> new ArrayList<>()).add(b));
        // every bank account on the same cash account and fund, in or out of the report, shares its balance
        var allPairs = new HashMap<String, List<String>>();
        banks.all().forEach(b -> allPairs.computeIfAbsent(b.glAccountCode() + "|" + b.fundCode(), k -> new ArrayList<>()).add(b.code()));
        var balances = new HashMap<String, BigDecimal[]>();
        byPair.keySet().forEach(k -> {
            var p = k.split("\\|");
            balances.put(k, new BigDecimal[] {ledger.bookBalanceAsOf(p[0], p[1], start.minusDays(1)), ledger.bookBalanceAsOf(p[0], p[1], to)});
        });
        var checks = run.classify();
        var rows = new ArrayList<AccountRow>();
        for (var b : run.accounts) {
            var pair = b.glAccountCode() + "|" + b.fundCode();
            var bal = balances.get(pair);
            BigDecimal deposits = BigDecimal.ZERO;
            BigDecimal in = BigDecimal.ZERO;
            BigDecimal out = BigDecimal.ZERO;
            for (var m : movements.movements(b.id(), start, to)) {
                switch (m.kind()) {
                    case "DEPOSIT" -> deposits = deposits.add(m.amount());
                    case "TRANSFER_IN" -> in = in.add(m.amount());
                    case "TRANSFER_OUT" -> out = out.add(m.amount());
                    default -> { }
                }
            }
            var c = checks.getOrDefault(b.id(), Map.of());
            var issued = c.getOrDefault("ISSUED", Count.ZERO);
            var cancelled = c.getOrDefault("CANCELLED", Count.ZERO);
            var voided = c.getOrDefault("VOID", Count.ZERO);
            var stale = c.getOrDefault("STALE", Count.ZERO);
            var explained = bal[0].add(deposits).add(in).subtract(issued.amount()).add(cancelled.amount()).add(voided.amount()).add(stale.amount())
                    .subtract(out);
            var shared = allPairs.getOrDefault(pair, List.of()).stream().filter(x -> !x.equals(b.code())).sorted().toList();
            rows.add(new AccountRow(b.publicId(), b.code(), b.bankName(), b.accountName(), b.fundCode(), run.officeName(b.orgUnitId()),
                    group == null ? null : run.groupOf(b.orgUnitId(), group), b.glAccountCode(), bal[0], deposits, in, issued, cancelled, voided, stale, out,
                    bal[1].subtract(explained), bal[1], c.getOrDefault("UNRELEASED", Count.ZERO), c.getOrDefault("OUTSTANDING", Count.ZERO), shared));
        }
        rows.sort(Comparator.comparing(AccountRow::fundCode).thenComparing(r -> r.group() == null ? "" : r.group()).thenComparing(AccountRow::bankAccountCode));
        var funds = new ArrayList<Totals>();
        rows.stream().map(AccountRow::fundCode).distinct().sorted(CashBalanceReport::fundOrder)
                .forEach(f -> funds.add(totals(f, fundLabel(f), rows.stream().filter(r -> r.fundCode().equals(f)).toList())));
        var groups = new ArrayList<Totals>();
        if (group != null) {
            rows.stream().map(AccountRow::group).distinct().sorted()
                    .forEach(g -> groups.add(totals(g, g, rows.stream().filter(r -> g.equals(r.group())).toList())));
        }
        var notes = new ArrayList<String>();
        rows.stream().filter(r -> !r.sharedWith().isEmpty()).forEach(r -> notes.add("Bank account " + r.bankAccountCode() + " shares its cash account "
                + r.glAccountCode() + " with " + String.join(", ", r.sharedWith()) + ": its balances are the shared cash account's, counted once in the totals."));
        return new CashBalance(start, to, fund, group == null ? "" : group, run.by.label(), rows, funds, groups, totals("ALL", "All funds", rows), notes);
    }

    /** The checks behind one figure of the report ({@code category}: ISSUED, CANCELLED, VOID, STALE, UNRELEASED or OUTSTANDING). */
    @Transactional(readOnly = true)
    public CheckList checks(String category, LocalDate from, LocalDate asOf, String fundCode, UUID bankAccountId, ReportingDimensions.By dimension) {
        var visible = access.requireAny(CheckService.READ);
        var cat = upper(category);
        if (cat == null || !CATEGORIES.containsKey(cat)) {
            throw new Errors.RuleViolation("INVALID_CATEGORY", "Choose issued, cancelled, void, stale, unreleased or outstanding checks");
        }
        var to = asOf == null ? clock.today() : asOf;
        var start = from == null ? to.withDayOfMonth(1) : from;
        if (to.isBefore(start)) {
            throw new Errors.RuleViolation("INVALID_RANGE", "The beginning date must not be after the as-of date");
        }
        var run = new Run(start, to, upper(fundCode), bankAccountId, dimension, visible);
        var lines = run.lines().stream().filter(l -> l.category().equals(cat)).toList();
        var total = lines.stream().map(CheckLine::amount).reduce(Count.ZERO, Count::plus, Count::plus);
        return new CheckList(cat, CATEGORIES.get(cat), start, to, run.by.label(), lines, total);
    }

    // --- one run ----------------------------------------------------------------------------------------------------

    private record Check(long id, UUID publicId, String checkNo, long bankId, long dvId, String payee, BigDecimal amount, LocalDate checkDate,
            String status, Instant releasedAt, LocalDate clearedOn, String cancelKind, String reason) {
    }

    private record Change(String to, Instant at) {
    }

    private final class Run {
        final LocalDate from;
        final LocalDate to;
        final ReportingDimensions.Filter by;
        final List<BankAccountDirectory.BankAccountRef> accounts;
        final Map<Long, BankAccountDirectory.BankAccountRef> byId = new HashMap<>();
        final Map<Long, String> offices = new HashMap<>();
        final Map<Long, Map<String, ReportingDimensions.Value>> dims = new HashMap<>();
        final Map<Long, DisbursementApi.Payable> dvs = new HashMap<>();

        /** {@code visible}: only the bank accounts of the user's offices and funds (Inc 164). */
        Run(LocalDate from, LocalDate to, String fund, UUID bankAccountId, ReportingDimensions.By dimension,
                ph.gov.pcso.fas.shared.security.DataScope visible) {
            this.from = from;
            this.to = to;
            this.by = dimensions.filter(dimension == null ? ReportingDimensions.By.ALL : dimension, to);
            Long only = bankAccountId == null ? null : banks.find(bankAccountId).filter(b -> visible.allows(b.orgUnitId(), b.fundCode()))
                    .map(BankAccountDirectory.BankAccountRef::id).orElseThrow(() -> new Errors.NotFound("Bank account"));
            this.accounts = banks.all().stream()
                    .filter(b -> visible.allows(b.orgUnitId(), b.fundCode()))
                    .filter(b -> only == null || b.id() == only)
                    .filter(b -> fund == null || fund.equals(b.fundCode()))
                    .filter(b -> by.includes(b.orgUnitId()))
                    .toList(); // closed accounts too: their balance and checks up to the date still count
            accounts.forEach(b -> byId.put(b.id(), b));
        }

        String officeName(long unitId) {
            return offices.computeIfAbsent(unitId, k -> org.unit(k).map(OrgDirectory.UnitRef::name).orElse(""));
        }

        String groupOf(long unitId, String dimension) {
            var v = dims.computeIfAbsent(unitId, k -> dimensions.dimensionsOf(k, to)).get(dimension);
            return v == null ? "Not under any " + dimension.toLowerCase(Locale.ROOT) : v.name();
        }

        DisbursementApi.Payable dv(long id) {
            return dvs.computeIfAbsent(id, k -> vouchers.findById(k).orElseThrow());
        }

        /** The checks of the report's bank accounts that move or stand in it. */
        List<Check> checks() {
            if (accounts.isEmpty()) {
                return List.of();
            }
            var ids = accounts.stream().map(BankAccountDirectory.BankAccountRef::id).toList();
            return jdbc.sql("""
                    SELECT c.id, c.public_id, c.check_no, c.bank_account_id, c.dv_id, c.payee_name, c.amount, c.check_date, c.status, c.released_at,
                           c.cleared_on, c.cancel_kind, c.status_reason
                    FROM chk.[check] c
                    WHERE c.bank_account_id IN (:banks) AND c.check_date <= :to
                      AND (c.check_date >= :from OR c.cleared_on IS NULL OR c.cleared_on > :to
                           OR EXISTS (SELECT 1 FROM chk.check_status_history h WHERE h.check_id = c.id AND h.changed_at >= :start AND h.changed_at < :end
                                      AND h.to_status IN ('CANCELLED', 'VOID', 'VOIDED', 'STALE')))
                    ORDER BY c.check_date, c.bank_account_id, c.check_no""")
                    .param("banks", ids).param("from", from).param("to", to).param("start", utcStart(from)).param("end", utcStart(to.plusDays(1)))
                    .query((rs, n) -> new Check(rs.getLong(1), UUID.fromString(rs.getString(2)), rs.getString(3), rs.getLong(4), rs.getLong(5),
                            rs.getString(6), rs.getBigDecimal(7), rs.getObject(8, LocalDate.class), rs.getString(9),
                            instant(rs.getObject(10, LocalDateTime.class)), rs.getObject(11, LocalDate.class), rs.getString(12), rs.getString(13)))
                    .list();
        }

        Map<Long, List<Change>> history(List<Check> list) {
            var out = new HashMap<Long, List<Change>>();
            var ids = list.stream().map(Check::id).toList();
            for (int i = 0; i < ids.size(); i += 1000) {
                jdbc.sql("SELECT check_id, to_status, changed_at FROM chk.check_status_history WHERE check_id IN (:ids) ORDER BY check_id, changed_at, id")
                        .param("ids", ids.subList(i, Math.min(ids.size(), i + 1000)))
                        .query((rs, n) -> new Object[] {rs.getLong(1), new Change(rs.getString(2), instant(rs.getObject(3, LocalDateTime.class)))})
                        .list().forEach(r -> out.computeIfAbsent((Long) r[0], k -> new ArrayList<>()).add((Change) r[1]));
            }
            return out;
        }

        /** Every check line of the report, each in the categories it falls in. */
        List<CheckLine> lines() {
            var list = checks();
            var history = history(list);
            var end = utcStart(to.plusDays(1)).toInstant(ZoneOffset.UTC);
            var out = new ArrayList<CheckLine>();
            for (var c : list) {
                var changes = history.getOrDefault(c.id(), List.of());
                var statusAsOf = changes.isEmpty() ? c.status() : "PREPARED";
                Instant released = null;
                LocalDate cancelledOn = null;
                LocalDate staleOn = null;
                for (var h : changes) {
                    if (!h.at().isBefore(end)) {
                        break;
                    }
                    statusAsOf = h.to();
                    if ("RELEASED".equals(h.to()) && released == null) {
                        released = h.at();
                    }
                    if (CANCELLED_STATUSES.contains(h.to())) {
                        cancelledOn = manila(h.at());
                    }
                    if ("STALE".equals(h.to())) {
                        staleOn = manila(h.at());
                    }
                }
                if (released == null && c.releasedAt() != null && c.releasedAt().isBefore(end)) {
                    released = c.releasedAt();
                }
                var bank = byId.get(c.bankId());
                var dv = dv(c.dvId());
                var office = officeName(dv.orgUnitId());
                var label = statusLabel(statusAsOf, c, to);
                java.util.function.BiConsumer<String, LocalDate> add = (cat, on) -> out.add(new CheckLine(c.publicId(), cat, bank.code(), bank.fundCode(),
                        c.checkNo(), c.checkDate(), on, dv.dvNo(), c.payee(), office, c.amount(), label, note(cat, c)));
                if (!c.checkDate().isBefore(from)) {
                    add.accept("ISSUED", c.checkDate());
                }
                if (cancelledOn != null && !cancelledOn.isBefore(from)) {
                    var wasIssuedBefore = c.checkDate().isBefore(from);
                    add.accept(wasIssuedBefore || released != null ? "VOID" : "CANCELLED", cancelledOn);
                }
                if (staleOn != null && !staleOn.isBefore(from)) {
                    add.accept("STALE", staleOn);
                }
                var cleared = c.clearedOn() != null && !c.clearedOn().isAfter(to);
                switch (statusAsOf) {
                    case "PREPARED", "PARTLY_SIGNED", "AVAILABLE", "CANCEL_PENDING" -> add.accept("UNRELEASED", c.checkDate());
                    case "RELEASED", "STALE_PENDING" -> {
                        if (!cleared) {
                            add.accept("OUTSTANDING", released == null ? null : manila(released));
                        }
                    }
                    default -> { }
                }
            }
            out.sort(Comparator.comparing((CheckLine l) -> new ArrayList<>(CATEGORIES.keySet()).indexOf(l.category()))
                    .thenComparing(l -> l.movedOn() == null ? l.checkDate() : l.movedOn()).thenComparing(CheckLine::bankAccountCode)
                    .thenComparing(CheckLine::checkNo));
            return out;
        }

        /** Per bank account, the count and amount of checks in each category. */
        Map<Long, Map<String, Count>> classify() {
            var codes = new HashMap<String, Long>();
            accounts.forEach(b -> codes.put(b.code(), b.id()));
            var out = new HashMap<Long, Map<String, Count>>();
            for (var l : lines()) {
                out.computeIfAbsent(codes.get(l.bankAccountCode()), k -> new HashMap<>()).merge(l.category(), new Count(1, l.amount()), Count::plus);
            }
            return out;
        }
    }

    private static String statusLabel(String status, Check c, LocalDate asOf) {
        return switch (status) {
            case "PREPARED", "PARTLY_SIGNED" -> "Prepared, awaiting signatures";
            case "AVAILABLE" -> "Signed, on hand";
            case "RELEASED" -> c.clearedOn() != null && !c.clearedOn().isAfter(asOf) ? "Paid by the bank on " + c.clearedOn() : "Released, outstanding";
            case "CANCEL_PENDING" -> "Cancellation awaiting approval";
            case "STALE_PENDING" -> "Stale, awaiting approval";
            case "STALE" -> "Stale or lost";
            case "CANCELLED", "VOID", "VOIDED" -> c.cancelKind() == null ? "Cancelled" : c.cancelKind().charAt(0) + c.cancelKind().substring(1)
                    .toLowerCase(Locale.ROOT);
            default -> status.charAt(0) + status.substring(1).toLowerCase(Locale.ROOT).replace('_', ' ');
        };
    }

    private static String note(String category, Check c) {
        return switch (category) {
            case "CANCELLED", "VOID", "STALE" -> c.reason();
            default -> null;
        };
    }

    private static Totals totals(String key, String label, List<AccountRow> rows) {
        // a cash account shared by several bank accounts counts once
        var seen = new java.util.HashSet<String>();
        var beginning = BigDecimal.ZERO;
        var ending = BigDecimal.ZERO;
        var deposits = BigDecimal.ZERO;
        var in = BigDecimal.ZERO;
        var out = BigDecimal.ZERO;
        var issued = Count.ZERO;
        var cancelled = Count.ZERO;
        var voided = Count.ZERO;
        var stale = Count.ZERO;
        var unreleased = Count.ZERO;
        var outstanding = Count.ZERO;
        for (var r : rows) {
            if (seen.add(r.glAccountCode() + "|" + r.fundCode())) {
                beginning = beginning.add(r.beginning());
                ending = ending.add(r.ending());
            }
            deposits = deposits.add(r.deposits());
            in = in.add(r.transfersIn());
            out = out.add(r.transfersOut());
            issued = issued.plus(r.issued());
            cancelled = cancelled.plus(r.cancelled());
            voided = voided.plus(r.voided());
            stale = stale.plus(r.stale());
            unreleased = unreleased.plus(r.unreleased());
            outstanding = outstanding.plus(r.outstanding());
        }
        var explained = beginning.add(deposits).add(in).subtract(issued.amount()).add(cancelled.amount()).add(voided.amount()).add(stale.amount())
                .subtract(out);
        return new Totals(key, label, rows.size(), beginning, deposits, in, issued, cancelled, voided, stale, out, ending.subtract(explained), ending,
                unreleased, outstanding);
    }

    /** Operating, charity, prize, then any other fund by code. */
    static int fundOrder(String a, String b) {
        var order = List.of("OPERATING", "CHARITY", "PRIZE");
        int ia = order.indexOf(a);
        int ib = order.indexOf(b);
        return ia >= 0 && ib >= 0 ? Integer.compare(ia, ib) : ia >= 0 ? -1 : ib >= 0 ? 1 : a.compareTo(b);
    }

    private static String fundLabel(String fund) {
        return switch (fund) {
            case "OPERATING" -> "Operating Fund";
            case "CHARITY" -> "Charity Fund";
            case "PRIZE" -> "Prize Fund";
            default -> fund;
        };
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

    private static String upper(String s) {
        return s == null || s.isBlank() ? null : s.trim().toUpperCase(Locale.ROOT);
    }
}
