package ph.gov.pcso.fas.checkmanagement.internal;

import java.util.List;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.reporting.AdHocDataset;

/** One check written on a PCSO bank account: payee, amount, dates and status, for the ad hoc report builder and COA's computer-assisted audit (data extraction). */
@Component
class CheckDataset implements AdHocDataset {

    @Override
    public String code() {
        return "CHECKS";
    }

    @Override
    public String name() {
        return "Checks issued";
    }

    @Override
    public String description() {
        return "One check written on a PCSO bank account: payee, amount, dates and status.";
    }

    @Override
    public String readPermission() {
        return "chk:check:read";
    }

    @Override
    public String from() {
        return """
                chk.[check] c
                JOIN cash.bank_account b ON b.id = c.bank_account_id
                LEFT JOIN iam.v_user pu ON pu.id = c.prepared_by""";
    }

    @Override
    public String where() {
        return "1 = 1";
    }

    @Override
    public String periodField() {
        return "checkDate";
    }

    @Override
    public List<Field> fields() {
        return List.of(
                Field.date("checkDate", "Check date", "c.check_date"),
                Field.text("checkNo", "Check number", "c.check_no"),
                Field.text("bankAccount", "Bank account", "b.code"),
                Field.text("fund", "Fund", "b.fund_code"),
                Field.text("payee", "Payee", "c.payee_name"),
                Field.amount("amount", "Amount", "c.amount"),
                Field.choice("status", "Status", "c.status", List.of("PREPARED", "PARTLY_SIGNED", "AVAILABLE", "RELEASED", "CANCEL_PENDING", "CANCELLED", "STALE_PENDING", "STALE")),
                Field.text("preparedBy", "Prepared by", "pu.display_name"),
                Field.text("preparedAt", "Prepared at (UTC)", "CONVERT(NVARCHAR(19), c.prepared_at, 120)"),
                Field.text("releasedAt", "Released at (UTC)", "CONVERT(NVARCHAR(19), c.released_at, 120)"),
                Field.text("releasedTo", "Released to", "c.released_to"),
                Field.date("clearedOn", "Cleared by the bank", "c.cleared_on"));
    }

    @Override
    public List<String> defaultFields() {
        return List.of("checkDate", "checkNo", "bankAccount", "payee", "amount", "status");
    }
}
