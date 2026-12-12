package ph.gov.pcso.fas.accountspayable.internal;

import java.util.List;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ValidationTarget;

/** The fields of a request for payment that user-defined validation rules may test (TOR 1.11, 1.12). */
@Component
class PaymentRequestValidationTarget implements ValidationTarget {

    static final String CODE = "AP_PAYMENT_REQUEST";

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public String name() {
        return "Requests for payment";
    }

    @Override
    public String appliedWhen() {
        return "when the request is saved";
    }

    @Override
    public List<Field> fields() {
        return List.of(
                Field.text("fund", "Fund"),
                Field.text("officeCode", "Office code"),
                Field.text("supplierCode", "Payee code"),
                Field.text("payee", "Payee name"),
                Field.date("requestDate", "Request date"),
                Field.text("purpose", "Purpose"),
                Field.text("poNo", "Purchase order number"),
                Field.amount("totalAmount", "Total amount"),
                Field.text("accountCode", "Account code").onLines(),
                Field.text("description", "Line description").onLines(),
                Field.text("computation", "Computation").onLines(),
                Field.amount("amount", "Line amount").onLines());
    }
}
