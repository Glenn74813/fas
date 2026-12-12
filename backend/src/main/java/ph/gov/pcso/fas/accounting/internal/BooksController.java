package ph.gov.pcso.fas.accounting.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.organization.ReportingDimensions;

/**
 * Books and ledgers: General Journal, subsidiary ledgers, post-closing trial balance, account trend and variance. Each takes
 * {@code dimensionUnitId} (and {@code dimensionAsOf}: REPORT_DATE or CURRENT) for the offices under a sector, region,
 * branch … (TOR 1.2, 2.1.6).
 */
@RestController
@RequestMapping("/api/v1/accounting/reports")
class BooksController {

    private final JournalReports books;
    private final VarianceReport variance;

    BooksController(JournalReports books, VarianceReport variance) {
        this.books = books;
        this.variance = variance;
    }

    @GetMapping("/general-journal")
    public JournalReports.GeneralJournal generalJournal(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) String fund,
            @RequestParam(required = false) String journalType, @RequestParam(required = false) String sourceModule,
            @RequestParam(required = false) java.util.UUID dimensionUnitId,
            @RequestParam(required = false) String dimensionAsOf) {
        return books.generalJournal(from, to, fund, journalType, sourceModule, new ReportingDimensions.By(dimensionUnitId, dimensionAsOf));
    }

    @GetMapping("/subledger-types")
    public List<String> subledgerTypes() {
        return books.subledgerTypes();
    }

    @GetMapping("/subsidiary-ledger")
    public JournalReports.SubledgerSummary subsidiaryLedger(@RequestParam String type, @RequestParam(required = false) String account,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) String fund,
            @RequestParam(required = false) java.util.UUID dimensionUnitId,
            @RequestParam(required = false) String dimensionAsOf) {
        return books.subsidiaryLedger(type, account, from, to, fund, new ReportingDimensions.By(dimensionUnitId, dimensionAsOf));
    }

    @GetMapping("/subsidiary-ledger/detail")
    public JournalReports.SubledgerDetail subsidiaryLedgerDetail(@RequestParam String type, @RequestParam String ref,
            @RequestParam(required = false) String account, @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) String fund,
            @RequestParam(required = false) java.util.UUID dimensionUnitId,
            @RequestParam(required = false) String dimensionAsOf) {
        return books.subsidiaryLedgerDetail(type, ref, account, from, to, fund, new ReportingDimensions.By(dimensionUnitId, dimensionAsOf));
    }

    @GetMapping("/post-closing-trial-balance")
    public JournalReports.PostClosingTrialBalance postClosing(@RequestParam int year, @RequestParam(required = false) String fund,
            @RequestParam(required = false) java.util.UUID dimensionUnitId,
            @RequestParam(required = false) String dimensionAsOf) {
        return books.postClosing(year, fund, new ReportingDimensions.By(dimensionUnitId, dimensionAsOf));
    }

    @GetMapping("/account-trend")
    public JournalReports.AccountTrend trend(@RequestParam int year, @RequestParam(required = false) String fund,
            @RequestParam(required = false) String account, @RequestParam(required = false) java.util.UUID dimensionUnitId,
            @RequestParam(required = false) String dimensionAsOf) {
        return books.trend(year, fund, account, new ReportingDimensions.By(dimensionUnitId, dimensionAsOf));
    }

    @GetMapping("/variance")
    public VarianceReport.Report variance(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(defaultValue = "PRIOR_YEAR") String basis,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate compareFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate compareTo,
            @RequestParam(defaultValue = "ACTIVITY") String measure, @RequestParam(required = false) String fund,
            @RequestParam(required = false) String account, @RequestParam(required = false) String accountType,
            @RequestParam(required = false) BigDecimal minAmount, @RequestParam(required = false) BigDecimal minPercent,
            @RequestParam(defaultValue = "false") boolean onlyFlagged, @RequestParam(required = false) java.util.UUID dimensionUnitId,
            @RequestParam(required = false) String dimensionAsOf) {
        return variance.run(new VarianceReport.Query(from, to, basis, compareFrom, compareTo, measure, fund, account, accountType, minAmount,
                minPercent, onlyFlagged, new ReportingDimensions.By(dimensionUnitId, dimensionAsOf)));
    }
}
