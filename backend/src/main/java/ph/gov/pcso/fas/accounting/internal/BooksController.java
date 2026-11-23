package ph.gov.pcso.fas.accounting.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Books and ledgers: General Journal, subsidiary ledgers, post-closing trial balance, account trend and variance. */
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
            @RequestParam(required = false) String journalType, @RequestParam(required = false) String sourceModule) {
        return books.generalJournal(from, to, fund, journalType, sourceModule);
    }

    @GetMapping("/subledger-types")
    public List<String> subledgerTypes() {
        return books.subledgerTypes();
    }

    @GetMapping("/subsidiary-ledger")
    public JournalReports.SubledgerSummary subsidiaryLedger(@RequestParam String type, @RequestParam(required = false) String account,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) String fund) {
        return books.subsidiaryLedger(type, account, from, to, fund);
    }

    @GetMapping("/subsidiary-ledger/detail")
    public JournalReports.SubledgerDetail subsidiaryLedgerDetail(@RequestParam String type, @RequestParam String ref,
            @RequestParam(required = false) String account, @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) String fund) {
        return books.subsidiaryLedgerDetail(type, ref, account, from, to, fund);
    }

    @GetMapping("/post-closing-trial-balance")
    public JournalReports.PostClosingTrialBalance postClosing(@RequestParam int year, @RequestParam(required = false) String fund) {
        return books.postClosing(year, fund);
    }

    @GetMapping("/account-trend")
    public JournalReports.AccountTrend trend(@RequestParam int year, @RequestParam(required = false) String fund,
            @RequestParam(required = false) String account) {
        return books.trend(year, fund, account);
    }

    @GetMapping("/variance")
    public VarianceReport.Report variance(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(defaultValue = "PRIOR_YEAR") String basis,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate compareFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate compareTo,
            @RequestParam(defaultValue = "ACTIVITY") String measure, @RequestParam(required = false) String fund,
            @RequestParam(required = false) String account, @RequestParam(required = false) String accountType,
            @RequestParam(required = false) BigDecimal minAmount, @RequestParam(required = false) BigDecimal minPercent,
            @RequestParam(defaultValue = "false") boolean onlyFlagged) {
        return variance.run(new VarianceReport.Query(from, to, basis, compareFrom, compareTo, measure, fund, account, accountType, minAmount,
                minPercent, onlyFlagged));
    }
}
