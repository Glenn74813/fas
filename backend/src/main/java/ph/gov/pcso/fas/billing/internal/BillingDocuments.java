package ph.gov.pcso.fas.billing.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.documents.ReportDocuments;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Billing's BIR documents, printed through PCSO's approved templates:
 * <ul>
 * <li>the e-invoice or e-receipt with the fields BIR requires on a system-generated invoice (RMC 5-2021 Annex B item 1;
 * RR 7-2024): seller and buyer, items, VATable, VAT-exempt and zero-rated sales, VAT, and the Acknowledgment
 * Certificate, its date and the series range at the bottom (from the {@code bir.*} settings);</li>
 * <li>the credit or debit note, a supplementary document "not valid for claim of input tax" (item 1.p.iv, 12);</li>
 * <li>the Sales Journal as a book of accounts (item 3.c): the bills issued in a period with the customer's TIN, name and
 * address, less the credit notes approved in it.</li>
 * </ul>
 * A tax line with no tax code is VAT-exempt; one at a zero rate is zero-rated; any other is VATable.
 */
@Component
class BillingDocuments extends ReportDocuments {

    private static final Set<String> ISSUED = Set.of("FINALIZED", "SENT", "PARTIALLY_PAID", "PAID", "CANCEL_PENDING");

    private final PaymentService payments;
    private final BillService bills;
    private final BillingStatementRepository statements;
    private final AdjustmentNoteService notes;
    private final BillSettings settings;
    private final BusinessClock clock;
    private final BillingStatements accounts;

    BillingDocuments(PaymentService payments, BillService bills, BillingStatementRepository statements, AdjustmentNoteService notes, BillSettings settings,
            BusinessClock clock, BillingStatements accounts) {
        this.accounts = accounts;
        this.payments = payments;
        this.bills = bills;
        this.statements = statements;
        this.notes = notes;
        this.settings = settings;
        this.clock = clock;
    }

    @Override
    protected LocalDate today() {
        return clock.today();
    }

    @Override
    protected List<Report> reports() {
        return List.of(
                new Report("CUSTOMER_CONFIRMATION", "Customer confirmation letter (balance confirmation)", "the customer's ID; asOf= the confirmation date",
                        List.of("letterDate", "asOf", "customerNo", "customerName", "address", "tin", "balance", "items[billNo, date, dueDate, particulars, amount]",
                                "hasItems", "preparedBy"),
                        this::confirmation),
                new Report("BIR_INVOICE", "Invoice (e-invoice or e-receipt, BIR format)", "the e-document's ID",
                        List.of("title", "docNo", "date", "sellerName", "sellerAddress", "sellerTin", "buyerName", "buyerAddress", "buyerTin", "status", "isVoided",
                                "lines[quantity, description, unitPrice, amount]", "vatableSales", "vatAmount", "vatExemptSales", "zeroRatedSales", "total",
                                "billNos", "method", "referenceNo", "copyLabel", "printedBy", "printedAt"),
                        this::invoice),
                new Report("BILL_ADJUSTMENT_NOTE", "Credit or debit note (BIR supplementary document)", "the note's ID",
                        List.of("title", "noteNo", "date", "billNo", "debitBillNo", "sellerName", "sellerAddress", "sellerTin", "buyerName", "buyerAddress",
                                "buyerTin", "reason", "netAmount", "taxAmount", "total", "status", "copyLabel", "printedBy", "printedAt"),
                        this::note),
                new Report("BOOK_SALES_JOURNAL", "Sales Journal (book of accounts)", "a period, from:to (e.g. 2026-01-01:2026-11-10)",
                        List.of("periodLabel", "rows[date, customerTin, customerName, customerAddress, description, reference, amount, discount, outputVat, netSales]",
                                "count", "total.amount", "total.discount", "total.outputVat", "total.netSales", "copyLabel", "printedBy", "printedAt"),
                        this::salesJournal));
    }

    private Map<String, Object> seller(LocalDate on, Map<String, Object> m) {
        var s = settings.seller(on).orElse(null);
        m.put("sellerName", s == null ? "" : text(s.name()));
        m.put("sellerAddress", s == null ? "" : text(s.address()));
        m.put("sellerTin", s == null ? "" : text(s.tin()) + (s.branchCode() == null || s.branchCode().isBlank() ? "" : " branch " + s.branchCode()));
        return m;
    }

    private Map<String, Object> invoice(Request r) {
        var d = payments.document(r.id("E-document"));
        var m = seller(d.issueDate(), new HashMap<>());
        m.put("title", "E_INVOICE".equals(d.kind()) ? "INVOICE" : "ACKNOWLEDGMENT RECEIPT");
        m.put("docNo", d.docNo());
        m.put("date", date(d.issueDate()));
        m.put("buyerName", text(d.customerName()));
        m.put("buyerAddress", text(d.customerAddress()));
        m.put("buyerTin", text(d.customerTin()));
        m.put("status", words(d.status()));
        m.put("isVoided", "VOIDED".equals(d.status()));
        var lines = new ArrayList<Map<String, Object>>();
        BigDecimal vatable = BigDecimal.ZERO, vat = BigDecimal.ZERO, exempt = BigDecimal.ZERO, zero = BigDecimal.ZERO;
        for (var a : d.lines()) {
            var bill = statements.findByBillNo(a.billNo()).orElse(null);
            var line = bill == null ? null : bill.getLines().stream().filter(l -> l.getLineNo() == a.lineNo()).findFirst().orElse(null);
            var full = line != null && a.amount().compareTo(line.getTotal()) == 0;
            lines.add(row("quantity", full ? qty(line.getQuantity()) : "", "description", a.description() + " (bill " + a.billNo() + ")", "unitPrice",
                    full ? amount(line.getUnitPrice()) : "", "amount", amount(a.amount())));
            var tax = line == null || line.getTotal().signum() == 0 ? BigDecimal.ZERO
                    : a.amount().multiply(line.getTaxAmount()).divide(line.getTotal(), 2, RoundingMode.HALF_UP);
            if (line == null || line.getTaxCode() == null) {
                exempt = exempt.add(a.amount());
            } else if (line.getTaxRate() == null || line.getTaxRate().signum() == 0) {
                zero = zero.add(a.amount());
            } else {
                vatable = vatable.add(a.amount().subtract(tax));
                vat = vat.add(tax);
            }
        }
        m.put("lines", padded(lines, 10));
        m.put("vatableSales", amountOrBlank(vatable));
        m.put("vatAmount", amountOrBlank(vat));
        m.put("vatExemptSales", amountOrBlank(exempt));
        m.put("zeroRatedSales", amountOrBlank(zero));
        m.put("total", amount(d.total()));
        m.put("billNos", String.join(", ", d.billNos()));
        m.put("method", text(d.method()));
        m.put("referenceNo", text(d.referenceNo()));
        return m;
    }

    private Map<String, Object> note(Request r) {
        var n = notes.get(r.id("Credit or debit note"));
        var m = seller(n.noteDate(), new HashMap<>());
        m.put("title", "CREDIT".equals(n.kind()) ? "CREDIT NOTE" : "DEBIT NOTE");
        m.put("noteNo", n.noteNo() == null ? "(numbered on approval — " + words(n.status()).toLowerCase(java.util.Locale.ROOT) + ")" : n.noteNo());
        m.put("date", date(n.noteDate()));
        m.put("billNo", text(n.billNo()));
        m.put("debitBillNo", text(n.debitBillNo()));
        m.put("buyerName", text(n.customerName()));
        m.put("buyerAddress", text(n.customerAddress()));
        m.put("buyerTin", text(n.customerTin()));
        m.put("reason", n.reason());
        m.put("netAmount", amount(n.netAmount()));
        m.put("taxAmount", amountOrBlank(n.taxAmount()));
        m.put("total", amount(n.total()));
        m.put("status", words(n.status()));
        return trail(m, List.of(AdjustmentNoteService.WORKFLOW), n.id(), n.noteNo());
    }

    private Map<String, Object> salesJournal(Request r) {
        var p = r.period();
        var rows = new ArrayList<Object[]>();
        for (var b : bills.list(null, null)) {
            if (b.billNo() == null || !ISSUED.contains(b.status()) || b.billDate().isBefore(p[0]) || b.billDate().isAfter(p[1])) {
                continue;
            }
            var gross = b.total().add(b.discountTotal() == null ? BigDecimal.ZERO : b.discountTotal());
            rows.add(new Object[] {b.billDate(), b.billNo(), row("date", date(b.billDate()), "customerTin", b.customerTin(), "customerName", b.customerName(),
                    "customerAddress", b.customerAddress(), "description", b.particulars(), "reference", b.billNo(), "amount", amount(gross), "discount",
                    amountOrBlank(b.discountTotal()), "outputVat", amountOrBlank(b.taxTotal()), "netSales", amount(b.netTotal())),
                    gross, b.discountTotal() == null ? BigDecimal.ZERO : b.discountTotal(), b.taxTotal(), b.netTotal()});
        }
        for (var n : notes.list()) {
            if (!"CREDIT".equals(n.kind()) || !"APPROVED".equals(n.status()) || n.noteDate().isBefore(p[0]) || n.noteDate().isAfter(p[1])) {
                continue;
            }
            rows.add(new Object[] {n.noteDate(), n.noteNo(), row("date", date(n.noteDate()), "customerTin", n.customerTin(), "customerName", n.customerName(),
                    "customerAddress", n.customerAddress(), "description", "Credit note on bill " + n.billNo() + ": " + n.reason(), "reference", n.noteNo(),
                    "amount", amount(n.total().negate()), "discount", "", "outputVat", amountOrBlank(n.taxAmount().negate()), "netSales",
                    amount(n.netAmount().negate())), n.total().negate(), BigDecimal.ZERO, n.taxAmount().negate(), n.netAmount().negate()});
        }
        rows.sort(Comparator.comparing((Object[] o) -> (LocalDate) o[0]).thenComparing(o -> (String) o[1]));
        BigDecimal amount = BigDecimal.ZERO, discount = BigDecimal.ZERO, vat = BigDecimal.ZERO, net = BigDecimal.ZERO;
        var out = new ArrayList<Map<String, Object>>();
        for (var o : rows) {
            @SuppressWarnings("unchecked")
            var line = (Map<String, Object>) o[2];
            out.add(line);
            amount = amount.add((BigDecimal) o[3]);
            discount = discount.add((BigDecimal) o[4]);
            vat = vat.add((BigDecimal) o[5]);
            net = net.add((BigDecimal) o[6]);
        }
        var m = new HashMap<String, Object>();
        m.put("periodLabel", periodLabel(p));
        m.put("rows", out);
        m.put("count", String.valueOf(out.size()));
        m.put("total", Map.of("amount", amount(amount), "discount", amount(discount), "outputVat", amount(vat), "netSales", amount(net)));
        return m;
    }

    /**
     * A letter asking a customer to confirm its balance to the COA auditor (Financial Audit Manual: confirmation of
     * receivables): the open bills as of a date, and a reply slip.
     */
    private Map<String, Object> confirmation(Request r) {
        var asOf = r.param("asOf") == null ? clock.today() : LocalDate.parse(r.param("asOf"));
        var st = accounts.statements(new BillingStatements.StatementQuery(r.id("Customer"), null, null, null, false, null, asOf, false)).stream().findFirst()
                .orElseThrow(() -> new ph.gov.pcso.fas.shared.error.Errors.NotFound("Customer " + r.ref()));
        var m = new java.util.HashMap<String, Object>();
        m.put("letterDate", date(clock.today()));
        m.put("asOf", date(asOf));
        m.put("customerNo", st.customerNo());
        m.put("customerName", st.customerName());
        m.put("address", text(st.address()));
        m.put("tin", text(st.tin()));
        m.put("balance", amount(st.balance()));
        m.put("items", st.openBills().stream().map(b -> row("billNo", b.billNo(), "date", date(b.billDate()), "dueDate", date(b.dueDate()), "particulars",
                text(b.particulars()), "amount", amount(b.balance()))).toList());
        m.put("hasItems", !st.openBills().isEmpty());
        return m;
    }
}
