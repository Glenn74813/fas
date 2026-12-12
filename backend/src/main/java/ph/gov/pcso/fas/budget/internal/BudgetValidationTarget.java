package ph.gov.pcso.fas.budget.internal;

import java.util.List;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ValidationTarget;

/** The fields of a budget line (upload, proposal or amendment) that user-defined validation rules may test (TOR 1.11, 1.12). */
@Component
class BudgetValidationTarget implements ValidationTarget {

    static final String CODE = "BUDGET_LINE";

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public String name() {
        return "Budget lines";
    }

    @Override
    public String appliedWhen() {
        return "when the approved budget is uploaded, a budget proposal is saved and an amendment is requested";
    }

    @Override
    public List<Field> fields() {
        return List.of(
                Field.amount("yearNo", "Fiscal year"),
                Field.text("kind", "Kind (EXPENSE or REVENUE)"),
                Field.text("source", "Source (UPLOAD, PROPOSAL or AMENDMENT)"),
                Field.text("fund", "Fund"),
                Field.text("officeCode", "Office code"),
                Field.text("accountCode", "Account code"),
                Field.amount("amount", "Amount"));
    }
}
