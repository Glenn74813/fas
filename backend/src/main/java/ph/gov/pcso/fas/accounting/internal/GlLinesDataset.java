package ph.gov.pcso.fas.accounting.internal;

import java.util.List;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.reporting.AdHocDataset;

/** Posted journal lines for the GL ad hoc report builder (MP-5.6-21). Posted and later reversed journals both count, as their reversals do. */
@Component
class GlLinesDataset implements AdHocDataset {

    @Override
    public String code() {
        return "GL_LINES";
    }

    @Override
    public String name() {
        return "General ledger: posted journal lines";
    }

    @Override
    public String description() {
        return "One line of a posted journal: its account, fund, office, debit and credit.";
    }

    @Override
    public String readPermission() {
        return LedgerReports.READ;
    }

    @Override
    public String from() {
        return """
                acct.journal_line l
                JOIN acct.journal j ON j.id = l.journal_id
                JOIN acct.account a ON a.id = l.account_id
                OUTER APPLY (SELECT TOP 1 av.name FROM acct.account_version av WHERE av.account_id = a.id ORDER BY av.valid_from DESC) an
                JOIN org.v_unit u ON u.id = l.org_unit_id
                LEFT JOIN iam.v_user pu ON pu.id = j.prepared_by
                LEFT JOIN iam.v_user au ON au.id = j.approved_by""";
    }

    @Override
    public String where() {
        return "j.status IN ('POSTED', 'REVERSED')";
    }

    @Override
    public String periodField() {
        return "postingDate";
    }

    @Override
    public List<Field> fields() {
        return List.of(
                Field.date("postingDate", "Posting date", "j.posting_date"),
                Field.date("documentDate", "Document date", "j.document_date"),
                Field.text("journalNo", "Journal number", "j.journal_no"),
                Field.choice("journalType", "Journal type", "j.journal_type", List.of("MANUAL", "IMPORTED", "SYSTEM", "REVERSAL")),
                Field.text("sourceModule", "Source module", "j.source_module"),
                Field.text("sourceRef", "Source reference", "j.source_ref"),
                Field.text("journalDescription", "Journal description", "j.description"),
                Field.text("accountCode", "Account code", "a.code"),
                Field.text("accountName", "Account name", "an.name"),
                Field.choice("accountType", "Account type", "a.account_type", List.of("ASSET", "LIABILITY", "EQUITY", "INCOME", "EXPENSE")),
                Field.text("fund", "Fund", "l.fund_code"),
                Field.text("officeCode", "Office code", "u.code"),
                Field.text("officeName", "Office", "u.name"),
                Field.text("particulars", "Line particulars", "l.description"),
                Field.text("subledgerType", "Subledger type", "l.subledger_type"),
                Field.text("subledgerRef", "Subledger reference", "l.subledger_ref"),
                Field.amount("debit", "Debit", "l.debit"),
                Field.amount("credit", "Credit", "l.credit"),
                Field.amount("net", "Net (debit − credit)", "(l.debit - l.credit)"),
                // for journal entry testing (COA Financial Audit Manual): who made and approved each entry, and when
                Field.text("lineNo", "Line number", "CAST(l.line_no AS NVARCHAR(10))"),
                Field.choice("journalStatus", "Journal status", "j.status", List.of("POSTED", "REVERSED")),
                Field.text("preparedBy", "Prepared by", "pu.display_name"),
                Field.text("preparedAt", "Prepared at (UTC)", "CONVERT(NVARCHAR(19), j.prepared_at, 120)"),
                Field.text("approvedBy", "Approved by", "au.display_name"),
                Field.text("approvedAt", "Approved at (UTC)", "CONVERT(NVARCHAR(19), j.approved_at, 120)"),
                Field.text("postedAt", "Posted at (UTC)", "CONVERT(NVARCHAR(19), j.posted_at, 120)"),
                Field.text("adjustmentPeriod", "Adjustment period", "CASE WHEN j.adjustment = 1 THEN 'Y' ELSE 'N' END"));
    }

    @Override
    public List<String> defaultFields() {
        return List.of("postingDate", "journalNo", "accountCode", "accountName", "fund", "debit", "credit");
    }
}
