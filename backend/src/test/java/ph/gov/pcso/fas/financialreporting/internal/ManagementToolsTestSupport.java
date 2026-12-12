package ph.gov.pcso.fas.financialreporting.internal;

import java.util.List;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;

/** Saved transaction inquiries (TOR 7.6) for the local demo portal: queries over the posted journal lines. */
public final class ManagementToolsTestSupport {

    /** The columns the Transaction inquiry screen shows, in its order (frontend pages/transactionInquiry.ts). */
    static final List<String> COLUMNS = List.of("postingDate", "documentDate", "journalNo", "sourceModule", "sourceRef", "importBatch", "accountCode",
            "accountName", "fund", "officeName", "particulars", "subledgerRef", "preparedBy", "approvedBy", "debit", "credit", "journalId");

    private final AdHocReportService reports;

    public ManagementToolsTestSupport(ApplicationContext ctx) {
        this.reports = ctx.getBean(AdHocReportService.class);
    }

    /** Saves a shared inquiry; {@code filters} are field, operator, value(s) triples as the screen writes them. Returns its ID. */
    public java.util.UUID savedInquiry(long owner, String name, List<String[]> filters) {
        var def = new AdHocQuery.Definition("GL_LINES", COLUMNS.stream().map(f -> new AdHocQuery.Column(f, null, null)).toList(),
                filters.stream().map(f -> new AdHocQuery.Filter(f[0], f[1], List.of(f).subList(2, f.length))).toList(),
                List.of(new AdHocQuery.Sort(0, "ASC"), new AdHocQuery.Sort(2, "ASC")));
        return Actors.as(owner, () -> reports.create(new AdHocReportService.SaveRequest(name, true, def))).id();
    }
}
