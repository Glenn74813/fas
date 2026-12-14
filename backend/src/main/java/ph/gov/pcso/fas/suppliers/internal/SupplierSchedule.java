package ph.gov.pcso.fas.suppliers.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Types;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The supplier schedule (TOR 12.10) and the supplier subledger reconciliation (TOR 12.9).
 *
 * <p>Schedule: one supplier's monthly and year-to-date purchases (approved purchase orders), invoices, vouchers,
 * withholding and payments; its purchase history (POs and inspection and acceptance reports); its balance as of a date
 * (approved vouchers not yet paid, and approved invoices not yet vouchered); its open items with aging from the due date
 * (received or voucher date plus the supplier's terms); and its payment history (vouchers with their checks or cash
 * payments). Every document carries the path of the screen that opens it.
 *
 * <p>Reconciliation: per supplier and control account, what the payables records say is owed on a date beside the
 * general ledger balance of the lines posted to that supplier (subsidiary ledger SUPPLIER), and the postings to the
 * control accounts that name no supplier, so the subledger is shown to agree with the general ledger.
 */
@Service
class SupplierSchedule {

    static final String AP_READ = "ap:dv:read";
    static final String PROC_READ = "proc:read";
    private static final List<String> PO_COUNTED = List.of("APPROVED", "PARTIALLY_SERVED", "SERVED", "CANCEL_PENDING", "CLOSED");

    record Month(int month, BigDecimal purchases, BigDecimal invoices, BigDecimal vouchers, BigDecimal withholding, BigDecimal payments) {
    }

    record Doc(String kind, String number, LocalDate date, String status, BigDecimal amount, String reference, String path) {
    }

    record OpenItem(String kind, String number, LocalDate date, LocalDate dueDate, int daysPastDue, String bucket, BigDecimal amount, String path) {
    }

    record Payment(String dvNo, LocalDate dvDate, BigDecimal gross, BigDecimal withholding, BigDecimal net, String status, String method,
            String reference, LocalDate paidOn, String path) {
    }

    record Schedule(String code, String name, String tin, String address, String accountGroup, String status, int year, LocalDate asOf,
            List<Month> months, Month yearToDate, BigDecimal payableBalance, BigDecimal unvoucheredInvoices, BigDecimal balance,
            Map<String, BigDecimal> aging, List<OpenItem> openItems, List<Doc> purchases, List<Payment> payments, boolean payablesShown) {
    }

    record ReconLine(String supplierCode, String supplierName, String accountCode, String accountName, BigDecimal records, BigDecimal ledger,
            BigDecimal difference) {
    }

    record Reconciliation(LocalDate asOf, List<ReconLine> lines, List<ReconLine> unassigned, BigDecimal records, BigDecimal ledger,
            BigDecimal difference, boolean agrees) {
    }

    private final JdbcClient jdbc;
    private final SupplierService suppliers;
    private final SupplierRepository repository;
    private final AccessGuard access;
    private final BusinessClock clock;

    SupplierSchedule(JdbcClient jdbc, SupplierService suppliers, SupplierRepository repository, AccessGuard access, BusinessClock clock) {
        this.jdbc = jdbc;
        this.suppliers = suppliers;
        this.repository = repository;
        this.access = access;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public Schedule schedule(String code, Integer year, LocalDate asOf) {
        var view = suppliers.get(code); // checks read access and claimant confidentiality
        var s = repository.findByCode(view.code()).orElseThrow();
        var today = clock.today();
        var date = asOf == null ? today : asOf;
        if (date.isAfter(today)) {
            throw new Errors.RuleViolation("FUTURE_DATE", "Show the schedule as of today or an earlier date");
        }
        int y = year == null ? date.getYear() : year;
        if (y < 2000 || y > date.getYear()) {
            throw new Errors.RuleViolation("INVALID_YEAR", "Choose a year up to " + date.getYear());
        }
        var from = LocalDate.of(y, 1, 1);
        var to = LocalDate.of(y, 12, 31).isAfter(date) ? date : LocalDate.of(y, 12, 31);
        var asOfVersion = suppliers.findAsOf(s.getId(), date).orElseThrow();
        // Inc 165: a supplier is shared reference data, but its purchase orders and payables are counted only for the
        // offices and funds the user may read them in (head office: all)
        var apScope = access.scopeOf(AP_READ);
        var payables = !apScope.isEmpty();
        var poScope = access.scopeOf(PROC_READ);
        var id = s.getId();

        var m = new HashMap<Integer, BigDecimal[]>();
        for (int i = 1; i <= 12; i++) {
            m.put(i, new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO});
        }
        if (!poScope.isEmpty()) {
            monthly("SELECT MONTH(po_date), SUM(total_amount) FROM procurement.purchase_order WHERE supplier_id = :s AND po_date BETWEEN :f AND :t "
                    + "AND status IN (:st) AND {office} GROUP BY MONTH(po_date)", id, from, to, m, 0, ph.gov.pcso.fas.shared.security.OfficeFilter.of(poScope, "org_unit_id", "fund_code", "spo"));
        }
        if (payables) {
            var ap = ph.gov.pcso.fas.shared.security.OfficeFilter.of(apScope, "org_unit_id", "fund_code", "sap");
            monthly("SELECT MONTH(invoice_date), SUM(total_amount) FROM ap.supplier_invoice WHERE supplier_id = :s AND invoice_date BETWEEN :f AND :t "
                    + "AND status NOT IN ('DRAFT', 'REJECTED', 'CANCELLED') AND {office} GROUP BY MONTH(invoice_date)", id, from, to, m, 1, ap);
            monthly("SELECT MONTH(dv_date), SUM(gross_amount) FROM disb WHERE 1 = 1 AND {office} GROUP BY MONTH(dv_date)", id, from, to, m, 2, ap);
            monthly("SELECT MONTH(dv_date), SUM(tax_amount) FROM disb WHERE 1 = 1 AND {office} GROUP BY MONTH(dv_date)", id, from, to, m, 3, ap);
            monthly("SELECT MONTH(paid_at), SUM(net_amount) FROM ap.disbursement_voucher WHERE supplier_id = :s AND status = 'PAID' "
                    + "AND paid_at >= :f AND paid_at < DATEADD(DAY, 1, CAST(:t AS DATE)) AND {office} GROUP BY MONTH(paid_at)", id, from, to, m, 4, ap);
        }
        var months = new ArrayList<Month>();
        var ytd = new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO};
        for (int i = 1; i <= (y == date.getYear() ? date.getMonthValue() : 12); i++) {
            var a = m.get(i);
            months.add(new Month(i, r(a[0]), r(a[1]), r(a[2]), r(a[3]), r(a[4])));
            for (int k = 0; k < 5; k++) {
                ytd[k] = ytd[k].add(a[k]);
            }
        }

        var next = date.plusDays(1).atStartOfDay();
        BigDecimal payable = BigDecimal.ZERO;
        BigDecimal unvouchered = BigDecimal.ZERO;
        var open = new ArrayList<OpenItem>();
        var payments = new ArrayList<Payment>();
        int terms = s.getPaymentTermsDays() == null ? 0 : s.getPaymentTermsDays();
        if (payables) {
            var dvf = ph.gov.pcso.fas.shared.security.OfficeFilter.of(apScope, "org_unit_id", "fund_code", "sdv");
            var inf = ph.gov.pcso.fas.shared.security.OfficeFilter.of(apScope, "i.org_unit_id", "i.fund_code", "sin");
            var pyf = ph.gov.pcso.fas.shared.security.OfficeFilter.of(apScope, "d.org_unit_id", "d.fund_code", "spy");
            for (var o : jdbc.sql("""
                    SELECT dv_no, dv_date, net_amount, public_id FROM ap.disbursement_voucher
                    WHERE supplier_id = :s AND approved_at < :next
                      AND (status IN ('APPROVED', 'CANCEL_PENDING') AND payment_ref IS NULL OR status = 'PAID' AND (paid_at IS NULL OR paid_at >= :next))
                      AND {office}
                    ORDER BY dv_date""".replace("{office}", dvf.sql())).params(dvf.params()).param("s", id).param("next", next)
                    .query((rs, n) -> item("Voucher", rs.getString(1), rs.getObject(2, LocalDate.class), terms, date, rs.getBigDecimal(3),
                            "/payables?id=" + low(rs.getString(4)))).list()) {
                open.add(o);
                payable = payable.add(o.amount());
            }
            for (var o : jdbc.sql("""
                    SELECT i.invoice_no, i.received_date, i.total_amount, i.public_id FROM ap.supplier_invoice i
                    LEFT JOIN ap.disbursement_voucher d ON d.id = i.dv_id
                    WHERE i.supplier_id = :s AND i.status IN ('APPROVED', 'VOUCHERED', 'PAID') AND i.decided_at < :next
                      AND (d.id IS NULL OR d.approved_at IS NULL OR d.approved_at >= :next) AND {office}
                    ORDER BY i.received_date""".replace("{office}", inf.sql())).params(inf.params()).param("s", id).param("next", next)
                    .query((rs, n) -> item("Invoice", rs.getString(1), rs.getObject(2, LocalDate.class), terms, date, rs.getBigDecimal(3),
                            "/payables?tab=invoices&invoice=" + low(rs.getString(4)))).list()) {
                open.add(o);
                unvouchered = unvouchered.add(o.amount());
            }
            payments.addAll(jdbc.sql("""
                    SELECT d.dv_no, d.dv_date, d.gross_amount, d.tax_amount, d.net_amount, d.status, d.payment_method,
                           COALESCE(c.check_no, d.payment_ref), COALESCE(c.check_date, cp.payment_date, CAST(d.paid_at AS DATE)), d.public_id
                    FROM ap.disbursement_voucher d
                    OUTER APPLY (SELECT TOP 1 k.check_no, k.check_date FROM chk.[check] k WHERE k.dv_id = d.id AND k.status <> 'CANCELLED'
                                 ORDER BY k.id DESC) c
                    LEFT JOIN cash.cash_payment cp ON cp.dv_id = d.id
                    WHERE d.supplier_id = :s AND d.status IN ('APPROVED', 'PAID', 'CANCEL_PENDING') AND d.dv_date BETWEEN :f AND :t AND {office}
                    ORDER BY d.dv_date DESC, d.dv_no DESC""".replace("{office}", pyf.sql())).params(pyf.params()).param("s", id).param("f", from).param("t", to)
                    .query((rs, n) -> new Payment(rs.getString(1), rs.getObject(2, LocalDate.class), r(rs.getBigDecimal(3)), r(rs.getBigDecimal(4)),
                            r(rs.getBigDecimal(5)), rs.getString(6), rs.getString(7) == null ? null : SupplierService.words(rs.getString(7)), rs.getString(8),
                            rs.getObject(9, LocalDate.class), "/payables?id=" + low(rs.getString(10)))).list());
        }
        open.sort(Comparator.comparing(OpenItem::dueDate));
        var aging = new LinkedHashMap<String, BigDecimal>();
        for (var b : List.of("Not yet due", "1-30 days", "31-60 days", "61-90 days", "Over 90 days")) {
            aging.put(b, BigDecimal.ZERO);
        }
        open.forEach(o -> aging.merge(o.bucket(), o.amount(), BigDecimal::add));

        var purchases = new ArrayList<Doc>();
        var pof = ph.gov.pcso.fas.shared.security.OfficeFilter.of(poScope, "org_unit_id", "fund_code", "slp");
        var iaf = ph.gov.pcso.fas.shared.security.OfficeFilter.of(poScope, "ipo.org_unit_id", "ipo.fund_code", "sli");
        purchases.addAll(jdbc.sql("""
                SELECT po_no, po_date, status, total_amount, CONVERT(NVARCHAR(10), expected_delivery, 23) FROM procurement.purchase_order
                WHERE supplier_id = :s AND po_date BETWEEN :f AND :t AND po_no IS NOT NULL AND {office} ORDER BY po_date DESC, po_no DESC"""
                .replace("{office}", pof.sql())).params(pof.params())
                .param("s", id).param("f", from).param("t", to)
                .query((rs, n) -> new Doc("Purchase order", rs.getString(1), rs.getObject(2, LocalDate.class), rs.getString(3), r(rs.getBigDecimal(4)),
                        "delivery due " + rs.getString(5), "/procurement?tab=orders")).list());
        purchases.addAll(jdbc.sql("""
                SELECT iar_no, delivery_date, status, po_no, dr_no FROM inv.iar
                WHERE supplier_id = :s AND delivery_date BETWEEN :f AND :t AND iar_no IS NOT NULL
                  AND EXISTS (SELECT 1 FROM procurement.purchase_order ipo WHERE ipo.public_id = inv.iar.po_id AND {office})
                ORDER BY delivery_date DESC""".replace("{office}", iaf.sql())).params(iaf.params())
                .param("s", id).param("f", from).param("t", to)
                .query((rs, n) -> new Doc("Inspection and acceptance", rs.getString(1), rs.getObject(2, LocalDate.class), rs.getString(3), null,
                        "PO " + rs.getString(4) + ", DR " + rs.getString(5), "/inventory?tab=receiving")).list());
        if (payables) {
            purchases.addAll(jdbc.sql("""
                    SELECT invoice_no, invoice_date, status, total_amount, po_no, public_id FROM ap.supplier_invoice
                    WHERE supplier_id = :s AND invoice_date BETWEEN :f AND :t AND status NOT IN ('DRAFT') AND {office}
                    ORDER BY invoice_date DESC""".replace("{office}", ph.gov.pcso.fas.shared.security.OfficeFilter.of(apScope, "org_unit_id", "fund_code", "sli2").sql()))
                    .params(ph.gov.pcso.fas.shared.security.OfficeFilter.of(apScope, "org_unit_id", "fund_code", "sli2").params())
                    .param("s", id).param("f", from).param("t", to)
                    .query((rs, n) -> new Doc("Supplier invoice", rs.getString(1), rs.getObject(2, LocalDate.class), rs.getString(3), r(rs.getBigDecimal(4)),
                            "PO " + rs.getString(5), "/payables?tab=invoices&invoice=" + low(rs.getString(6)))).list());
        }
        purchases.sort(Comparator.comparing(Doc::date).reversed());
        return new Schedule(s.getCode(), asOfVersion.name(), asOfVersion.tin(), asOfVersion.address(), view.accountGroupName(), s.getStatus().name(), y,
                date, months, new Month(0, r(ytd[0]), r(ytd[1]), r(ytd[2]), r(ytd[3]), r(ytd[4])), r(payable), r(unvouchered),
                r(payable.add(unvouchered)), aging, open, purchases, payments, payables);
    }

    private void monthly(String sql, long supplierId, LocalDate from, LocalDate to, Map<Integer, BigDecimal[]> m, int slot,
            ph.gov.pcso.fas.shared.security.OfficeFilter office) {
        var q = sql.replace("FROM disb WHERE 1 = 1", "FROM ap.disbursement_voucher WHERE supplier_id = :s AND dv_date BETWEEN :f AND :t "
                + "AND status IN ('APPROVED', 'PAID', 'CANCEL_PENDING')").replace("{office}", office.sql());
        var spec = jdbc.sql(q).params(office.params()).param("s", supplierId).param("f", from).param("t", to);
        if (q.contains(":st")) {
            spec = spec.param("st", PO_COUNTED);
        }
        spec.query((rs, n) -> {
            m.get(rs.getInt(1))[slot] = m.get(rs.getInt(1))[slot].add(rs.getBigDecimal(2));
            return Boolean.TRUE;
        }).list();
    }

    private static OpenItem item(String kind, String number, LocalDate date, int terms, LocalDate asOf, BigDecimal amount, String path) {
        var due = date.plusDays(terms);
        int past = (int) Math.max(0, ChronoUnit.DAYS.between(due, asOf));
        var bucket = !asOf.isAfter(due) ? "Not yet due" : past <= 30 ? "1-30 days" : past <= 60 ? "31-60 days" : past <= 90 ? "61-90 days" : "Over 90 days";
        return new OpenItem(kind, number, date, due, past, bucket, r(amount), path);
    }

    /** Per supplier and control account, the payables records beside the ledger (TOR 12.9). */
    @Transactional(readOnly = true)
    public Reconciliation reconcile(LocalDate asOf, String fundCode) {
        access.requireAny(SupplierService.READ);
        access.require(AP_READ); // reconciled with the control accounts of the ledger: entity-wide, head office
        var today = clock.today();
        var date = asOf == null ? today : asOf;
        if (date.isAfter(today)) {
            throw new Errors.RuleViolation("FUTURE_DATE", "Reconcile as of today or an earlier date, e.g. a month end");
        }
        var fund = fundCode == null || fundCode.isBlank() ? null : fundCode.trim().toUpperCase(java.util.Locale.ROOT);
        var next = date.plusDays(1).atStartOfDay();
        var fundParam = new SqlParameterValue(Types.NVARCHAR, fund);
        var records = new HashMap<String, BigDecimal>(); // supplierId|account -> amount
        jdbc.sql("""
                SELECT supplier_id, payable_account, SUM(net_amount) FROM ap.disbursement_voucher
                WHERE payable_account IS NOT NULL AND approved_at < :next AND (:fund IS NULL OR fund_code = :fund)
                  AND (status IN ('APPROVED', 'CANCEL_PENDING') AND payment_ref IS NULL OR status = 'PAID' AND (paid_at IS NULL OR paid_at >= :next))
                GROUP BY supplier_id, payable_account""").param("next", next).param("fund", fundParam)
                .query((rs, n) -> records.merge(rs.getLong(1) + "|" + rs.getString(2), rs.getBigDecimal(3), BigDecimal::add)).list();
        jdbc.sql("""
                SELECT i.supplier_id, i.clearing_account, SUM(i.total_amount) FROM ap.supplier_invoice i
                LEFT JOIN ap.disbursement_voucher d ON d.id = i.dv_id
                WHERE i.clearing_account IS NOT NULL AND i.status IN ('APPROVED', 'VOUCHERED', 'PAID') AND i.decided_at < :next
                  AND (:fund IS NULL OR i.fund_code = :fund) AND (d.id IS NULL OR d.approved_at IS NULL OR d.approved_at >= :next)
                GROUP BY i.supplier_id, i.clearing_account""").param("next", next).param("fund", fundParam)
                .query((rs, n) -> records.merge(rs.getLong(1) + "|" + rs.getString(2), rs.getBigDecimal(3), BigDecimal::add)).list();
        var accounts = new java.util.HashSet<String>();
        records.keySet().forEach(k -> accounts.add(k.substring(k.indexOf('|') + 1)));
        accounts.addAll(jdbc.sql("SELECT DISTINCT payable_account FROM ap.disbursement_voucher WHERE payable_account IS NOT NULL").query(String.class).list());
        accounts.addAll(jdbc.sql("SELECT DISTINCT reconciliation_account FROM sup.supplier WHERE reconciliation_account IS NOT NULL").query(String.class).list());
        var ledger = new HashMap<String, BigDecimal>(); // supplierCode|account -> credit balance
        var unassignedLedger = new HashMap<String, BigDecimal>();
        var names = new HashMap<String, String>();
        if (!accounts.isEmpty()) {
            jdbc.sql("""
                    SELECT l.subledger_ref, a.code, MIN(a.name), SUM(l.credit - l.debit)
                    FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id JOIN acct.v_account a ON a.id = l.account_id
                    WHERE j.status IN ('POSTED', 'REVERSED') AND j.posting_date <= :d AND a.code IN (:accounts)
                      AND (:fund IS NULL OR l.fund_code = :fund) AND (l.subledger_type = 'SUPPLIER' OR l.subledger_type IS NULL)
                    GROUP BY l.subledger_ref, a.code""").param("d", date).param("accounts", accounts).param("fund", fundParam)
                    .query((rs, n) -> {
                        names.put(rs.getString(2), rs.getString(3));
                        if (rs.getString(1) == null) {
                            unassignedLedger.merge(rs.getString(2), rs.getBigDecimal(4), BigDecimal::add);
                        } else {
                            ledger.merge(rs.getString(1) + "|" + rs.getString(2), rs.getBigDecimal(4), BigDecimal::add);
                        }
                        return Boolean.TRUE;
                    }).list();
        }
        var byId = new HashMap<Long, Supplier>();
        var byCode = new HashMap<String, Supplier>();
        repository.findAll().forEach(s -> {
            byId.put(s.getId(), s);
            byCode.put(s.getCode(), s);
        });
        var keyed = new HashMap<String, BigDecimal[]>(); // code|account -> [records, ledger]
        records.forEach((k, v) -> {
            var s = byId.get(Long.parseLong(k.substring(0, k.indexOf('|'))));
            keyed.computeIfAbsent(s.getCode() + k.substring(k.indexOf('|')), x -> new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO})[0] = v;
        });
        ledger.forEach((k, v) -> keyed.computeIfAbsent(k, x -> new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO})[1] = v);
        var groupsNow = suppliers.groupsNow();
        var lines = new ArrayList<ReconLine>();
        keyed.forEach((k, v) -> {
            if (v[0].signum() == 0 && v[1].signum() == 0) {
                return;
            }
            var code = k.substring(0, k.indexOf('|'));
            var account = k.substring(k.indexOf('|') + 1);
            var s = byCode.get(code);
            var name = s == null ? "(no such supplier)" : suppliers.visible(s, groupsNow) ? s.getName() : "(confidential payee)";
            lines.add(new ReconLine(code, name, account, names.getOrDefault(account, ""), r(v[0]), r(v[1]), r(v[0].subtract(v[1]))));
        });
        lines.sort(Comparator.comparing(ReconLine::accountCode).thenComparing(ReconLine::supplierName));
        var unassigned = new ArrayList<ReconLine>();
        unassignedLedger.forEach((a, v) -> {
            if (v.signum() != 0) {
                unassigned.add(new ReconLine(null, "Not posted to a supplier", a, names.getOrDefault(a, ""), BigDecimal.ZERO.setScale(2), r(v),
                        r(v.negate())));
            }
        });
        unassigned.sort(Comparator.comparing(ReconLine::accountCode));
        var rec = lines.stream().map(ReconLine::records).reduce(BigDecimal.ZERO, BigDecimal::add);
        var led = lines.stream().map(ReconLine::ledger).reduce(BigDecimal.ZERO, BigDecimal::add)
                .add(unassigned.stream().map(ReconLine::ledger).reduce(BigDecimal.ZERO, BigDecimal::add));
        return new Reconciliation(date, lines, unassigned, r(rec), r(led), r(rec.subtract(led)), rec.compareTo(led) == 0);
    }

    private static BigDecimal r(BigDecimal v) {
        return (v == null ? BigDecimal.ZERO : v).setScale(2, RoundingMode.HALF_UP);
    }

    private static String low(String uuid) {
        return uuid == null ? "" : uuid.toLowerCase(java.util.Locale.ROOT);
    }
}

@RestController
@RequestMapping("/api/v1/suppliers")
class SupplierScheduleController {

    private final SupplierSchedule schedule;

    SupplierScheduleController(SupplierSchedule schedule) {
        this.schedule = schedule;
    }

    /** TOR 12.10: monthly and year-to-date totals, purchase history, balance, open items with aging and payment history. */
    @GetMapping("/{code}/schedule")
    public SupplierSchedule.Schedule schedule(@PathVariable String code, @RequestParam(required = false) Integer year,
            @RequestParam(required = false) LocalDate asOf) {
        return schedule.schedule(code, year, asOf);
    }

    /** TOR 12.9: the supplier subledger against the general ledger control accounts, as of a date. */
    @GetMapping("/reconciliation")
    public SupplierSchedule.Reconciliation reconciliation(@RequestParam(required = false) LocalDate asOf,
            @RequestParam(required = false) String fund) {
        return schedule.reconcile(asOf, fund);
    }
}
