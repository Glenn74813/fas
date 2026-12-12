package ph.gov.pcso.fas.accounting.internal;

import java.util.List;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ValidationTarget;

/**
 * The fields of a manual journal that user-defined validation rules may test (TOR 1.12, 2.1.11, 2.1.12): the same rules
 * apply to journals keyed on the screen, uploaded and received through the journal API ({@link JournalRuleSubjects}).
 */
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
        return "while the journal is prepared, when it is submitted, and to every journal of an upload or of the journal API";
    }

    @Override
    public List<Field> fields() {
        return List.of(
                Field.text("description", "Description"),
                Field.date("documentDate", "Document date"),
                Field.date("postingDate", "Posting date"),
                Field.amount("totalDebit", "Total debit"),
                Field.text("adjustment", "Adjustment period (Yes or No)"),
                Field.text("entryKind", "Entry kind (Regular, Adjusting or Closing)"),
                Field.text("tag", "Tag (Prior-period error, Change in accounting policy, Change in estimate or COA audit adjustment)"),
                Field.date("autoReverseOn", "Auto-reversal date"),
                Field.amount("attachments", "Number of supporting documents"),
                Field.text("accountCode", "Account code").onLines(),
                Field.text("accountType", "Account type (Asset, Liability, Equity, Income or Expense)").onLines(),
                Field.text("accountGroup", "Account group (parent account code)").onLines(),
                Field.text("currency", "Currency").onLines(),
                Field.text("fund", "Fund").onLines(),
                Field.text("officeCode", "Office code").onLines(),
                Field.text("sector", "Sector (reporting dimension)").onLines(),
                Field.text("department", "Department (reporting dimension)").onLines(),
                Field.text("division", "Division (reporting dimension)").onLines(),
                Field.text("area", "Area (reporting dimension)").onLines(),
                Field.text("region", "Region (reporting dimension)").onLines(),
                Field.text("branch", "Branch (reporting dimension)").onLines(),
                Field.text("particulars", "Line particulars").onLines(),
                Field.amount("debit", "Debit").onLines(),
                Field.amount("credit", "Credit").onLines(),
                Field.text("subledgerType", "Subsidiary ledger").onLines(),
                Field.text("subledgerRef", "Subsidiary ledger reference").onLines());
    }
}
