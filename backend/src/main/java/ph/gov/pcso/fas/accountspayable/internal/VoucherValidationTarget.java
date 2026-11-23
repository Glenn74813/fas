package ph.gov.pcso.fas.accountspayable.internal;

import java.util.List;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ValidationTarget;

/** The fields of a disbursement voucher that user-defined validation rules may test (TOR 1.12). */
@Component
class VoucherValidationTarget implements ValidationTarget {

    static final String CODE = "AP_VOUCHER";

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public String name() {
        return "Disbursement vouchers";
    }

    @Override
    public String appliedWhen() {
        return "when the voucher is submitted for approval";
    }

    @Override
    public List<Field> fields() {
        return List.of(
                Field.text("fund", "Fund"),
                Field.text("officeCode", "Office code"),
                Field.text("supplierCode", "Payee code"),
                Field.text("payee", "Payee name"),
                Field.date("dvDate", "Voucher date"),
                Field.text("particulars", "Particulars"),
                Field.amount("grossAmount", "Gross amount"),
                Field.text("accountCode", "Account code").onLines(),
                Field.text("description", "Line description").onLines(),
                Field.amount("amount", "Line amount").onLines());
    }
}
