package ph.gov.pcso.fas.accountspayable.internal;

import java.util.List;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.reporting.AdHocDataset;

/**
 * Disbursement vouchers for the AP ad hoc report builder (TOR 13.8(5)). Approval and payment dates are Manila days
 * (the timestamps are kept in UTC; Manila is UTC+8 all year).
 */
@Component
class VoucherDataset implements AdHocDataset {

    @Override
    public String code() {
        return "AP_VOUCHERS";
    }

    @Override
    public String name() {
        return "Accounts payable: disbursement vouchers";
    }

    @Override
    public String description() {
        return "One disbursement voucher: its payee, fund, office, amounts, status and dates.";
    }

    @Override
    public String readPermission() {
        return VoucherService.READ;
    }

    @Override
    public String from() {
        return """
                ap.disbursement_voucher d
                JOIN sup.v_supplier s ON s.id = d.supplier_id
                JOIN org.v_unit u ON u.id = d.org_unit_id""";
    }

    @Override
    public String where() {
        return null;
    }

    @Override
    public String periodField() {
        return "dvDate";
    }

    @Override
    public List<Field> fields() {
        var out = new java.util.ArrayList<Field>(List.of(
                Field.date("dvDate", "DV date", "d.dv_date"),
                Field.text("dvNo", "DV number", "d.dv_no"),
                Field.choice("status", "Status", "d.status", List.of("DRAFT", "PENDING_APPROVAL", "APPROVED", "PAID", "CANCEL_PENDING", "CANCELLED", "REJECTED")),
                Field.text("fund", "Fund", "d.fund_code"),
                Field.text("officeCode", "Office code", "u.code"),
                Field.text("officeName", "Office", "u.name"),
                Field.text("supplierCode", "Supplier code", "s.code"),
                Field.text("supplierName", "Supplier", "s.name"),
                Field.text("supplierTin", "Supplier TIN", "s.tin"),
                Field.text("payee", "Payee", "d.payee_name"),
                Field.text("particulars", "Particulars", "d.particulars"),
                Field.choice("paymentMethod", "Payment method", "d.payment_method", List.of("CHECK", "CASH")),
                Field.text("payableAccount", "Payable account", "d.payable_account"),
                Field.date("approvedDate", "Approval date", "CAST(DATEADD(HOUR, 8, d.approved_at) AS DATE)"),
                Field.date("paidDate", "Payment date", "CAST(DATEADD(HOUR, 8, d.paid_at) AS DATE)"),
                Field.amount("gross", "Gross amount", "d.gross_amount"),
                Field.amount("tax", "Tax withheld", "d.tax_amount"),
                Field.amount("penalty", "Penalty", "d.penalty_amount"),
                Field.amount("net", "Net amount", "d.net_amount")));
        out.addAll(AdHocDataset.dimensionFields("u"));
        return out;
    }

    @Override
    public List<String> defaultFields() {
        return List.of("dvDate", "dvNo", "supplierName", "fund", "status", "gross", "tax", "net");
    }
}
