package ph.gov.pcso.fas.checkmanagement.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.LedgerApi;
import ph.gov.pcso.fas.cashmanagement.BankAccountDirectory;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.organization.ReportingDimensions;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The cash requirement of transactions due for payment (TOR 15.1), per fund (operating, charity, prize; TOR 15.2):
 * every approved voucher not yet paid, with the date it falls due, aged in due buckets, against the cash available in the
 * fund's open bank accounts (book balance). The due-date rule, the buckets and whether approved purchase orders not yet
 * vouchered count are approved, effective-dated settings ({@link CashRequirementSettings}); the report names the ones in
 * force on its heading, and says when a placeholder is used. The cumulative requirement is set against the cash bucket by bucket, so the treasurer sees
 * from which bucket the fund runs short. Vouchers whose payment is under way (a check prepared and not yet released, or
 * cash being paid) are listed apart: a prepared check has already reduced the book balance. Each voucher shows its source
 * of funds (its fund and the funding source recorded on it, TOR 13.6). Report by filters the vouchers by their office.
 */
@Service
class CashRequirementReport {

    private final JdbcClient jdbc;
    private final BankAccountDirectory banks;
    private final LedgerApi ledger;
    private final OrgDirectory org;
    private final ReportingDimensions dimensions;
    private final AccessGuard access;
    private final BusinessClock clock;
    private final CashRequirementSettings settings;

    CashRequirementReport(JdbcClient jdbc, BankAccountDirectory banks, LedgerApi ledger, OrgDirectory org, ReportingDimensions dimensions,
            AccessGuard access, BusinessClock clock, CashRequirementSettings settings) {
        this.settings = settings;
        this.jdbc = jdbc;
        this.banks = banks;
        this.ledger = ledger;
        this.org = org;
        this.dimensions = dimensions;
        this.access = access;
        this.clock = clock;
    }

    /** {@code daysToDue}: negative when overdue. {@code inProcess}: its payment is under way and it is not counted. */
    record Item(UUID dvId, String dvNo, LocalDate dvDate, String payee, String particulars, String office, String fundingSource, LocalDate dueDate,
            long daysToDue, String bucket, BigDecimal amount, boolean inProcess, String paymentRef) {
    }

    /**
     * An approved purchase order not yet (fully) vouchered, counted when {@value CashRequirementSettings#OBLIGATIONS_KEY}
     * is on: {@code amount} is the order less what has been vouchered on it; due its expected delivery plus the terms.
     */
    record Obligation(UUID poId, String poNo, LocalDate poDate, String supplier, String office, LocalDate expectedDelivery, LocalDate dueDate,
            long daysToDue, String bucket, BigDecimal ordered, BigDecimal vouchered, BigDecimal amount) {
    }

    /**
     * One bucket of a fund: the vouchers falling due in it and, when counted, the obligations not yet vouchered
     * ({@code amount} includes them), the cumulative requirement and the cash left after it.
     */
    record Bucket(String code, String label, long vouchers, BigDecimal amount, BigDecimal cumulative, BigDecimal cashAfter, long obligations,
            BigDecimal obligationAmount) {
    }

    /**
     * {@code requiredThrough}: what is overdue or falls due by {@code through}; {@code shortfallThrough}: how much of it the
     * cash does not cover; {@code firstShortBucket}: the first bucket the cash does not cover (null when it covers all).
     */
    record FundRequirement(String fundCode, BigDecimal cashAvailable, List<String> bankAccounts, List<Bucket> buckets, BigDecimal required,
            BigDecimal requiredThrough, BigDecimal shortfallThrough, String firstShortBucket, BigDecimal inProcess, List<Item> items,
            List<Obligation> obligations, BigDecimal obligationsTotal) {
    }

    /** {@code settings}: the rules in force today and whether each is a placeholder; {@code obligationsCounted}: the switch. */
    record Requirement(LocalDate asOf, LocalDate through, String fundCode, String coverage, List<FundRequirement> funds, BigDecimal required,
            BigDecimal requiredThrough, BigDecimal cashAvailable, List<CashRequirementSettings.InForce> settings, boolean obligationsCounted,
            List<CashRequirementSettings.BucketDef> buckets) {
    }

    /**
     * Approved vouchers not yet paid as of today, per fund, against the funds' cash; {@code through} (default 30 days
     * ahead) is the horizon of the "required through" total.
     */
    @Transactional(readOnly = true)
    public Requirement requirement(String fundCode, LocalDate through, ReportingDimensions.By dimension) {
        var visible = access.requireAny(CheckService.READ);
        // Inc 164: vouchers and orders of the user's offices and funds, and their bank accounts' cash
        var dvScope = ph.gov.pcso.fas.shared.security.OfficeFilter.of(visible, "dv.org_unit_id", "dv.fund_code", "crd");
        var poScope = ph.gov.pcso.fas.shared.security.OfficeFilter.of(visible, "po.org_unit_id", "po.fund_code", "crp");
        var today = clock.today();
        var horizon = through == null ? today.plusDays(30) : through;
        if (horizon.isBefore(today)) {
            throw new Errors.RuleViolation("INVALID_RANGE", "The horizon must not be before today");
        }
        var fund = fundCode == null || fundCode.isBlank() ? null : fundCode.trim().toUpperCase(Locale.ROOT);
        var by = dimensions.filter(dimension == null ? ReportingDimensions.By.ALL : dimension, today);
        var rules = settings.on(today);
        var offices = new HashMap<Long, String>();
        var items = new LinkedHashMap<String, List<Item>>();
        jdbc.sql("""
                SELECT dv.public_id, dv.dv_no, dv.dv_date, dv.payee_name, dv.particulars, dv.org_unit_id, dv.fund_code, f.funding_source,
                       (SELECT MAX(COALESCE(b.received_date, b.invoice_date)) FROM ap.dv_billing b WHERE b.dv_id = dv.id),
                       s.payment_terms_days, dv.net_amount, dv.payment_method, dv.payment_ref,
                       (SELECT MAX(b.invoice_date) FROM ap.dv_billing b WHERE b.dv_id = dv.id)
                FROM ap.disbursement_voucher dv
                JOIN sup.supplier s ON s.id = dv.supplier_id
                LEFT JOIN ap.dv_funding f ON f.dv_id = dv.id
                WHERE dv.status = 'APPROVED' AND (:fund IS NULL OR dv.fund_code = :fund) AND (:allUnits = 1 OR dv.org_unit_id IN (:units))
                  AND\s""" + dvScope.sql() + " ORDER BY dv.dv_date, dv.dv_no").params(dvScope.params())
                .param("fund", new org.springframework.jdbc.core.SqlParameterValue(java.sql.Types.NVARCHAR, fund))
                .param("allUnits", by.sqlAll()).param("units", by.sqlUnits())
                .query((rs, n) -> {
                    var dvDate = rs.getObject(3, LocalDate.class);
                    var due = rules.dueRule().due(dvDate, rs.getObject(9, LocalDate.class), rs.getObject(14, LocalDate.class), rs.getObject(10, Integer.class));
                    var days = ChronoUnit.DAYS.between(today, due);
                    var unit = rs.getLong(6);
                    var inProcess = rs.getString(12) != null;
                    var item = new Item(UUID.fromString(rs.getString(1)), rs.getString(2), dvDate, rs.getString(4),
                            rs.getString(5), offices.computeIfAbsent(unit, k -> org.unit(k).map(OrgDirectory.UnitRef::name).orElse("")), rs.getString(8),
                            due, days, CashRequirementSettings.bucket(days, rules.buckets()), rs.getBigDecimal(11), inProcess, rs.getString(13));
                    return Map.entry(rs.getString(7), item);
                }).list().forEach(e -> items.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).add(e.getValue()));
        // approved purchase orders not yet vouchered (what is ordered less what is on a voucher not rejected or cancelled)
        var obligations = new LinkedHashMap<String, List<Obligation>>();
        if (rules.includeObligations()) {
            jdbc.sql("""
                    SELECT po.public_id, po.po_no, po.po_date, s.name, po.org_unit_id, po.fund_code, po.expected_delivery, s.payment_terms_days,
                           po.total_amount,
                           COALESCE((SELECT SUM(i.total_amount) FROM ap.supplier_invoice i JOIN ap.disbursement_voucher d ON d.id = i.dv_id
                                     WHERE i.po_id = po.public_id AND d.status NOT IN ('REJECTED', 'CANCELLED')), 0)
                    FROM procurement.purchase_order po
                    JOIN sup.supplier s ON s.id = po.supplier_id
                    WHERE po.status IN ('APPROVED', 'PARTIALLY_SERVED', 'SERVED') AND (:fund IS NULL OR po.fund_code = :fund)
                      AND (:allUnits = 1 OR po.org_unit_id IN (:units)) AND\s""" + poScope.sql()
                    + " ORDER BY po.expected_delivery, po.po_no").params(poScope.params())
                    .param("fund", new org.springframework.jdbc.core.SqlParameterValue(java.sql.Types.NVARCHAR, fund))
                    .param("allUnits", by.sqlAll()).param("units", by.sqlUnits())
                    .query((rs, n) -> {
                        var ordered = rs.getBigDecimal(9);
                        var vouchered = rs.getBigDecimal(10);
                        var open = ordered.subtract(vouchered);
                        if (open.signum() <= 0) {
                            return null;
                        }
                        var delivery = rs.getObject(7, LocalDate.class);
                        var due = rules.dueRule().obligationDue(delivery, rs.getObject(8, Integer.class));
                        var days = ChronoUnit.DAYS.between(today, due);
                        var unit = rs.getLong(5);
                        return Map.entry(rs.getString(6), new Obligation(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getObject(3, LocalDate.class),
                                rs.getString(4), offices.computeIfAbsent(unit, k -> org.unit(k).map(OrgDirectory.UnitRef::name).orElse("")), delivery, due, days,
                                CashRequirementSettings.bucket(days, rules.buckets()), ordered, vouchered, open));
                    }).list().stream().filter(java.util.Objects::nonNull)
                    .forEach(e -> obligations.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).add(e.getValue()));
            obligations.keySet().forEach(k -> items.computeIfAbsent(k, x -> new ArrayList<>()));
        }
        // the cash of each fund: its open bank accounts' book balances (a cash account shared by two bank accounts counts once)
        var cash = new HashMap<String, BigDecimal>();
        var accounts = new HashMap<String, List<String>>();
        var seen = new HashSet<String>();
        for (var b : banks.all()) {
            if (!b.active() || fund != null && !fund.equals(b.fundCode()) || !visible.allows(b.orgUnitId(), b.fundCode())) {
                continue;
            }
            accounts.computeIfAbsent(b.fundCode(), k -> new ArrayList<>()).add(b.code());
            if (seen.add(b.glAccountCode() + "|" + b.fundCode())) {
                cash.merge(b.fundCode(), ledger.bookBalanceAsOf(b.glAccountCode(), b.fundCode(), today), BigDecimal::add);
            }
            items.computeIfAbsent(b.fundCode(), k -> new ArrayList<>());
        }
        var out = new ArrayList<FundRequirement>();
        items.keySet().stream().sorted(CashBalanceReport::fundOrder).forEach(f -> {
            var list = items.get(f);
            list.sort(java.util.Comparator.comparing(Item::dueDate).thenComparing(i -> i.dvNo() == null ? "" : i.dvNo()));
            out.add(fund(f, cash.getOrDefault(f, BigDecimal.ZERO), accounts.getOrDefault(f, List.of()).stream().sorted().toList(), list,
                    obligations.getOrDefault(f, List.of()), rules.buckets(), horizon));
        });
        return new Requirement(today, horizon, fund, by.label(), out, sum(out, FundRequirement::required), sum(out, FundRequirement::requiredThrough),
                sum(out, FundRequirement::cashAvailable), rules.settings(), rules.includeObligations(), rules.buckets());
    }

    /**
     * One fund's buckets against its cash (pure; tested on its own): the vouchers not under way and the obligations not
     * yet vouchered (an empty list when they are not counted) add up bucket by bucket.
     */
    static FundRequirement fund(String fundCode, BigDecimal cash, List<String> bankAccounts, List<Item> items, List<Obligation> obligations,
            List<CashRequirementSettings.BucketDef> defs, LocalDate through) {
        var buckets = new ArrayList<Bucket>();
        var cumulative = BigDecimal.ZERO;
        String firstShort = null;
        for (var b : defs) {
            var code = b.code();
            var mine = items.stream().filter(i -> !i.inProcess() && i.bucket().equals(code)).toList();
            var owed = obligations.stream().filter(o -> o.bucket().equals(code)).toList();
            var owedAmount = owed.stream().map(Obligation::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
            var amount = mine.stream().map(Item::amount).reduce(BigDecimal.ZERO, BigDecimal::add).add(owedAmount);
            cumulative = cumulative.add(amount);
            var after = cash.subtract(cumulative);
            if (firstShort == null && after.signum() < 0 && amount.signum() > 0) {
                firstShort = code;
            }
            buckets.add(new Bucket(code, b.label(), mine.size(), amount, cumulative, after, owed.size(), owedAmount));
        }
        var counted = items.stream().filter(i -> !i.inProcess()).toList();
        var obligationsTotal = obligations.stream().map(Obligation::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        var required = counted.stream().map(Item::amount).reduce(BigDecimal.ZERO, BigDecimal::add).add(obligationsTotal);
        var requiredThrough = counted.stream().filter(i -> !i.dueDate().isAfter(through)).map(Item::amount).reduce(BigDecimal.ZERO, BigDecimal::add)
                .add(obligations.stream().filter(o -> !o.dueDate().isAfter(through)).map(Obligation::amount).reduce(BigDecimal.ZERO, BigDecimal::add));
        var inProcess = items.stream().filter(Item::inProcess).map(Item::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new FundRequirement(fundCode, cash, bankAccounts, buckets, required, requiredThrough, requiredThrough.subtract(cash).max(BigDecimal.ZERO),
                firstShort, inProcess, items, obligations, obligationsTotal);
    }

    private static <T> BigDecimal sum(List<T> rows, java.util.function.Function<T, BigDecimal> f) {
        return rows.stream().map(f).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
