package ph.gov.pcso.fas.checkmanagement.internal;

import java.util.List;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ValidationTarget;

/** The fields of a check that user-defined validation rules may test (TOR 1.11, 1.12). */
@Component
class CheckValidationTarget implements ValidationTarget {

    static final String CODE = "CHECK";

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public String name() {
        return "Checks";
    }

    @Override
    public String appliedWhen() {
        return "when the check is prepared for a voucher";
    }

    @Override
    public List<Field> fields() {
        return List.of(
                Field.text("bankAccount", "Bank account code"),
                Field.text("fund", "Fund"),
                Field.text("officeCode", "Office code of the bank account"),
                Field.text("dvNo", "Voucher number"),
                Field.text("payee", "Payee"),
                Field.text("supplierCode", "Payee code"),
                Field.date("checkDate", "Check date"),
                Field.amount("amount", "Amount of the voucher"));
    }
}
