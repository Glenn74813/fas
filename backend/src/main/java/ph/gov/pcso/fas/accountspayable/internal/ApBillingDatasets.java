package ph.gov.pcso.fas.accountspayable.internal;

import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.reporting.AdHocDataset;

/**
 * Supplier billings paid by disbursement vouchers, for the AP ad hoc report builder (TOR 13.8(5), 13.10, 13.12): one
 * billing (invoice number, date, amount, when PCSO received it) with its voucher, payee, fund, BURS number and status.
 */
@Component
class ApBillingDataset implements AdHocDataset {

    @Override
    public String code() {
        return "AP_BILLINGS";
    }

    @Override
    public String name() {
        return "Accounts payable: supplier billings on vouchers";
    }

    @Override
    public String description() {
        return "One supplier billing paid by a disbursement voucher: invoice number, date and amount, when PCSO received it, and its voucher.";
    }

    @Override
    public String readPermission() {
        return VoucherService.READ;
    }

    @Override
    public String from() {
        return """
                ap.dv_billing b
                JOIN ap.disbursement_voucher d ON d.id = b.dv_id
                JOIN sup.v_supplier s ON s.id = d.supplier_id
                JOIN org.v_unit u ON u.id = d.org_unit_id
                LEFT JOIN ap.dv_funding f ON f.dv_id = d.id""";
    }

    @Override
    public String where() {
        return null;
    }

    @Override
    public String periodField() {
        return "invoiceDate";
    }

    @Override
    public List<Field> fields() {
        var out = new ArrayList<Field>(List.of(
                Field.date("invoiceDate", "Invoice date", "b.invoice_date"),
                Field.text("invoiceNo", "Invoice number", "b.invoice_no"),
                Field.date("receivedDate", "Date received", "COALESCE(b.received_date, CAST(DATEADD(HOUR, 8, d.prepared_at) AS DATE))"),
                Field.text("billingDescription", "Billing description", "b.description"),
                Field.amount("billingAmount", "Billing amount", "b.amount"),
                Field.date("dvDate", "DV date", "d.dv_date"),
                Field.text("dvNo", "DV number", "d.dv_no"),
                Field.choice("status", "Voucher status", "d.status", List.of("DRAFT", "PENDING_APPROVAL", "APPROVED", "PAID", "CANCEL_PENDING", "CANCELLED",
                        "REJECTED")),
                Field.text("fund", "Fund", "d.fund_code"),
                Field.text("obligationNo", "BURS number", "f.obligation_no"),
                Field.text("fundingSource", "Funding source", "f.funding_source"),
                Field.text("officeCode", "Office code", "u.code"),
                Field.text("officeName", "Office", "u.name"),
                Field.text("supplierCode", "Supplier code", "s.code"),
                Field.text("supplierName", "Supplier", "s.name"),
                Field.date("paidDate", "Payment date", "CAST(DATEADD(HOUR, 8, d.paid_at) AS DATE)")));
        out.addAll(AdHocDataset.dimensionFields("u"));
        return out;
    }

    @Override
    public List<String> defaultFields() {
        return List.of("invoiceDate", "invoiceNo", "supplierName", "billingAmount", "receivedDate", "dvNo", "status");
    }
}

/**
 * Supplier invoices entered against purchase orders, for the AP ad hoc report builder (TOR 13.8(5), 13.3): match result,
 * status, amounts and the late-delivery penalty approved on each.
 */
@Component
class ApInvoiceDataset implements AdHocDataset {

    @Override
    public String code() {
        return "AP_INVOICES";
    }

    @Override
    public String name() {
        return "Accounts payable: supplier invoices (three-way match)";
    }

    @Override
    public String description() {
        return "One supplier invoice against a purchase order: when it was received, its match result, status, amounts and any penalty.";
    }

    @Override
    public String readPermission() {
        return VoucherService.READ;
    }

    @Override
    public String from() {
        return """
                ap.supplier_invoice i
                JOIN sup.v_supplier s ON s.id = i.supplier_id
                JOIN org.v_unit u ON u.id = i.org_unit_id
                LEFT JOIN ap.delivery_penalty p ON p.invoice_id = i.id AND p.status = 'APPROVED'""";
    }

    @Override
    public String where() {
        return null;
    }

    @Override
    public String periodField() {
        return "receivedDate";
    }

    @Override
    public List<Field> fields() {
        var out = new ArrayList<Field>(List.of(
                Field.date("receivedDate", "Date received", "i.received_date"),
                Field.date("invoiceDate", "Invoice date", "i.invoice_date"),
                Field.text("invoiceNo", "Invoice number", "i.invoice_no"),
                Field.text("poNo", "PO number", "i.po_no"),
                Field.choice("status", "Status", "i.status", List.of("DRAFT", "PENDING_APPROVAL", "APPROVED", "VOUCHERED", "PAID", "REJECTED", "CANCELLED")),
                Field.choice("matchStatus", "Match result", "i.match_status", List.of("MATCHED", "EXCEPTION")),
                Field.text("fund", "Fund", "i.fund_code"),
                Field.text("officeCode", "Office code", "u.code"),
                Field.text("officeName", "Office", "u.name"),
                Field.text("supplierCode", "Supplier code", "s.code"),
                Field.text("supplierName", "Supplier", "s.name"),
                Field.amount("statedTotal", "Billed amount", "i.stated_total"),
                Field.amount("matchedTotal", "Matched amount", "i.total_amount"),
                Field.amount("penalty", "Penalty approved", "p.final_amount")));
        out.addAll(AdHocDataset.dimensionFields("u"));
        return out;
    }

    @Override
    public List<String> defaultFields() {
        return List.of("receivedDate", "invoiceNo", "poNo", "supplierName", "matchStatus", "status", "statedTotal");
    }
}
