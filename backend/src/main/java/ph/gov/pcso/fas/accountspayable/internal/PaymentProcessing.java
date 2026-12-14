package ph.gov.pcso.fas.accountspayable.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.ChartApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.OfficeFilter;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Processing of payments, the reports and records of TOR 13 beside the voucher itself:
 * <ul>
 * <li>13.6: the source of funds of each voucher (BURS number, allotment class, funding source, and the budget line each
 * charge consumed) and the statement of sources and application of funds of the vouchers of a period;</li>
 * <li>13.12: every supplier billing not yet paid, wherever it is (request, invoice, voucher), aged from the day PCSO
 * received it, in age brackets;</li>
 * <li>13.16: the payment register of the vouchers paid in a period, by check or cash, with their billings.</li>
 * </ul>
 */
@Service
class PaymentProcessing {

    private final JdbcClient jdbc;
    private final ChartApi chart;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    PaymentProcessing(JdbcClient jdbc, ChartApi chart, AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit) {
        this.jdbc = jdbc;
        this.chart = chart;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    static final List<String> ALLOTMENT_CLASSES = List.of("PS", "MOOE", "CO", "FINEX");

    // --- 13.6: source of funds of a voucher ------------------------------------------------------------------------

    /** One charge of the voucher and the budget line (allotment) it consumed. */
    record SourceLine(int lineNo, String accountCode, String accountName, BigDecimal amount, Integer budgetYear, String budgetOfficeCode,
            String budgetOfficeName, String budgetAccountCode, boolean chargedAtReceipt) {
    }

    record Funding(UUID dvId, String dvNo, String status, String fundCode, String obligationNo, String allotmentClass, String fundingSource,
            String recordedBy, java.time.Instant recordedAt, boolean editable, List<SourceLine> lines) {
    }

    record FundingInput(String obligationNo, String allotmentClass, String fundingSource) {
    }

    private record Dv(long id, UUID publicId, String dvNo, String status, String fundCode, LocalDate dvDate, long orgUnitId) {
    }

    private Dv dv(UUID id) {
        return jdbc.sql("SELECT id, public_id, dv_no, status, fund_code, dv_date, org_unit_id FROM ap.disbursement_voucher WHERE public_id = :id").param("id", id)
                .query((rs, n) -> new Dv(rs.getLong(1), UUID.fromString(rs.getString(2)), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getObject(6, LocalDate.class), rs.getLong(7)))
                .optional().orElseThrow(() -> new Errors.NotFound("Voucher"));
    }

    @Transactional(readOnly = true)
    public Funding funding(UUID dvId) {
        access.requireAny(VoucherService.READ);
        var d = dv(dvId);
        access.requireRecord(VoucherService.READ, d.orgUnitId, d.fundCode, "Voucher");
        var lines = jdbc.sql("""
                SELECT l.line_no, l.account_code, l.amount, bl.year_no, u.code, u.name, a.code, l.pre_charged
                FROM ap.dv_line l
                LEFT JOIN bud.budget_line bl ON bl.public_id = l.budget_line_id
                LEFT JOIN org.v_unit u ON u.id = bl.org_unit_id
                LEFT JOIN acct.account a ON a.id = bl.account_id
                WHERE l.dv_id = :dv ORDER BY l.line_no""").param("dv", d.id)
                .query((rs, n) -> new SourceLine(rs.getInt(1), rs.getString(2), accountName(rs.getString(2), d.dvDate), money(rs.getBigDecimal(3)),
                        (Integer) rs.getObject(4), rs.getString(5), rs.getString(6), rs.getString(7), rs.getBoolean(8)))
                .list();
        var f = jdbc.sql("""
                SELECT f.obligation_no, f.allotment_class, f.funding_source, u.display_name, f.recorded_at
                FROM ap.dv_funding f LEFT JOIN iam.fas_user u ON u.id = f.recorded_by WHERE f.dv_id = :dv""").param("dv", d.id)
                .query((rs, n) -> new Object[] {rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getObject(5, LocalDateTime.class)})
                .optional();
        var editable = editable(d.status) && access.can(VoucherService.CREATE, AccessGuard.Scope.of(d.orgUnitId, d.fundCode));
        return f.map(x -> new Funding(d.publicId, d.dvNo, d.status, d.fundCode, (String) x[0], (String) x[1], (String) x[2], (String) x[3],
                        x[4] == null ? null : ((LocalDateTime) x[4]).toInstant(ZoneOffset.UTC), editable, lines))
                .orElse(new Funding(d.publicId, d.dvNo, d.status, d.fundCode, null, null, null, null, null, editable, lines));
    }

    private static boolean editable(String status) {
        return status.equals("DRAFT") || status.equals("PENDING_APPROVAL");
    }

    /** The AP clerk states (or corrects) the voucher's source of funds until it is approved. */
    @Transactional
    public Funding setFunding(UUID dvId, FundingInput in) {
        access.requireAny(VoucherService.CREATE);
        var d = dv(dvId);
        access.requireRecord(VoucherService.CREATE, d.orgUnitId, d.fundCode, "Voucher");
        if (!editable(d.status)) {
            throw new Errors.Conflict("DV_STATUS", "The source of funds is stated before the voucher is approved; voucher " + (d.dvNo == null ? "" : d.dvNo + " ")
                    + "is " + d.status.toLowerCase(Locale.ROOT).replace('_', ' '));
        }
        var source = in == null || in.fundingSource() == null ? "" : in.fundingSource().trim();
        if (source.isEmpty() || source.length() > 200) {
            throw new Errors.RuleViolation("FUNDING_SOURCE_REQUIRED", "Say where the money comes from (up to 200 characters), e.g. the fund's share it is paid out of");
        }
        var cls = in.allotmentClass() == null || in.allotmentClass().isBlank() ? null : in.allotmentClass().trim().toUpperCase(Locale.ROOT);
        if (cls != null && !ALLOTMENT_CLASSES.contains(cls)) {
            throw new Errors.RuleViolation("INVALID_ALLOTMENT_CLASS", "The allotment class is Personnel Services, MOOE, Capital Outlay or Financial Expenses");
        }
        var obligation = in.obligationNo() == null || in.obligationNo().isBlank() ? null : in.obligationNo().trim();
        if (obligation != null && obligation.length() > 60) {
            throw new Errors.RuleViolation("INVALID_OBLIGATION_NO", "The BURS number is up to 60 characters");
        }
        var now = LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC);
        var n = jdbc.sql("""
                UPDATE ap.dv_funding SET obligation_no = :o, allotment_class = :c, funding_source = :s, recorded_by = :by, recorded_at = :at,
                    row_version = row_version + 1 WHERE dv_id = :dv""").param("o", obligation).param("c", cls).param("s", source)
                .param("by", currentUser.requireId()).param("at", now).param("dv", d.id).update();
        if (n == 0) {
            jdbc.sql("""
                    INSERT INTO ap.dv_funding (dv_id, obligation_no, allotment_class, funding_source, recorded_by, recorded_at, row_version)
                    VALUES (:dv, :o, :c, :s, :by, :at, 0)""").param("dv", d.id).param("o", obligation).param("c", cls).param("s", source)
                    .param("by", currentUser.requireId()).param("at", now).update();
        }
        var after = new LinkedHashMap<String, Object>();
        after.put("obligationNo", obligation == null ? "" : obligation);
        after.put("allotmentClass", cls == null ? "" : cls);
        after.put("fundingSource", source);
        audit.record(AuditEntry.of(VoucherService.MODULE, "voucher", "DV_FUNDING_SET").object("DisbursementVoucher", d.dvNo == null ? d.publicId.toString() : d.dvNo)
                .after(after).build());
        return funding(dvId);
    }

    /** The BURS number of a voucher, for its print (Box: ORS/BURS No.); empty when not stated. */
    String obligationNoOf(UUID dvPublicId) {
        return jdbc.sql("SELECT f.obligation_no FROM ap.dv_funding f JOIN ap.disbursement_voucher d ON d.id = f.dv_id WHERE d.public_id = :id")
                .param("id", dvPublicId).query(String.class).optional().orElse("");
    }

    /** The BURS number of a voucher, for its print (Box: ORS/BURS No.); empty when not stated. */
    String obligationNo(long dvId) {
        return jdbc.sql("SELECT obligation_no FROM ap.dv_funding WHERE dv_id = :dv").param("dv", dvId).query(String.class).optional().orElse("");
    }

    // --- 13.6: sources and application of funds ----------------------------------------------------------------------

    record SourceRow(String fundCode, String fundingSource, String allotmentClass, Integer budgetYear, String budgetOfficeCode, String budgetOfficeName,
            String budgetAccountCode, String budgetAccountName, long vouchers, BigDecimal amount) {
    }

    record ApplicationRow(String fundCode, String kind, String accountCode, String accountName, long vouchers, BigDecimal amount) {
    }

    record VoucherRow(UUID dvId, String dvNo, LocalDate dvDate, String status, String fundCode, String payee, String obligationNo, String fundingSource,
            BigDecimal gross, BigDecimal tax, BigDecimal penalty, BigDecimal net) {
    }

    record FundTotal(String fundCode, BigDecimal sources, BigDecimal charges, BigDecimal withheld, BigDecimal penalties, BigDecimal toPayees) {
    }

    record SourcesAndUses(LocalDate from, LocalDate to, String fundCode, List<SourceRow> sources, List<ApplicationRow> applications,
            List<FundTotal> totals, List<VoucherRow> vouchers, long withoutObligationNo) {
    }

    /** Vouchers approved (or paid) with dates in the period: where each peso came from and what it was applied to. */
    @Transactional(readOnly = true)
    public SourcesAndUses sourcesAndUses(LocalDate from, LocalDate to, String fundCode) {
        var visible = access.requireAny(VoucherService.READ);
        var t = to == null ? clock.today() : to;
        var f = from == null ? t.withDayOfMonth(1) : from;
        if (f.isAfter(t) || ChronoUnit.DAYS.between(f, t) > 366 * 5) {
            throw new Errors.RuleViolation("PERIOD_INVALID", "Choose a period of up to five years that starts before it ends");
        }
        var fund = fundCode == null || fundCode.isBlank() ? null : fundCode.trim().toUpperCase(Locale.ROOT);
        var of = OfficeFilter.of(visible, "d.org_unit_id", "d.fund_code", "sc");
        var where = " d.status IN ('APPROVED', 'PAID', 'CANCEL_PENDING') AND d.dv_date BETWEEN :f AND :t AND (:fund IS NULL OR d.fund_code = :fund) AND "
                + of.sql();
        var sources = jdbc.sql("""
                SELECT d.fund_code, COALESCE(fd.funding_source, ''), fd.allotment_class, bl.year_no, u.code, u.name, a.code,
                       COUNT(DISTINCT d.id), SUM(l.amount)
                FROM ap.disbursement_voucher d JOIN ap.dv_line l ON l.dv_id = d.id
                LEFT JOIN ap.dv_funding fd ON fd.dv_id = d.id
                LEFT JOIN bud.budget_line bl ON bl.public_id = l.budget_line_id
                LEFT JOIN org.v_unit u ON u.id = bl.org_unit_id
                LEFT JOIN acct.account a ON a.id = bl.account_id
                WHERE
                """ + where + """

                GROUP BY d.fund_code, COALESCE(fd.funding_source, ''), fd.allotment_class, bl.year_no, u.code, u.name, a.code
                ORDER BY d.fund_code, 2, 3, 4, 5, 7""").param("f", f).param("t", t).param("fund", fund).params(of.params())
                .query((rs, n) -> new SourceRow(rs.getString(1), rs.getString(2).isEmpty() ? "Not stated" : rs.getString(2), rs.getString(3),
                        (Integer) rs.getObject(4), rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(7) == null ? null
                                : accountName(rs.getString(7), t), rs.getLong(8), money(rs.getBigDecimal(9))))
                .list();
        var applications = new ArrayList<ApplicationRow>();
        applications.addAll(jdbc.sql("""
                SELECT d.fund_code, l.account_code, COUNT(DISTINCT d.id), SUM(l.amount)
                FROM ap.disbursement_voucher d JOIN ap.dv_line l ON l.dv_id = d.id WHERE
                """ + where + """

                GROUP BY d.fund_code, l.account_code ORDER BY d.fund_code, l.account_code""").param("f", f).param("t", t).param("fund", fund).params(of.params())
                .query((rs, n) -> new ApplicationRow(rs.getString(1), "CHARGE", rs.getString(2), accountName(rs.getString(2), t), rs.getLong(3),
                        money(rs.getBigDecimal(4))))
                .list());
        var vouchers = jdbc.sql("""
                SELECT d.public_id, d.dv_no, d.dv_date, d.status, d.fund_code, d.payee_name, fd.obligation_no, fd.funding_source,
                       d.gross_amount, d.tax_amount, d.penalty_amount, d.net_amount
                FROM ap.disbursement_voucher d LEFT JOIN ap.dv_funding fd ON fd.dv_id = d.id WHERE
                """ + where + """

                ORDER BY d.fund_code, d.dv_date, d.dv_no""").param("f", f).param("t", t).param("fund", fund).params(of.params())
                .query((rs, n) -> new VoucherRow(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getObject(3, LocalDate.class), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8), money(rs.getBigDecimal(9)), money(rs.getBigDecimal(10)),
                        money(rs.getBigDecimal(11)), money(rs.getBigDecimal(12))))
                .list();
        var totals = new ArrayList<FundTotal>();
        var byFund = new TreeMap<String, List<VoucherRow>>();
        vouchers.forEach(v -> byFund.computeIfAbsent(v.fundCode(), k -> new ArrayList<>()).add(v));
        for (var e : byFund.entrySet()) {
            var vs = e.getValue();
            var tax = sum(vs, VoucherRow::tax);
            var pen = sum(vs, VoucherRow::penalty);
            var net = sum(vs, VoucherRow::net);
            if (tax.signum() != 0) {
                applications.add(new ApplicationRow(e.getKey(), "WITHHELD", null, "Taxes withheld, due to the BIR", vs.stream().filter(v -> v.tax().signum() != 0)
                        .count(), tax));
            }
            if (pen.signum() != 0) {
                applications.add(new ApplicationRow(e.getKey(), "PENALTY", null, "Penalties deducted (liquidated damages)", vs.stream()
                        .filter(v -> v.penalty().signum() != 0).count(), pen));
            }
            applications.add(new ApplicationRow(e.getKey(), "PAYEES", null, "Net paid or payable to payees", vs.size(), net));
            totals.add(new FundTotal(e.getKey(), sources.stream().filter(s -> s.fundCode().equals(e.getKey())).map(SourceRow::amount)
                    .reduce(BigDecimal.ZERO, BigDecimal::add), sum(vs, VoucherRow::gross), tax, pen, net));
        }
        applications.sort(Comparator.comparing(ApplicationRow::fundCode));
        return new SourcesAndUses(f, t, fund, sources, applications, totals, vouchers, vouchers.stream().filter(v -> v.obligationNo() == null).count());
    }

    // --- 13.12: supplier billings not yet paid, aged ------------------------------------------------------------------

    record BillingRow(String source, UUID documentId, String documentNo, String invoiceNo, LocalDate invoiceDate, LocalDate receivedDate,
            String supplierCode, String supplierName, String fundCode, BigDecimal amount, String stage, long days, String bucket) {
    }

    record Bucket(String label, long count, BigDecimal amount) {
    }

    record BillingTracking(LocalDate asOf, List<Bucket> buckets, List<BillingRow> rows, BigDecimal total) {
    }

    /**
     * Every billing PCSO received and has not paid, wherever it waits: on a Request for Payment not yet vouchered, a
     * supplier invoice (matched or not) not yet paid, or a voucher not yet paid; aged from the day it was received.
     */
    @Transactional(readOnly = true)
    public BillingTracking billings(LocalDate asOf, String fundCode, List<Integer> bucketDays) {
        var visible = access.requireAny(VoucherService.READ);
        var rf = OfficeFilter.of(visible, "r.org_unit_id", "r.fund_code", "rs");
        var inf = OfficeFilter.of(visible, "i.org_unit_id", "i.fund_code", "is");
        var df = OfficeFilter.of(visible, "d.org_unit_id", "d.fund_code", "ds");
        var date = asOf == null ? clock.today() : asOf;
        var fund = fundCode == null || fundCode.isBlank() ? null : fundCode.trim().toUpperCase(Locale.ROOT);
        var limits = bucketDays == null || bucketDays.isEmpty() ? List.of(30, 60, 90) : bucketDays.stream().sorted().distinct().toList();
        if (limits.size() > 8 || limits.get(0) < 1) {
            throw new Errors.RuleViolation("INVALID_BUCKETS", "Give up to eight age limits in days, each at least 1");
        }
        var rows = new ArrayList<BillingRow>();
        // requests for payment not yet vouchered
        jdbc.sql("""
                SELECT r.public_id, r.rfp_no, b.invoice_no, b.invoice_date, COALESCE(b.received_date, r.request_date), s.code, s.name, r.fund_code, b.amount, r.status
                FROM ap.payment_request_billing b JOIN ap.payment_request r ON r.id = b.request_id JOIN sup.v_supplier s ON s.id = r.supplier_id
                WHERE r.status IN ('DRAFT', 'PENDING_APPROVAL', 'APPROVED') AND (:fund IS NULL OR r.fund_code = :fund) AND\s""" + rf.sql())
                .param("fund", fund).params(rf.params())
                .query((rs, n) -> row("Request for Payment", rs, date, limits, switch (rs.getString(10)) {
                    case "DRAFT" -> "Request being prepared";
                    case "PENDING_APPROVAL" -> "Request awaiting department approval";
                    default -> "Request approved, voucher not yet prepared";
                })).list().forEach(rows::add);
        // supplier invoices against POs not yet paid
        jdbc.sql("""
                SELECT i.public_id, i.po_no, i.invoice_no, i.invoice_date, i.received_date, s.code, s.name, i.fund_code, i.stated_total, i.status, i.match_status
                FROM ap.supplier_invoice i JOIN sup.v_supplier s ON s.id = i.supplier_id
                WHERE i.status IN ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'VOUCHERED') AND (:fund IS NULL OR i.fund_code = :fund) AND\s""" + inf.sql())
                .param("fund", fund).params(inf.params())
                .query((rs, n) -> row("Supplier invoice", rs, date, limits, switch (rs.getString(10)) {
                    case "DRAFT" -> "EXCEPTION".equals(rs.getString(11)) ? "Invoice with match exceptions" : "Invoice being matched";
                    case "PENDING_APPROVAL" -> "Matched, awaiting the Department Manager";
                    case "APPROVED" -> "Matched and approved, voucher not yet prepared";
                    default -> "Vouchered, not yet paid";
                })).list().forEach(rows::add);
        // vouchers not yet paid, other than those of supplier invoices (counted above)
        jdbc.sql("""
                SELECT d.public_id, d.dv_no, b.invoice_no, b.invoice_date, COALESCE(b.received_date, CAST(DATEADD(HOUR, 8, d.prepared_at) AS DATE)),
                       s.code, s.name, d.fund_code, b.amount, d.status
                FROM ap.dv_billing b JOIN ap.disbursement_voucher d ON d.id = b.dv_id JOIN sup.v_supplier s ON s.id = d.supplier_id
                WHERE d.status IN ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'CANCEL_PENDING') AND d.invoice_id IS NULL
                  AND (:fund IS NULL OR d.fund_code = :fund) AND\s""" + df.sql()).param("fund", fund).params(df.params())
                .query((rs, n) -> row("Disbursement voucher", rs, date, limits, switch (rs.getString(10)) {
                    case "DRAFT" -> "Voucher being prepared";
                    case "PENDING_APPROVAL" -> "Voucher awaiting approval";
                    case "CANCEL_PENDING" -> "Voucher cancellation pending";
                    default -> "Voucher approved, not yet paid";
                })).list().forEach(rows::add);
        rows.removeIf(r -> r.receivedDate().isAfter(date));
        rows.sort(Comparator.comparing(BillingRow::days).reversed().thenComparing(BillingRow::supplierName));
        var labels = bucketLabels(limits);
        var buckets = new ArrayList<Bucket>();
        for (var label : labels) {
            var in = rows.stream().filter(r -> r.bucket().equals(label)).toList();
            buckets.add(new Bucket(label, in.size(), sum(in, BillingRow::amount)));
        }
        return new BillingTracking(date, buckets, rows, sum(rows, BillingRow::amount));
    }

    private BillingRow row(String source, java.sql.ResultSet rs, LocalDate asOf, List<Integer> limits, String stage) throws java.sql.SQLException {
        var received = rs.getObject(5, LocalDate.class);
        var days = Math.max(0, ChronoUnit.DAYS.between(received, asOf));
        return new BillingRow(source, UUID.fromString(rs.getString(1)), rs.getString(2), rs.getString(3), rs.getObject(4, LocalDate.class), received,
                rs.getString(6), rs.getString(7), rs.getString(8), money(rs.getBigDecimal(9)), stage, days, bucket(days, limits));
    }

    static List<String> bucketLabels(List<Integer> limits) {
        var out = new ArrayList<String>();
        var lo = 0;
        for (var l : limits) {
            out.add(lo + "-" + l + " days");
            lo = l + 1;
        }
        out.add("Over " + limits.get(limits.size() - 1) + " days");
        return out;
    }

    static String bucket(long days, List<Integer> limits) {
        var lo = 0;
        for (var l : limits) {
            if (days <= l) {
                return lo + "-" + l + " days";
            }
            lo = l + 1;
        }
        return "Over " + limits.get(limits.size() - 1) + " days";
    }

    // --- 13.16: payment register --------------------------------------------------------------------------------------

    record PaymentRow(UUID dvId, LocalDate paidOn, String dvNo, LocalDate dvDate, String fundCode, String officeCode, String supplierCode, String payee,
            String particulars, String method, String bankAccountCode, String checkNo, String obligationNo, String invoices, BigDecimal gross,
            BigDecimal tax, BigDecimal penalty, BigDecimal net) {
    }

    record PaymentRegister(LocalDate from, LocalDate to, String fundCode, String method, List<PaymentRow> rows, BigDecimal gross, BigDecimal tax,
            BigDecimal penalty, BigDecimal net) {
    }

    /** Vouchers paid in the period (check released or cash paid), filtered by fund, method, payee or bank account. */
    @Transactional(readOnly = true)
    public PaymentRegister register(LocalDate from, LocalDate to, String fundCode, String method, UUID supplierId, String bankAccountCode) {
        var visible = access.requireAny(VoucherService.READ);
        var of = OfficeFilter.of(visible, "d.org_unit_id", "d.fund_code", "sc");
        var t = to == null ? clock.today() : to;
        var f = from == null ? t.withDayOfMonth(1) : from;
        if (f.isAfter(t) || ChronoUnit.DAYS.between(f, t) > 366 * 5) {
            throw new Errors.RuleViolation("PERIOD_INVALID", "Choose a period of up to five years that starts before it ends");
        }
        var fund = fundCode == null || fundCode.isBlank() ? null : fundCode.trim().toUpperCase(Locale.ROOT);
        var m = method == null || method.isBlank() ? null : method.trim().toUpperCase(Locale.ROOT);
        var bank = bankAccountCode == null || bankAccountCode.isBlank() ? null : bankAccountCode.trim();
        var rows = jdbc.sql("""
                SELECT d.public_id, CAST(DATEADD(HOUR, 8, d.paid_at) AS DATE), d.dv_no, d.dv_date, d.fund_code, u.code, s.code, d.payee_name, d.particulars,
                       d.payment_method, d.payment_ref, fd.obligation_no,
                       (SELECT STRING_AGG(CONCAT(b.invoice_no, ' (', FORMAT(b.invoice_date, 'MM/dd/yyyy'), ')'), '; ') FROM ap.dv_billing b WHERE b.dv_id = d.id),
                       d.gross_amount, d.tax_amount, d.penalty_amount, d.net_amount
                FROM ap.disbursement_voucher d JOIN sup.supplier s ON s.id = d.supplier_id JOIN org.v_unit u ON u.id = d.org_unit_id
                LEFT JOIN ap.dv_funding fd ON fd.dv_id = d.id
                WHERE d.status = 'PAID' AND CAST(DATEADD(HOUR, 8, d.paid_at) AS DATE) BETWEEN :f AND :t AND (:fund IS NULL OR d.fund_code = :fund)
                  AND (:m IS NULL OR d.payment_method = :m) AND (:sup IS NULL OR s.public_id = :sup)
                  AND (:bank IS NULL OR d.payment_ref LIKE CONCAT(:bank, ':%')) AND\s""" + of.sql() + """

                ORDER BY d.paid_at, d.dv_no""").params(of.params()).param("f", f).param("t", t)
                .param("fund", fund).param("m", m).param("sup", supplierId).param("bank", bank)
                .query((rs, n) -> {
                    var ref = rs.getString(11) == null ? "" : rs.getString(11);
                    var check = "CHECK".equals(rs.getString(10)) && ref.contains(":");
                    return new PaymentRow(UUID.fromString(rs.getString(1)), rs.getObject(2, LocalDate.class), rs.getString(3), rs.getObject(4, LocalDate.class),
                            rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(9), rs.getString(10),
                            check ? ref.substring(0, ref.indexOf(':')) : null, check ? ref.substring(ref.indexOf(':') + 1) : ref.isEmpty() ? null : ref,
                            rs.getString(12), rs.getString(13), money(rs.getBigDecimal(14)), money(rs.getBigDecimal(15)), money(rs.getBigDecimal(16)),
                            money(rs.getBigDecimal(17)));
                }).list();
        return new PaymentRegister(f, t, fund, m, rows, sum(rows, PaymentRow::gross), sum(rows, PaymentRow::tax), sum(rows, PaymentRow::penalty),
                sum(rows, PaymentRow::net));
    }

    // --- helpers ---

    private String accountName(String code, LocalDate date) {
        return code == null ? null : chart.account(code, date).map(ChartApi.AccountRef::name).orElse(code);
    }

    static BigDecimal money(BigDecimal v) {
        return v == null ? BigDecimal.ZERO.setScale(2) : v.setScale(2, RoundingMode.HALF_UP);
    }

    static <T> BigDecimal sum(List<T> rows, Function<T, BigDecimal> f) {
        return rows.stream().map(f).reduce(BigDecimal.ZERO.setScale(2), BigDecimal::add);
    }
}
