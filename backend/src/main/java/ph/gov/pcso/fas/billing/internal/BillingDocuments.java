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
 * Certificate, its date and the series range at the bottom (from the {@code bir.*} settings); and, as an electronic
 * invoice (RMC 98-2026), the Permit to Issue number and the QR code of the buyer's online copy;</li>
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
    private final EDeliveryService delivery;
    private final MasterService master;

    BillingDocuments(MasterService master, EDeliveryService delivery, PaymentService payments, BillService bills, BillingStatementRepository statements, AdjustmentNoteService notes, BillSettings settings,
            BusinessClock clock, BillingStatements accounts) {
        this.accounts = accounts;
        this.master = master;
        this.delivery = delivery;
        this.payments = payments;
        this.bills = bills;
        this.statements = statements;
        this.notes = notes;
        this.settings = settings;
        this.clock = clock;
    }

    /** Readers of the billing screens see the history of these documents (TOR 1.8); pseudo-types without a workflow show the audit trail. */
    @Override
    public Map<String, String> timelinePermissions() {
        return Map.of("BILL_NOTE", Bill.READ, "BILL_CANCEL", Bill.READ, "BILL_TEMPLATE", Bill.READ, "BILL_STATEMENT", Bill.READ);
    }

    @Override
    protected LocalDate today() {
        return clock.today();
    }

    @Override
    protected List<Report> reports() {
        return List.of(
                new Report("BILLING_STATEMENT", "Billing statement (the bill)", "the bill's ID",
                        List.of("title", "billNo", "billDate", "dueDate", "sellerName", "sellerAddress", "sellerTin", "customerNo", "customerName",
                                "customerAddress", "customerTin", "fund", "office", "particulars", "narrative", "hasNarrative", "collectionInstructions",
                                "hasCollectionInstructions", "lines[lineNo, description, quantity, unitPrice, discount, taxCode, taxAmount, amount]",
                                "netTotal", "discountTotal", "taxTotal", "total", "paid", "balance", "foreignCurrency", "status", "isCancelled",
                                "correctionNote", "penaltyNote", "isRevised", "revisionLabel", "revisions[revisionNo, date, by, reason]", "copyLabel",
                                "printedBy", "printedAt", "preparedBy", "preparedOn", "layoutTitle", "layoutHeader[text]", "layoutFooter[text]"),
                        this::bill),
                new Report("CUSTOMER_CONFIRMATION", "Customer confirmation letter (balance confirmation)", "the customer's ID; asOf= the confirmation date",
                        List.of("letterDate", "asOf", "customerNo", "customerName", "address", "tin", "balance", "items[billNo, date, dueDate, particulars, amount]",
                                "hasItems", "preparedBy"),
                        this::confirmation),
                new Report("BIR_INVOICE", "Invoice (e-invoice or e-receipt, BIR format)", "the e-document's ID",
                        List.of("title", "docNo", "date", "sellerName", "sellerAddress", "sellerTin", "buyerName", "buyerAddress", "buyerTin", "status", "isVoided", "isSupplementary",
                                "lines[quantity, description, unitPrice, amount]", "vatableSales", "vatAmount", "vatExemptSales", "zeroRatedSales", "total",
                                "billNos", "foreignCurrency", "method", "referenceNo", "ptiNumber", "viewUrl", "qrImage", "copyLabel", "printedBy", "printedAt",
                                "barcodeImage", "layoutTitle", "layoutVersion", "layoutHeader[text]", "layoutFooter[text]"),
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
        m.put("ptiNumber", s == null ? "" : text(s.ptiNumber()));
        return m;
    }

    private Map<String, Object> invoice(Request r) {
        var d = payments.document(r.id("E-document"));
        var m = seller(d.issueDate(), new HashMap<>());
        m.put("title", "E_INVOICE".equals(d.kind()) ? "INVOICE" : "ACKNOWLEDGMENT RECEIPT");
        m.put("docNo", d.docNo());
        m.put("barcodeImage", ph.gov.pcso.fas.shared.reference.Barcodes.code128(d.docNo())); // Code 128 of the invoice number (Increment 150)
        m.put("date", date(d.issueDate()));
        m.put("buyerName", text(d.customerName()));
        m.put("buyerAddress", text(d.customerAddress()));
        m.put("buyerTin", text(d.customerTin()));
        m.put("status", words(d.status()));
        m.put("isVoided", "VOIDED".equals(d.status()));
        // an e-receipt is a supplementary document (RR 7-2024): not valid for claim of input tax
        m.put("isSupplementary", !"E_INVOICE".equals(d.kind()));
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
        m.put("foreignCurrency", d.foreignNote() == null ? "" : d.foreignNote());
        m.put("method", words(d.method()));
        m.put("referenceNo", text(d.referenceNo()));
        // the buyer's online copy: its link, and the link as a QR code (RMC 98-2026)
        var online = delivery.entity(d.kind(), d.id());
        m.put("viewUrl", online.map(delivery::url).orElse(""));
        m.put("qrImage", online.map(x -> EDeliveryService.qrImage(delivery.url(x))).orElse(""));
        // TOR 1.22: the billing template version the document was issued with (kept on the document), and its date
        layout(d.templateId(), m);
        m.put(DOCUMENT_DATE, d.issueDate());
        return m;
    }

    /** The title, header and footer lines of the billing template version a document was issued with. */
    private void layout(java.util.UUID templateId, Map<String, Object> m) {
        var t = templateId == null ? null : master.template(templateId).orElse(null);
        m.put("layoutTitle", t == null ? "" : text(t.layout().title()));
        m.put("layoutVersion", t == null ? "" : String.valueOf(t.versionNo()));
        m.put("layoutHeader", t == null || t.layout().headerLines() == null ? List.of() : t.layout().headerLines().stream().map(x -> row("text", x)).toList());
        m.put("layoutFooter", t == null || t.layout().footerLines() == null ? List.of() : t.layout().footerLines().stream().map(x -> row("text", x)).toList());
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
        m.put(DOCUMENT_DATE, n.noteDate());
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
    /**
     * The bill as printed (TOR 16.4, 16.5): its lines and totals, the narrative with its paragraphs, the collection
     * instructions, and marks for a replacement ("corrects bill ..."), a cancelled bill, and a revised wording. The
     * printer numbers the copies (ORIGINAL, then REPRINT — COPY n); a draft prints as a draft copy.
     */
    private Map<String, Object> bill(Request r) {
        var b = bills.get(r.id("Bill"));
        var entity = bills.entity(b.id()).orElseThrow();
        var m = seller(b.billDate(), new HashMap<>());
        m.put("title", "BILLING STATEMENT");
        m.put("billNo", b.billNo() == null ? "(draft)" : b.billNo());
        m.put("billDate", date(b.billDate()));
        m.put("dueDate", date(b.dueDate()));
        m.put(ph.gov.pcso.fas.documents.DocumentDataSource.DOCUMENT_DATE, b.billDate());
        m.put("customerNo", text(b.customerNo()));
        m.put("customerName", text(b.customerName()));
        m.put("customerAddress", text(b.customerAddress()));
        m.put("customerTin", text(b.customerTin()));
        m.put("fund", text(b.fundCode()));
        m.put("office", text(b.orgUnitCode()));
        m.put("particulars", text(b.particulars()));
        m.put("narrative", text(b.narrative()));
        m.put("hasNarrative", b.narrative() != null && !b.narrative().isBlank());
        m.put("collectionInstructions", text(b.collectionInstructions()));
        m.put("hasCollectionInstructions", b.collectionInstructions() != null && !b.collectionInstructions().isBlank());
        m.put("lines", padded(b.lines().stream().map(l -> row("lineNo", l.lineNo(), "description", l.description()
                + ("SHIPPING".equals(l.kind()) ? " (shipping)" : "") + ("PRINCIPAL".equals(l.component()) ? "" : " (" + words(l.component()).toLowerCase(java.util.Locale.ROOT) + ")"),
                "quantity", qty(l.quantity()), "unitPrice", amount(l.unitPrice()), "discount", amountOrBlank(l.discount()), "taxCode", text(l.taxCode()),
                "taxAmount", amountOrBlank(l.taxAmount()), "amount", amount(l.total()))).toList(), 8));
        m.put("netTotal", amount(b.netTotal()));
        m.put("discountTotal", amountOrBlank(b.discountTotal()));
        m.put("taxTotal", amountOrBlank(b.taxTotal()));
        m.put("total", amount(b.total()));
        m.put("paid", amountOrBlank(b.paid()));
        m.put("balance", amount(b.balance()));
        m.put("foreignCurrency", BillService.foreignNote(entity));
        m.put("status", words(b.status()));
        m.put("isCancelled", "CANCELLED".equals(b.status()));
        var correction = new StringBuilder();
        if (b.replacesBillNo() != null) {
            var replaced = bills.entityById(entity.getReplacesBillId()).orElseThrow();
            correction.append("This bill corrects and replaces bill ").append(b.replacesBillNo()).append(", cancelled")
                    .append(replaced.getCancelReason() == null ? "" : ": " + replaced.getCancelReason()).append(".");
        }
        if ("CANCELLED".equals(b.status())) {
            var by = statements.findByReplacesBillId(entity.getId()).stream().filter(x -> x.getBillNo() != null).map(BillingStatement::getBillNo).findFirst();
            correction.append(correction.isEmpty() ? "" : " ").append("CANCELLED").append(b.cancelReason() == null ? "" : ": " + b.cancelReason())
                    .append(by.map(no -> ". Replaced by bill " + no + ".").orElse("."));
        }
        m.put("correctionNote", correction.toString());
        m.put("penaltyNote", b.penaltyOfBillNo() == null ? "" : "Penalty and charges on overdue bill " + b.penaltyOfBillNo() + ".");
        var revisions = b.billNo() == null ? List.<BillService.RevisionView>of() : bills.revisions(b.id());
        m.put("isRevised", !revisions.isEmpty());
        var last = revisions.isEmpty() ? null : revisions.getLast();
        m.put("revisionLabel", last == null ? "" : "REVISED COPY — REVISION " + last.revisionNo() + " OF "
                + date(java.time.LocalDate.ofInstant(last.revisedAt(), java.time.ZoneId.of("Asia/Manila"))));
        m.put("revisions", revisions.stream().map(v -> row("revisionNo", v.revisionNo(), "date",
                date(java.time.LocalDate.ofInstant(v.revisedAt(), java.time.ZoneId.of("Asia/Manila"))), "by", text(v.revisedBy()), "reason", text(v.reason())))
                .toList());
        // the layout's title, header and footer lines: the version the bill was issued with, or (a draft) the one in force
        MasterService.Layout layout = null;
        if (b.templateId() != null) {
            layout = master.template(b.templateId()).map(MasterService.TemplateView::layout).orElse(null);
        } else {
            try {
                layout = master.layoutOf(master.inUse(Template.Kind.BILL, b.billDate()));
            } catch (ph.gov.pcso.fas.shared.error.Errors.RuleViolation e) {
                // no approved bill layout yet: the document's own title
            }
        }
        m.put("layoutTitle", layout == null || layout.title() == null || layout.title().isBlank() ? "BILLING STATEMENT" : layout.title());
        m.put("layoutHeader", layout == null || layout.headerLines() == null ? List.of() : layout.headerLines().stream().map(t -> row("text", t)).toList());
        m.put("layoutFooter", layout == null || layout.footerLines() == null ? List.of() : layout.footerLines().stream().map(t -> row("text", t)).toList());
        if ("DRAFT".equals(b.status())) {
            m.put(ph.gov.pcso.fas.documents.DocumentDataSource.NOT_FINAL, "DRAFT — NOT FINALIZED");
        }
        return m;
    }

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
