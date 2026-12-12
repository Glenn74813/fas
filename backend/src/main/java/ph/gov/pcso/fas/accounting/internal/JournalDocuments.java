package ph.gov.pcso.fas.accounting.internal;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.documents.DocumentDataSource;
import ph.gov.pcso.fas.documents.DocumentFormat;
import ph.gov.pcso.fas.documents.ReportDocuments;
import ph.gov.pcso.fas.shared.error.Errors;

/** The Journal Entry Voucher (JEV) of a journal, for its approved template (COA form; GAM). */
@Component
class JournalDocuments implements DocumentDataSource {

    static final String JEV = "JOURNAL_ENTRY_VOUCHER";

    private final JournalService journals;

    JournalDocuments(JournalService journals) {
        this.journals = journals;
    }

    @Override
    public List<DocumentType> documentTypes() {
        return List.of(new DocumentType(JEV, "Journal Entry Voucher", "the journal's ID", List.of("jevNo", "date", "fundCluster", "particulars",
                "status", "isCollection", "isCheckDisbursement", "isCashDisbursement", "isOthers", "preparedBy", "approvedBy", "approvedOn", "documentPreparedBy",
                "documentPreparedOn", "documentApprovedBy", "documentApprovedOn", "totalDebit",
                "totalCredit", "lines[responsibilityCenter, accountTitle, accountCode, postRef, debit, credit, particulars]", "copyLabel", "printedBy",
                "printedAt")));
    }

    @Override
    public Map<String, Object> data(String documentType, String ref, Map<String, String> params) {
        UUID id;
        try {
            id = UUID.fromString(ref);
        } catch (IllegalArgumentException e) {
            throw new Errors.NotFound("Journal " + ref);
        }
        var j = journals.get(id);
        var m = new HashMap<String, Object>();
        m.put("jevNo", j.journalNo() == null ? JournalEntryDetails.draftRef(j.id()) + " (numbered when posted)" : j.journalNo());
        // TOR 4.9: a journal not yet approved and posted prints as a watermarked draft copy
        switch (j.status()) {
            case "DRAFT" -> m.put(ph.gov.pcso.fas.documents.DocumentDataSource.NOT_FINAL, "DRAFT — NOT APPROVED");
            case "PENDING_APPROVAL" -> m.put(ph.gov.pcso.fas.documents.DocumentDataSource.NOT_FINAL, "PENDING APPROVAL — NOT POSTED");
            case "REJECTED" -> m.put(ph.gov.pcso.fas.documents.DocumentDataSource.NOT_FINAL, "REJECTED — NOT VALID");
            case "CANCELLED" -> m.put(ph.gov.pcso.fas.documents.DocumentDataSource.NOT_FINAL, "CANCELLED — NOT VALID");
            default -> { }
        }
        m.put("date", DocumentFormat.date(j.postingDate()));
        m.put("documentDate", DocumentFormat.date(j.documentDate()));
        m.put("fundCluster", String.join(", ", new TreeSet<>(j.lines().stream().map(JournalService.LineView::fundCode).toList())));
        m.put("particulars", j.description());
        m.put("status", j.status());
        // the box the JEV ticks is the book the journal goes to (CashJournals; GAM Vol. II Appendices 1-4)
        var book = CashJournals.classify(j.type(), j.sourceModule(), j.sources().stream().map(JournalService.SourceLink::sourceType).toList(),
                j.lines().stream().map(l -> new CashJournals.Line(l.accountCode(), l.debit(), l.credit())).toList());
        m.put("isCollection", book == CashJournals.Book.CASH_RECEIPTS);
        m.put("isCheckDisbursement", book == CashJournals.Book.CHECK_DISBURSEMENTS);
        m.put("isCashDisbursement", book == CashJournals.Book.CASH_DISBURSEMENTS);
        m.put("isOthers", book == CashJournals.Book.GENERAL);
        m.put("preparedBy", j.sourcePreparedBy() != null ? j.sourcePreparedBy() : j.preparedBy() == null ? "System (from the source document)" : j.preparedBy());
        if (j.approvedBy() != null) {
            m.put("approvedBy", j.approvedBy());
            m.put("approvedOn", j.approvedAt() == null ? "" : DocumentFormat.dateTime(j.approvedAt()));
        } else if (j.sourceApprovedBy() != null) {
            // posted from a module: the approval is the source document's (TOR 1.7)
            m.put("approvedBy", j.sourceApprovedBy());
            m.put("approvedOn", j.sourceApprovedAt() == null ? "" : DocumentFormat.dateTime(j.sourceApprovedAt()));
        }
        m.put("documentPreparedBy", j.sourcePreparedBy() == null ? "" : j.sourcePreparedBy());
        m.put("documentPreparedOn", j.sourcePreparedAt() == null ? "" : DocumentFormat.dateTime(j.sourcePreparedAt()));
        m.put("documentApprovedBy", j.sourceApprovedBy() == null ? "" : j.sourceApprovedBy());
        m.put("documentApprovedOn", j.sourceApprovedAt() == null ? "" : DocumentFormat.dateTime(j.sourceApprovedAt()));
        ReportDocuments.trail(m, List.of(JournalService.WORKFLOW, JournalService.REVERSAL_WORKFLOW), id, j.journalNo());
        m.put("totalDebit", DocumentFormat.amount(j.totalDebit()));
        m.put("totalCredit", DocumentFormat.amount(j.totalCredit()));
        var lines = new ArrayList<Map<String, Object>>();
        for (var l : j.lines()) {
            var line = new HashMap<String, Object>();
            line.put("responsibilityCenter", l.orgUnitCode() == null ? "" : l.orgUnitCode());
            line.put("accountTitle", l.accountName() == null ? "" : l.accountName());
            line.put("accountCode", l.accountCode());
            line.put("postRef", "");
            line.put("debit", l.debit().signum() == 0 ? "" : DocumentFormat.amount(l.debit()));
            line.put("credit", l.credit().signum() == 0 ? "" : DocumentFormat.amount(l.credit()));
            line.put("particulars", l.description() == null ? "" : l.description());
            lines.add(line);
        }
        m.put("lines", lines);
        return m;
    }

    @Override
    public Map<String, String> timelinePermissions() {
        return Map.of(JournalService.WORKFLOW, JournalService.READ, JournalService.REVERSAL_WORKFLOW, JournalService.READ);
    }

    @Override
    public Map<String, Object> sample(String documentType) {
        var m = new HashMap<String, Object>();
        m.put("jevNo", "JEV-2026-000123");
        m.put("date", "10/26/2026");
        m.put("documentDate", "10/26/2026");
        m.put("fundCluster", "OPERATING");
        m.put("particulars", "To record the payment of office supplies (sample)");
        m.put("status", "POSTED");
        m.put("isCollection", false);
        m.put("isCheckDisbursement", true);
        m.put("isCashDisbursement", false);
        m.put("isOthers", false);
        m.put("preparedBy", "Sample Preparer");
        m.put("approvedBy", "Sample Chief Accountant");
        m.put("approvedOn", "10/26/2026 4:55 PM");
        m.put("documentPreparedBy", "Sample Preparer");
        m.put("documentPreparedOn", "10/26/2026 9:10 AM");
        m.put("documentApprovedBy", "Sample Chief Accountant");
        m.put("documentApprovedOn", "10/26/2026 4:55 PM");
        m.put("totalDebit", "18,500.50");
        m.put("totalCredit", "18,500.50");
        m.put("lines", List.of(
                Map.of("responsibilityCenter", "HO", "accountTitle", "Office Supplies Expenses", "accountCode", "50203010", "postRef", "", "debit",
                        "18,500.50", "credit", "", "particulars", ""),
                Map.of("responsibilityCenter", "HO", "accountTitle", "Cash in Bank - Local Currency, Current Account", "accountCode", "10102020",
                        "postRef", "", "debit", "", "credit", "18,500.50", "particulars", "")));
        return m;
    }
}
