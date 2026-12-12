package ph.gov.pcso.fas.accountspayable.internal;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.documents.DocumentDataSource;
import ph.gov.pcso.fas.documents.DocumentFormat;
import ph.gov.pcso.fas.shared.error.Errors;

/** The printed summary of GL postings (TOR 14.2: printing of reports), through its approved template. */
@Component
class ApLedgerDocuments implements DocumentDataSource {

    static final String SUMMARY = "GL_POSTINGS_SUMMARY";

    private final ApLedgerReports reports;

    ApLedgerDocuments(ApLedgerReports reports) {
        this.reports = reports;
    }

    @Override
    public List<DocumentType> documentTypes() {
        return List.of(new DocumentType(SUMMARY, "Summary of GL postings", "the period as FROM:TO (YYYY-MM-DD:YYYY-MM-DD); params: fund, source "
                + "(PAYABLES or ALL), dimensionUnitId, dimensionAsOf", List.of("period", "fund", "sourceLabel", "coverage", "accounts[accountCode, accountName, "
                + "debit, credit, net]", "days[date, journals, debit, credit]", "sources[sourceName, journals, debit, credit]", "totalDebit", "totalCredit",
                "totalNet", "journalCount", "balanced", "preparedBy")).withPlaceholder("documents/placeholders/GL_POSTINGS_SUMMARY.html"));
    }

    @Override
    public Map<String, Object> data(String documentType, String ref, Map<String, String> params) {
        var parts = ref == null ? new String[0] : ref.trim().split(":");
        LocalDate from;
        LocalDate to;
        try {
            from = LocalDate.parse(parts[0]);
            to = parts.length > 1 ? LocalDate.parse(parts[1]) : from;
        } catch (RuntimeException e) {
            throw new Errors.RuleViolation("INVALID_PERIOD", "Give the period as FROM:TO, e.g. 2026-11-01:2026-11-30");
        }
        var unit = params.get("dimensionUnitId");
        UUID unitId;
        try {
            unitId = unit == null || unit.isBlank() ? null : UUID.fromString(unit.trim());
        } catch (IllegalArgumentException e) {
            throw new Errors.RuleViolation("INVALID_UNIT", "Choose the office to report by from the list");
        }
        var s = reports.summary(from, to, params.get("fund"), params.get("source"), unitId, params.get("dimensionAsOf"));
        var m = new HashMap<String, Object>();
        m.put("period", DocumentFormat.longDate(s.from()) + " to " + DocumentFormat.longDate(s.to()));
        m.put("fund", s.fund() == null ? "All funds" : s.fund());
        m.put("sourceLabel", s.sourceLabel());
        m.put("coverage", s.coverage() == null || s.coverage().isEmpty() ? "All offices" : s.coverage());
        m.put("accounts", s.accounts().stream().map(a -> ApCsv.asMap("accountCode", a.accountCode(), "accountName", a.accountName() == null ? "" : a.accountName(),
                "debit", DocumentFormat.amount(a.debit()), "credit", DocumentFormat.amount(a.credit()), "net", DocumentFormat.amount(a.net()))).toList());
        m.put("days", s.days().stream().map(d -> ApCsv.asMap("date", DocumentFormat.date(d.date()), "journals", d.journals(), "debit",
                DocumentFormat.amount(d.debit()), "credit", DocumentFormat.amount(d.credit()))).toList());
        m.put("sources", s.sources().stream().map(x -> ApCsv.asMap("sourceName", x.sourceName(), "journals", x.journals(), "debit",
                DocumentFormat.amount(x.debit()), "credit", DocumentFormat.amount(x.credit()))).toList());
        m.put("totalDebit", DocumentFormat.amount(s.debit()));
        m.put("totalCredit", DocumentFormat.amount(s.credit()));
        m.put("totalNet", DocumentFormat.amount(s.debit().subtract(s.credit())));
        m.put("journalCount", s.journalCount());
        m.put("balanced", s.balanced() ? "Debits equal credits" : "Debits and credits differ (lines of offices outside the report)");
        var me = ph.gov.pcso.fas.shared.context.RequestContext.current().actorName();
        m.put("preparedBy", me == null ? "" : me);
        m.put(DOCUMENT_DATE, s.to());
        return m;
    }

    @Override
    public Map<String, Object> sample(String documentType) {
        var m = new HashMap<String, Object>();
        m.put("period", "November 1, 2026 to November 30, 2026");
        m.put("fund", "OPERATING");
        m.put("sourceLabel", "Payables documents (sample)");
        m.put("coverage", "All offices");
        m.put("accounts", List.of(ApCsv.asMap("accountCode", "20101010", "accountName", "Accounts Payable", "debit", "40,000.00", "credit", "55,500.00", "net",
                "(15,500.00)"), ApCsv.asMap("accountCode", "50203010", "accountName", "Office Supplies Expenses", "debit", "15,500.00", "credit", "0.00", "net",
                "15,500.00"), ApCsv.asMap("accountCode", "10102020", "accountName", "Cash in Bank (sample)", "debit", "0.00", "credit", "40,000.00", "net",
                "(40,000.00)")));
        m.put("days", List.of(ApCsv.asMap("date", "11/05/2026", "journals", 2, "debit", "31,000.00", "credit", "31,000.00"),
                ApCsv.asMap("date", "11/20/2026", "journals", 1, "debit", "40,000.00", "credit", "40,000.00")));
        m.put("sources", List.of(ApCsv.asMap("sourceName", "Disbursement voucher", "journals", 2, "debit", "31,000.00", "credit", "31,000.00"),
                ApCsv.asMap("sourceName", "Check", "journals", 1, "debit", "40,000.00", "credit", "40,000.00")));
        m.put("totalDebit", "71,000.00");
        m.put("totalCredit", "71,000.00");
        m.put("totalNet", "0.00");
        m.put("journalCount", 3);
        m.put("balanced", "Debits equal credits");
        m.put("preparedBy", "Sample AP Clerk");
        return m;
    }
}
