package ph.gov.pcso.fas.accounting.internal;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.systemconfiguration.DataValidation;
import ph.gov.pcso.fas.systemconfiguration.ValidationTarget;

/**
 * The fields of a journal that another module posts from its document (a receipt, a voucher, a delivery ...) that
 * user-defined validation rules may test (TOR 1.11, 1.12). The rules are applied by the posting engine, so they cover
 * every journal created by the system; a broken rule refuses the posting (and the document with it) and names the rule.
 */
@Component
class ModuleJournalValidationTarget implements ValidationTarget {

    static final String CODE = "MODULE_JOURNAL";

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public String name() {
        return "Journals posted from other modules";
    }

    @Override
    public String appliedWhen() {
        return "when a module posts the journal of its document (the document is refused with it)";
    }

    @Override
    public List<Field> fields() {
        return List.of(
                Field.text("sourceType", "Source document type"),
                Field.text("sourceRef", "Source document number"),
                Field.text("event", "Event"),
                Field.text("description", "Description"),
                Field.date("documentDate", "Document date"),
                Field.date("postingDate", "Posting date"),
                Field.amount("totalDebit", "Total debit"),
                Field.text("adjustment", "Adjustment period (Yes or No)"),
                Field.text("entryKind", "Entry kind (Regular, Adjusting or Closing)"),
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

    /** The request as the rules see it; {@code officeCodes} gives each line's office code (in line order). */
    static DataValidation.Subject subject(PostingApi.PostingRequest r, List<String> officeCodes) {
        var lines = new ArrayList<Map<String, Object>>();
        var total = BigDecimal.ZERO;
        var input = r.lines() == null ? List.<PostingApi.Line>of() : r.lines();
        for (int i = 0; i < input.size(); i++) {
            var l = input.get(i);
            total = total.add(l.debit() == null ? BigDecimal.ZERO : l.debit());
            lines.add(DataValidation.values("accountCode", l.accountCode(), "fund", l.fundCode(), "officeCode",
                    i < officeCodes.size() ? officeCodes.get(i) : null, "particulars", l.description(), "debit", l.debit(), "credit", l.credit(),
                    "subledgerType", l.subledgerType(), "subledgerRef", l.subledgerRef()));
        }
        return new DataValidation.Subject(DataValidation.values("sourceType", r.sourceType(), "sourceRef", r.sourceRef(), "event", r.event(),
                "description", r.description(), "documentDate", r.documentDate() == null ? r.postingDate() : r.documentDate(),
                "postingDate", r.postingDate(), "totalDebit", total), lines);
    }
}
