package ph.gov.pcso.fas.accounting.internal;

import java.util.List;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ValidationTarget;

/** The fields of a manual journal that user-defined validation rules may test (TOR 1.12). */
@Component
class JournalValidationTarget implements ValidationTarget {

    static final String CODE = "JOURNAL";

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public String name() {
        return "Manual journal entries";
    }

    @Override
    public String appliedWhen() {
        return "while the journal is prepared, and when it is submitted";
    }

    @Override
    public List<Field> fields() {
        return List.of(
                Field.text("description", "Description"),
                Field.date("documentDate", "Document date"),
                Field.date("postingDate", "Posting date"),
                Field.amount("totalDebit", "Total debit"),
                Field.text("accountCode", "Account code").onLines(),
                Field.text("fund", "Fund").onLines(),
                Field.text("officeCode", "Office code").onLines(),
                Field.text("particulars", "Line particulars").onLines(),
                Field.amount("debit", "Debit").onLines(),
                Field.amount("credit", "Credit").onLines(),
                Field.text("subledgerType", "Subsidiary ledger").onLines(),
                Field.text("subledgerRef", "Subsidiary ledger reference").onLines());
    }
}
