package ph.gov.pcso.fas.cashmanagement.internal;

import java.util.List;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.reporting.AdHocDataset;

/** One official receipt issued by a cashier: payor, amount paid in cash and by check, deposit, for the ad hoc report builder and COA's computer-assisted audit (data extraction). */
@Component
class CollectionDataset implements AdHocDataset {

    @Override
    public String code() {
        return "COLLECTIONS";
    }

    @Override
    public String name() {
        return "Cash: official receipts";
    }

    @Override
    public String description() {
        return "One official receipt issued by a cashier: payor, amount paid in cash and by check, deposit.";
    }

    @Override
    public String readPermission() {
        return "cash:report:read";
    }

    @Override
    public String from() {
        return """
                cash.receipt r
                JOIN org.v_unit u ON u.id = r.org_unit_id
                LEFT JOIN iam.v_user c ON c.id = r.cashier_id
                LEFT JOIN cash.deposit d ON d.id = r.deposit_id
                LEFT JOIN (SELECT p.receipt_id, SUM(CASE WHEN p.method = 'CASH' THEN p.amount ELSE 0 END) AS cash,
                                  SUM(CASE WHEN p.method = 'CHECK' THEN p.amount ELSE 0 END) AS chk,
                                  SUM(CASE WHEN p.method = 'CARD' THEN p.amount ELSE 0 END) AS card,
                                  SUM(CASE WHEN p.method = 'BANK_TRANSFER' THEN p.amount ELSE 0 END) AS xfer
                           FROM cash.receipt_payment p GROUP BY p.receipt_id) pay ON pay.receipt_id = r.id""";
    }

    @Override
    public String where() {
        return "1 = 1";
    }

    @Override
    public String periodField() {
        return "receiptDate";
    }

    @Override
    public List<Field> fields() {
        var out = new java.util.ArrayList<Field>(List.of(
                Field.date("receiptDate", "Receipt date", "r.receipt_date"),
                Field.text("receiptNo", "Receipt number", "r.receipt_no"),
                Field.text("fund", "Fund", "r.fund_code"),
                Field.text("officeCode", "Office code", "u.code"),
                Field.text("payor", "Payor", "r.payor_name"),
                Field.text("payorTin", "Payor TIN", "r.payor_tin"),
                Field.amount("amount", "Amount", "r.total_amount"),
                Field.amount("cash", "Paid in cash", "ISNULL(pay.cash, 0)"),
                Field.amount("check", "Paid by check", "ISNULL(pay.chk, 0)"),
                Field.amount("card", "Paid by card", "ISNULL(pay.card, 0)"),
                Field.amount("bankTransfer", "Paid by bank transfer", "ISNULL(pay.xfer, 0)"),
                Field.choice("status", "Status", "r.status", List.of("ISSUED", "CANCEL_PENDING", "CANCELLED", "DISHONORED")),
                Field.text("cashier", "Cashier", "c.display_name"),
                Field.text("issuedAt", "Issued at (Manila time)", "CONVERT(NVARCHAR(19), DATEADD(HOUR, 8, r.issued_at), 120)"),
                Field.text("depositNo", "Deposit slip", "d.deposit_no"),
                Field.date("depositDate", "Deposit date", "d.deposit_date")));
        out.addAll(AdHocDataset.dimensionFields("u"));
        return out;
    }

    @Override
    public List<String> defaultFields() {
        return List.of("receiptDate", "receiptNo", "payor", "amount", "status", "depositNo");
    }
}
