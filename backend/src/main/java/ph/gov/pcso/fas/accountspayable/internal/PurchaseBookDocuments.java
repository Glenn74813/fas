package ph.gov.pcso.fas.accountspayable.internal;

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
import ph.gov.pcso.fas.suppliers.SupplierDirectory;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;

/**
 * The Purchase Journal as a book of accounts (RR 9-2009; RMC 5-2021 Annex B item 3.d), from the supplier invoices
 * approved for payment: date, supplier TIN, name and address, description, invoice number, amount, discount, input VAT
 * and net purchases. Input VAT is the VAT included in invoices of VAT-registered suppliers at the approved rate
 * ({@code ap.input-vat-rate}); without an approved rate it is left blank.
 */
@Component
class PurchaseBookDocuments extends ReportDocuments {

    static final String VAT_RATE_KEY = "ap.input-vat-rate";
    private static final Set<String> BOOKED = Set.of("APPROVED", "VOUCHERED", "PAID");

    private final InvoiceMatchService invoices;
    private final SupplierDirectory suppliers;
    private final ConfigLookup config;
    private final BusinessClock clock;

    PurchaseBookDocuments(InvoiceMatchService invoices, SupplierDirectory suppliers, ConfigLookup config, BusinessClock clock) {
        this.invoices = invoices;
        this.suppliers = suppliers;
        this.config = config;
        this.clock = clock;
    }

    @Override
    protected LocalDate today() {
        return clock.today();
    }

    @Override
    protected List<Report> reports() {
        return List.of(new Report("BOOK_PURCHASE_JOURNAL", "Purchase Journal (book of accounts)", "a period, from:to (e.g. 2026-01-01:2026-11-10)",
                List.of("periodLabel", "rows[date, supplierTin, supplierName, supplierAddress, description, reference, amount, discount, inputVat, netPurchases]",
                        "count", "total.amount", "total.discount", "total.inputVat", "total.netPurchases", "vatNote", "copyLabel", "printedBy", "printedAt"),
                this::purchaseJournal));
    }

    private Map<String, Object> purchaseJournal(Request r) {
        var p = r.period();
        var rate = config.effective(VAT_RATE_KEY, p[1]).map(v -> new BigDecimal(v.value().trim())).orElse(null);
        var list = invoices.list(null).stream().filter(i -> BOOKED.contains(i.status()) && i.invoiceDate() != null && !i.invoiceDate().isBefore(p[0])
                && !i.invoiceDate().isAfter(p[1])).sorted(Comparator.comparing(InvoiceMatchService.InvoiceView::invoiceDate)
                        .thenComparing(InvoiceMatchService.InvoiceView::invoiceNo)).toList();
        var rows = new ArrayList<Map<String, Object>>();
        BigDecimal amount = BigDecimal.ZERO, discount = BigDecimal.ZERO, vat = BigDecimal.ZERO, net = BigDecimal.ZERO;
        for (var i : list) {
            var s = suppliers.findByCode(i.supplierCode()).orElse(null);
            var gross = i.statedTotal() != null ? i.statedTotal() : i.totalAmount();
            var disc = sum(i.lines().stream().map(InvoiceMatchService.LineView::discount).toList());
            var base = gross.subtract(disc);
            var input = rate != null && s != null && "VAT".equals(s.vatStatus())
                    ? base.multiply(rate).divide(BigDecimal.ONE.add(rate), 2, RoundingMode.HALF_UP) : BigDecimal.ZERO;
            rows.add(row("date", date(i.invoiceDate()), "supplierTin", s == null ? "" : text(s.tin()), "supplierName", i.supplierName(), "supplierAddress",
                    s == null ? "" : text(s.address()), "description", "PO " + text(i.poNo()) + (i.remarks() == null ? "" : " · " + i.remarks()), "reference",
                    i.invoiceNo(), "amount", amount(gross), "discount", amountOrBlank(disc), "inputVat", amountOrBlank(input), "netPurchases",
                    amount(base.subtract(input))));
            amount = amount.add(gross);
            discount = discount.add(disc);
            vat = vat.add(input);
            net = net.add(base.subtract(input));
        }
        var m = new HashMap<String, Object>();
        m.put("periodLabel", periodLabel(p));
        m.put("rows", rows);
        m.put("count", String.valueOf(rows.size()));
        m.put("total", Map.of("amount", amount(amount), "discount", amount(discount), "inputVat", amount(vat), "netPurchases", amount(net)));
        m.put("vatNote", rate == null ? "Input VAT is blank: no input VAT rate is approved yet (setting " + VAT_RATE_KEY + ")."
                : "Input VAT is the VAT included in invoices of VAT-registered suppliers at " + rate.multiply(BigDecimal.valueOf(100)).stripTrailingZeros()
                        .toPlainString() + "%.");
        return m;
    }
}
