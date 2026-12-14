package ph.gov.pcso.fas.accountspayable.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.OfficeFilter;

/**
 * Barcode capture for payables (TOR 11.10). A keyboard-wedge scanner types the code printed on a document and Enter;
 * the code is looked up as a voucher number, a supplier invoice number, a request for payment or a purchase order, and
 * the screen opens the document or fills the voucher's billing from it. Vouchers print their number as a Code 128
 * barcode ({@code barcodeImage} in the voucher's template), so a scanned voucher opens its record. Increment 150: the
 * cashier's receipt (invoice) and the check print theirs too, and the code is also looked up as a receipt number (for
 * users who see receipts) and a check number (for users who see checks).
 */
@Service
class ApScanService {

    static final String RECEIPT_READ = "cash:report:read";
    static final String RECEIPT_ISSUE = "cash:receipt:issue";
    static final String CHECK_READ = "chk:check:read";

    private final JdbcClient jdbc;
    private final AccessGuard access;

    ApScanService(JdbcClient jdbc, AccessGuard access) {
        this.jdbc = jdbc;
        this.access = access;
    }

    /**
     * A document the code identifies.
     *
     * @param kind VOUCHER, INVOICE, PAYMENT_REQUEST, PURCHASE_ORDER, RECEIPT or CHECK (supplier fields: the payor or payee)
     * @param link where the screen opens it
     */
    record Match(String kind, UUID id, String number, String label, UUID supplierId, String supplier, LocalDate date, BigDecimal amount, String status,
            String link) {
    }

    @Transactional(readOnly = true)
    public List<Match> scan(String code) {
        // each kind of document is found only in the offices the user may see it in (Inc 165)
        var dvScope = access.scopeOf(VoucherService.READ);
        var readScope = access.scopeOf(RECEIPT_READ);
        var issueScope = access.scopeOf(RECEIPT_ISSUE);
        var checkScope = access.scopeOf(CHECK_READ);
        var payables = !dvScope.isEmpty();
        var receipts = !readScope.isEmpty() || !issueScope.isEmpty();
        var checks = !checkScope.isEmpty();
        if (!payables && !receipts && !checks) {
            access.requireAny(VoucherService.READ);
        }
        var rf1 = OfficeFilter.of(readScope, "r.org_unit_id", "r.fund_code", "ra");
        var rf2 = OfficeFilter.of(issueScope, "r.org_unit_id", "r.fund_code", "rb");
        var kf = OfficeFilter.of(checkScope, "b.org_unit_id", "b.fund_code", "kb"); // a check is its bank account's office's
        var fdv = OfficeFilter.of(dvScope, "dv.org_unit_id", "dv.fund_code", "sc");
        var fi = OfficeFilter.of(dvScope, "i.org_unit_id", "i.fund_code", "sc");
        var fr = OfficeFilter.of(dvScope, "r.org_unit_id", "r.fund_code", "sc");
        var fp = OfficeFilter.of(dvScope, "p.org_unit_id", "p.fund_code", "sc");
        var c = code == null ? "" : code.trim();
        if (c.isEmpty() || c.length() > 100) {
            throw new Errors.RuleViolation("SCAN_EMPTY", "Scan or type the document's barcode");
        }
        var out = new ArrayList<Match>();
        if (receipts) {
            out.addAll(jdbc.sql("""
                    SELECT r.public_id, r.receipt_no, r.payor_name, r.receipt_date, r.total_amount, r.status
                    FROM cash.receipt r WHERE r.receipt_no = :c AND\s""" + "(" + rf1.sql() + " OR " + rf2.sql() + ")")
                    .params(rf1.params()).params(rf2.params()).param("c", c)
                    .query((rs, n) -> new Match("RECEIPT", rs.getObject(1, UUID.class), rs.getString(2), "Receipt " + rs.getString(2), null,
                            rs.getString(3), rs.getObject(4, LocalDate.class), rs.getBigDecimal(5), rs.getString(6),
                            "/cash?tab=receipts&date=" + rs.getObject(4, LocalDate.class))).list());
        }
        if (checks) {
            out.addAll(jdbc.sql("""
                    SELECT k.public_id, k.check_no, s.public_id, k.payee_name, k.check_date, k.amount, k.status, b.code
                    FROM chk.[check] k JOIN cash.bank_account b ON b.id = k.bank_account_id
                    JOIN ap.disbursement_voucher dv ON dv.id = k.dv_id JOIN sup.supplier s ON s.id = dv.supplier_id
                    WHERE k.check_no = :c AND\s""" + kf.sql()).params(kf.params()).param("c", c)
                    .query((rs, n) -> new Match("CHECK", rs.getObject(1, UUID.class), rs.getString(2), "Check " + rs.getString(2) + " (" + rs.getString(8) + ")",
                            rs.getObject(3, UUID.class), rs.getString(4), rs.getObject(5, LocalDate.class), rs.getBigDecimal(6), rs.getString(7),
                            "/checks?tab=life-cycle&check=" + rs.getObject(1, UUID.class))).list());
        }
        if (!payables) {
            if (out.isEmpty()) {
                throw new Errors.NotFound((receipts && checks ? "A receipt or check" : receipts ? "A receipt" : "A check") + " numbered " + c);
            }
            return out;
        }
        out.addAll(jdbc.sql("""
                SELECT dv.public_id, dv.dv_no, s.public_id, dv.payee_name, dv.dv_date, dv.gross_amount, dv.status
                FROM ap.disbursement_voucher dv JOIN sup.supplier s ON s.id = dv.supplier_id WHERE dv.dv_no = :c AND\s"""
                + fdv.sql())
                .params(fdv.params()).param("c", c)
                .query((rs, n) -> new Match("VOUCHER", rs.getObject(1, UUID.class), rs.getString(2), "Disbursement voucher " + rs.getString(2),
                        rs.getObject(3, UUID.class), rs.getString(4), rs.getObject(5, LocalDate.class), rs.getBigDecimal(6), rs.getString(7),
                        "/payables?id=" + rs.getObject(1, UUID.class))).list());
        out.addAll(jdbc.sql("""
                SELECT i.public_id, i.invoice_no, s.public_id, s.name, i.invoice_date, i.stated_total, i.status, i.po_no
                FROM ap.supplier_invoice i JOIN sup.supplier s ON s.id = i.supplier_id WHERE i.invoice_no = :c AND\s"""
                + fi.sql())
                .params(fi.params()).param("c", c)
                .query((rs, n) -> new Match("INVOICE", rs.getObject(1, UUID.class), rs.getString(2), "Supplier invoice " + rs.getString(2) + " (PO "
                        + rs.getString(8) + ")", rs.getObject(3, UUID.class), rs.getString(4), rs.getObject(5, LocalDate.class), rs.getBigDecimal(6),
                        rs.getString(7), "/payables?tab=invoices&invoice=" + rs.getObject(1, UUID.class))).list());
        out.addAll(jdbc.sql("""
                SELECT r.public_id, r.rfp_no, s.public_id, s.name, r.request_date, r.status
                FROM ap.payment_request r JOIN sup.supplier s ON s.id = r.supplier_id WHERE r.rfp_no = :c AND\s"""
                + fr.sql())
                .params(fr.params()).param("c", c)
                .query((rs, n) -> new Match("PAYMENT_REQUEST", rs.getObject(1, UUID.class), rs.getString(2), "Request for payment " + rs.getString(2),
                        rs.getObject(3, UUID.class), rs.getString(4), rs.getObject(5, LocalDate.class), null, rs.getString(6),
                        "/payment-requests?id=" + rs.getObject(1, UUID.class))).list());
        out.addAll(jdbc.sql("""
                SELECT p.public_id, p.po_no, s.public_id, s.name, p.po_date, p.status,
                       (SELECT TOP 1 i.public_id FROM ap.supplier_invoice i WHERE i.po_id = p.public_id ORDER BY i.id DESC)
                FROM procurement.purchase_order p JOIN sup.supplier s ON s.id = p.supplier_id WHERE p.po_no = :c AND\s"""
                + fp.sql())
                .params(fp.params()).param("c", c)
                .query((rs, n) -> {
                    var invoice = rs.getObject(7, UUID.class);
                    return new Match("PURCHASE_ORDER", rs.getObject(1, UUID.class), rs.getString(2), "Purchase order " + rs.getString(2)
                            + (invoice == null ? " (no invoice yet)" : ""), rs.getObject(3, UUID.class), rs.getString(4), rs.getObject(5, LocalDate.class), null,
                            rs.getString(6), invoice == null ? "/procurement?tab=orders" : "/payables?tab=invoices&invoice=" + invoice);
                }).list());
        if (out.isEmpty()) {
            throw new Errors.NotFound("A voucher, supplier invoice, request for payment, purchase order, receipt or check numbered " + c);
        }
        return out;
    }

    /** The text as a Code 128 barcode, a PNG data URI for printed documents and screens. */
    static String barcode(String text) {
        return ph.gov.pcso.fas.shared.reference.Barcodes.code128(text);
    }
}
