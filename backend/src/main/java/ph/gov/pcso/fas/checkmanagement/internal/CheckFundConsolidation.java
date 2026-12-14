package ph.gov.pcso.fas.checkmanagement.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accountspayable.DisbursementApi;
import ph.gov.pcso.fas.cashmanagement.BankAccountDirectory;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.organization.ReportingDimensions;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Consolidation of issued and released checks charged to the same fund (TOR 15.4): for a period, per fund (operating,
 * charity, prize) and, within it, per bank account, the checks issued (dated in the period) and the checks released
 * (handed to the payee in the period), with the issued checks taken back (cancelled, spoiled, returned) shown apart and
 * the released checks still outstanding at the period's end; every check listed under its fund and bank account, so each
 * total can be traced to its checks. Report by keeps the checks of vouchers of the offices under a unit (TOR 1.2).
 */
@Service
class CheckFundConsolidation {

    private final JdbcClient jdbc;
    private final BankAccountDirectory banks;
    private final DisbursementApi vouchers;
    private final OrgDirectory org;
    private final ReportingDimensions dimensions;
    private final AccessGuard access;

    CheckFundConsolidation(JdbcClient jdbc, BankAccountDirectory banks, DisbursementApi vouchers, OrgDirectory org, ReportingDimensions dimensions,
            AccessGuard access) {
        this.jdbc = jdbc;
        this.banks = banks;
        this.vouchers = vouchers;
        this.org = org;
        this.dimensions = dimensions;
        this.access = access;
    }

    /** {@code issued}: dated in the period; {@code released}: released in the period; a check can be both. */
    record CheckLine(UUID checkId, String fundCode, String bankAccountCode, String checkNo, LocalDate checkDate, LocalDate releasedOn, String dvNo,
            String payee, String office, BigDecimal amount, boolean issued, boolean released, boolean takenBack, String status) {
    }

    /** Counts and amounts of one bank account or one fund. {@code issuedNet}: issued less taken back. */
    record Sums(long issued, BigDecimal issuedAmount, long takenBack, BigDecimal takenBackAmount, BigDecimal issuedNet, long released,
            BigDecimal releasedAmount, long outstanding, BigDecimal outstandingAmount) {
    }

    record BankGroup(String bankAccountCode, String bankName, Sums sums, List<CheckLine> checks) {
    }

    record FundGroup(String fundCode, String fundName, Sums sums, List<BankGroup> bankAccounts) {
    }

    record Consolidation(LocalDate from, LocalDate to, String fundCode, String coverage, List<FundGroup> funds, Sums total) {
    }

    @Transactional(readOnly = true)
    public Consolidation consolidate(LocalDate from, LocalDate to, String fundCode, ReportingDimensions.By dimension) {
        var inScope = BankAccountDirectory.inScope(access.requireAny(CheckService.READ), "c.bank_account_id", "fc"); // Inc 164
        if (from == null || to == null || to.isBefore(from)) {
            throw new Errors.RuleViolation("INVALID_RANGE", "Give a from and to date, from not after to");
        }
        var fund = fundCode == null || fundCode.isBlank() ? null : fundCode.trim().toUpperCase(Locale.ROOT);
        var by = dimensions.filter(dimension == null ? ReportingDimensions.By.ALL : dimension, to);
        var start = utc(from);
        var end = utc(to.plusDays(1));
        var bankRefs = new HashMap<Long, BankAccountDirectory.BankAccountRef>();
        var dvs = new HashMap<Long, DisbursementApi.Payable>();
        var offices = new HashMap<Long, String>();
        var lines = new ArrayList<CheckLine>();
        jdbc.sql("""
                SELECT c.public_id, c.bank_account_id, c.dv_id, c.check_no, c.check_date, c.released_at, c.payee_name, c.amount, c.status, c.cleared_on
                FROM chk.[check] c
                WHERE (c.check_date BETWEEN :from AND :to OR (c.released_at >= :start AND c.released_at < :end)) AND\s""" + inScope.sql()
                + " ORDER BY c.check_date, c.check_no").params(inScope.params()).param("from", from).param("to", to).param("start", start).param("end", end)
                .query((rs, n) -> new Object[] {UUID.fromString(rs.getString(1)), rs.getLong(2), rs.getLong(3), rs.getString(4),
                        rs.getObject(5, LocalDate.class), rs.getObject(6, LocalDateTime.class), rs.getString(7), rs.getBigDecimal(8), rs.getString(9),
                        rs.getObject(10, LocalDate.class)})
                .list().forEach(r -> {
                    var bank = bankRefs.computeIfAbsent((Long) r[1], k -> banks.findById(k).orElseThrow());
                    if (fund != null && !fund.equals(bank.fundCode())) {
                        return;
                    }
                    var dv = dvs.computeIfAbsent((Long) r[2], k -> vouchers.findById(k).orElseThrow());
                    if (!by.includes(dv.orgUnitId())) {
                        return;
                    }
                    var checkDate = (LocalDate) r[4];
                    var releasedUtc = (LocalDateTime) r[5];
                    var releasedOn = releasedUtc == null ? null : releasedUtc.toInstant(ZoneOffset.UTC).atZone(BusinessClock.BUSINESS_ZONE).toLocalDate();
                    var status = (String) r[8];
                    var issued = !checkDate.isBefore(from) && !checkDate.isAfter(to);
                    var released = releasedOn != null && !releasedOn.isBefore(from) && !releasedOn.isAfter(to);
                    var takenBack = issued && ("CANCELLED".equals(status) || "VOID".equals(status) || "VOIDED".equals(status));
                    lines.add(new CheckLine((UUID) r[0], bank.fundCode(), bank.code(), (String) r[3], checkDate, releasedOn, dv.dvNo(), (String) r[6],
                            offices.computeIfAbsent(dv.orgUnitId(), k -> org.unit(k).map(OrgDirectory.UnitRef::name).orElse("")), (BigDecimal) r[7],
                            issued, released, takenBack, readable(status, (LocalDate) r[9], to)));
                });
        var funds = new ArrayList<FundGroup>();
        var byFund = new TreeMap<String, List<CheckLine>>(CashBalanceReport::fundOrder);
        lines.forEach(l -> byFund.computeIfAbsent(l.fundCode(), k -> new ArrayList<>()).add(l));
        byFund.forEach((f, list) -> {
            var byBank = new TreeMap<String, List<CheckLine>>();
            list.forEach(l -> byBank.computeIfAbsent(l.bankAccountCode(), k -> new ArrayList<>()).add(l));
            var groups = new ArrayList<BankGroup>();
            byBank.forEach((code, checks) -> {
                checks.sort(Comparator.comparing(CheckLine::checkDate).thenComparing(CheckLine::checkNo));
                groups.add(new BankGroup(code, banks.findByCode(code).map(BankAccountDirectory.BankAccountRef::bankName).orElse(""), sums(checks, to), checks));
            });
            funds.add(new FundGroup(f, fundName(f), sums(list, to), groups));
        });
        return new Consolidation(from, to, fund, by.label(), funds, sums(lines, to));
    }

    /** The sums of a list of check lines (pure). Outstanding: released by the period's end and not paid by the bank, cancelled or stale. */
    static Sums sums(List<CheckLine> lines, LocalDate to) {
        long issued = 0;
        long back = 0;
        long released = 0;
        long outstanding = 0;
        var issuedAmount = BigDecimal.ZERO;
        var backAmount = BigDecimal.ZERO;
        var releasedAmount = BigDecimal.ZERO;
        var outstandingAmount = BigDecimal.ZERO;
        for (var l : lines) {
            if (l.issued()) {
                issued++;
                issuedAmount = issuedAmount.add(l.amount());
            }
            if (l.takenBack()) {
                back++;
                backAmount = backAmount.add(l.amount());
            }
            if (l.released()) {
                released++;
                releasedAmount = releasedAmount.add(l.amount());
            }
            if (l.releasedOn() != null && !l.releasedOn().isAfter(to) && "Released, outstanding".equals(l.status())) {
                outstanding++;
                outstandingAmount = outstandingAmount.add(l.amount());
            }
        }
        return new Sums(issued, issuedAmount, back, backAmount, issuedAmount.subtract(backAmount), released, releasedAmount, outstanding, outstandingAmount);
    }

    private static String readable(String status, LocalDate clearedOn, LocalDate to) {
        return switch (status) {
            case "PREPARED", "PARTLY_SIGNED" -> "Prepared, awaiting signatures";
            case "AVAILABLE" -> "Signed, on hand";
            case "RELEASED" -> clearedOn != null && !clearedOn.isAfter(to) ? "Paid by the bank" : "Released, outstanding";
            case "CANCEL_PENDING" -> "Cancellation awaiting approval";
            case "STALE_PENDING" -> "Stale, awaiting approval";
            case "STALE" -> "Stale or lost";
            case "CANCELLED", "VOID", "VOIDED" -> "Cancelled";
            default -> status.charAt(0) + status.substring(1).toLowerCase(Locale.ROOT).replace('_', ' ');
        };
    }

    private static String fundName(String fund) {
        return switch (fund) {
            case "OPERATING" -> "Operating Fund";
            case "CHARITY" -> "Charity Fund";
            case "PRIZE" -> "Prize Fund";
            default -> fund;
        };
    }

    private static LocalDateTime utc(LocalDate d) {
        return d.atStartOfDay(BusinessClock.BUSINESS_ZONE).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
    }
}
