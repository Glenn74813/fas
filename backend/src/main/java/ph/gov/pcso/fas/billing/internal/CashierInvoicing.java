package ph.gov.pcso.fas.billing.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.billing.EInvoicing;
import ph.gov.pcso.fas.documents.DocumentFormat;

/**
 * Cashier receipts as e-invoices. The collected amount of each line includes its tax: a nature of collection listed in
 * {@code bill.cashier-tax-codes} carries that tax of {@code bill.tax-rates}; one not listed is VAT-exempt.
 */
@Service
class CashierInvoicing implements EInvoicing {

    static final String DOC_TYPE = "CASH_RCPT";

    private final EisService eis;
    private final EDeliveryService delivery;
    private final EisSubmissionRepository submissions;
    private final BillService billing;
    private final BillSettings settings;
    private final ObjectMapper json;

    CashierInvoicing(EisService eis, EDeliveryService delivery, EisSubmissionRepository submissions, BillService billing, BillSettings settings, ObjectMapper json) {
        this.eis = eis;
        this.delivery = delivery;
        this.submissions = submissions;
        this.billing = billing;
        this.settings = settings;
        this.json = json;
    }

    @Override
    @Transactional
    public void issued(CashierReceipt r) {
        var p = payload(r);
        eis.enqueue(DOC_TYPE, r.id(), r.number(), "ISSUE", p);
        delivery.register(DOC_TYPE, r.id(), r.number(), p, true);
    }

    Map<String, Object> payload(CashierReceipt r) {
        var codes = settings.cashierTaxCodes(r.date());
        var taxes = settings.taxes(r.date());
        var m = new LinkedHashMap<String, Object>();
        m.put("documentType", "CASH_RECEIPT");
        m.put("event", "ISSUE");
        m.put("documentNumber", r.number());
        m.put("documentDate", r.date().toString());
        m.put("seller", billing.seller(r.date()));
        var buyer = new LinkedHashMap<String, Object>();
        buyer.put("name", r.payorName());
        buyer.put("tin", r.payorTin());
        buyer.put("address", r.payorAddress());
        buyer.put("email", r.payorEmail());
        m.put("buyer", buyer);
        var lines = new ArrayList<Map<String, Object>>();
        BigDecimal total = BigDecimal.ZERO, taxTotal = BigDecimal.ZERO;
        for (var i : r.items()) {
            var tax = Optional.ofNullable(codes.get(i.nature())).flatMap(taxes::find).orElse(null);
            var amount = BillRules.cents(i.amount());
            var vat = tax == null || tax.rate().signum() == 0 ? BigDecimal.ZERO.setScale(2)
                    : amount.subtract(amount.divide(BigDecimal.ONE.add(tax.rate()), 2, RoundingMode.HALF_UP));
            var x = new LinkedHashMap<String, Object>();
            x.put("description", i.description() == null || i.description().isBlank() ? ph.gov.pcso.fas.documents.ReportDocuments.words(i.nature()) : i.description());
            x.put("nature", i.nature());
            x.put("netAmount", BillService.money(amount.subtract(vat)));
            x.put("taxCode", tax == null ? null : tax.code());
            x.put("taxRate", tax == null ? null : tax.rate().stripTrailingZeros().toPlainString());
            x.put("taxAmount", BillService.money(vat));
            x.put("total", BillService.money(amount));
            lines.add(x);
            total = total.add(amount);
            taxTotal = taxTotal.add(vat);
        }
        m.put("lines", lines);
        m.put("taxTotal", BillService.money(taxTotal));
        m.put("total", BillService.money(total));
        m.put("currency", "PHP");
        var pay = new LinkedHashMap<String, Object>();
        pay.put("method", r.paymentMethod());
        pay.put("reference", r.reference());
        pay.put("date", r.date().toString());
        m.put("payment", pay);
        return m;
    }

    @Override
    @Transactional
    @SuppressWarnings("unchecked")
    public void cancelled(UUID receiptId, String reason) {
        var issue = submissions.findByDocTypeAndDocPublicIdAndEvent(DOC_TYPE, receiptId, "ISSUE").orElse(null);
        if (issue == null) {
            return; // issued before receipts were e-invoices
        }
        Map<String, Object> p;
        try {
            p = new LinkedHashMap<>(json.readValue(issue.getPayload(), Map.class));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        p.put("event", "CANCEL");
        p.put("cancelReason", reason);
        eis.enqueue(DOC_TYPE, receiptId, issue.getDocNo(), "CANCEL", p);
        delivery.cancelled(DOC_TYPE, receiptId, reason);
    }

    @Override
    @Transactional
    public void send(UUID receiptId, String email) {
        delivery.send(DOC_TYPE, receiptId, email);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Online> online(UUID receiptId) {
        var d = delivery.entity(DOC_TYPE, receiptId).orElse(null);
        if (d == null) {
            return Optional.empty();
        }
        var s = submissions.findByDocTypeAndDocPublicIdAndEvent(DOC_TYPE, receiptId, "ISSUE").orElse(null);
        return Optional.of(new Online(delivery.url(d), d.getEmail(), d.getStatus().name(), d.getLastError(), d.getSentAt(), d.getViewCount(),
                s == null ? null : s.getStatus().name(), s == null ? null : s.getLastError(), s == null ? null : s.getEisUniqueIds()));
    }

    @Override
    @Transactional(readOnly = true)
    @SuppressWarnings("unchecked")
    public Map<String, Object> printFields(UUID receiptId, LocalDate date) {
        var m = new LinkedHashMap<String, Object>();
        var s = settings.seller(date).orElse(null);
        m.put("sellerName", s == null ? "" : text(s.name()));
        m.put("sellerAddress", s == null ? "" : text(s.address()));
        m.put("sellerTin", s == null ? "" : text(s.tin()) + (s.branchCode() == null || s.branchCode().isBlank() ? "" : " branch " + s.branchCode()));
        m.put("ptiNumber", s == null ? "" : text(s.ptiNumber()));
        var d = delivery.entity(DOC_TYPE, receiptId).orElse(null);
        var b = new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO};
        if (d != null) {
            try {
                b = EInvoiceView.breakdown(json.readValue(d.getContent(), Map.class));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }
        var names = List.of("vatableSales", "vatAmount", "vatExemptSales", "zeroRatedSales");
        for (int i = 0; i < 4; i++) {
            m.put(names.get(i), b[i].signum() == 0 ? "" : DocumentFormat.amount(b[i]));
        }
        m.put("viewUrl", d == null ? "" : delivery.url(d));
        m.put("qrImage", d == null ? "" : EDeliveryService.qrImage(delivery.url(d)));
        return m;
    }

    private static String text(String v) {
        return v == null ? "" : v;
    }
}
