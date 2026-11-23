package ph.gov.pcso.fas.accounting.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/accounting")
class AccountingController {

    private final ChartService chart;
    private final PeriodService periods;
    private final JournalService journals;
    private final LedgerReports reports;
    private final YearEndService yearEnd;
    private final RecurringJournalService recurring;
    private final PostingRuleService rules;

    AccountingController(ChartService chart, PeriodService periods, JournalService journals, LedgerReports reports,
            YearEndService yearEnd, RecurringJournalService recurring, PostingRuleService rules) {
        this.rules = rules;
        this.chart = chart;
        this.periods = periods;
        this.journals = journals;
        this.reports = reports;
        this.yearEnd = yearEnd;
        this.recurring = recurring;
    }

    // --- chart of accounts ---

    @GetMapping("/accounts")
    public List<ChartService.AccountNode> chart(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
        return chart.chart(asOf);
    }

    @GetMapping("/accounts/{code}/history")
    public List<ChartService.VersionView> history(@PathVariable String code) {
        return chart.history(ChartService.normalizeCode(code));
    }

    @GetMapping("/account-changes")
    public List<ChartService.ChangeView> pendingChanges() {
        return chart.pendingChanges();
    }

    record NewAccount(@NotBlank @Size(max = 50) String code, @NotBlank String type, @NotBlank @Size(max = 1000) String name,
            @Size(max = 50) String parentCode, Boolean postable, Boolean controlAccount, @Size(max = 30) String subledgerType,
            LocalDate effectiveFrom, @NotBlank @Size(max = 500) String reason) {
    }

    @PostMapping("/accounts")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ChartService.ChangeView requestCreate(@Valid @RequestBody NewAccount b) {
        return chart.requestCreate(new ChartService.AccountSpec(b.code(), b.type(), b.name(), b.parentCode(), false,
                b.postable(), b.controlAccount(), b.subledgerType(), true, b.effectiveFrom(), b.reason()));
    }

    record AccountChangeBody(@Size(max = 1000) String name, @Size(max = 50) String parentCode, Boolean moveToRoot,
            Boolean postable, Boolean controlAccount, @Size(max = 30) String subledgerType, Boolean active,
            LocalDate effectiveFrom, @NotBlank @Size(max = 500) String reason) {
    }

    @PostMapping("/accounts/{code}/changes")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ChartService.ChangeView requestChange(@PathVariable String code, @Valid @RequestBody AccountChangeBody b) {
        return chart.requestChange(ChartService.normalizeCode(code), new ChartService.AccountSpec(code, null, b.name(),
                b.parentCode(), b.moveToRoot(), b.postable(), b.controlAccount(), b.subledgerType(), b.active(),
                b.effectiveFrom(), b.reason()));
    }

    // --- periods ---

    @GetMapping("/fiscal-years")
    public List<PeriodService.YearView> years() {
        return periods.list();
    }

    record NewYear(int yearNo, LocalDate startDate, @NotBlank @Size(max = 500) String reason) {
    }

    @PostMapping("/fiscal-years")
    @ResponseStatus(HttpStatus.CREATED)
    public PeriodService.YearView createYear(@Valid @RequestBody NewYear b) {
        return periods.createYear(b.yearNo(), b.startDate(), b.reason());
    }

    record StatusChange(@NotNull AccountingPeriod.Status status, @NotBlank @Size(max = 1000) String reason) {
    }

    @PostMapping("/periods/{id}/status")
    public PeriodService.PeriodView transition(@PathVariable UUID id, @Valid @RequestBody StatusChange b) {
        return periods.transition(id, b.status(), b.reason());
    }

    record Reason(@NotBlank @Size(max = 1000) String reason) {
    }

    @PostMapping("/periods/{id}/reopen-requests")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public PeriodService.PeriodView requestReopen(@PathVariable UUID id, @Valid @RequestBody Reason b) {
        return periods.requestReopen(id, b.reason());
    }

    @PostMapping("/fiscal-years/{yearNo}/year-end-requests")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public java.util.Map<String, UUID> requestYearEnd(@PathVariable int yearNo, @Valid @RequestBody Reason b) {
        return java.util.Map.of("id", yearEnd.request(yearNo, b.reason()));
    }

    // --- posting rules ---

    @GetMapping("/posting-rules")
    public List<PostingRuleService.RuleView> rules() {
        return rules.list();
    }

    @PostMapping("/posting-rules")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public PostingRuleService.RuleView proposeRule(@RequestBody PostingRuleService.RuleInput body) {
        return rules.propose(body);
    }

    // --- recurring journals ---

    @GetMapping("/recurring-journals")
    public List<RecurringJournalService.TemplateView> recurring() {
        return recurring.list();
    }

    @PostMapping("/recurring-journals")
    @ResponseStatus(HttpStatus.CREATED)
    public RecurringJournalService.TemplateView createRecurring(@RequestBody RecurringJournalService.TemplateInput body) {
        return recurring.create(body);
    }

    @PutMapping("/recurring-journals/{id}")
    public RecurringJournalService.TemplateView updateRecurring(@PathVariable UUID id,
            @RequestBody RecurringJournalService.TemplateInput body) {
        return recurring.update(id, body);
    }

    @PostMapping("/recurring-journals/{id}/deactivate")
    public RecurringJournalService.TemplateView deactivateRecurring(@PathVariable UUID id, @Valid @RequestBody Reason b) {
        return recurring.deactivate(id, b.reason());
    }

    // --- journals ---

    @GetMapping("/journals")
    public List<JournalService.JournalSummary> search(@RequestParam(required = false) String status,
            @RequestParam(required = false) String type, @RequestParam(required = false) String sourceModule,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String text, @RequestParam(required = false) String account) {
        return journals.search(new JournalService.SearchFilter(status, type, sourceModule, from, to, text, account));
    }

    /** The same search, a page at a time and sorted (MP 17-03): sort by postingDate, journalNo, amount, status, type or preparedAt. */
    @GetMapping("/journals/page")
    public ph.gov.pcso.fas.shared.web.PageView<JournalService.JournalSummary> searchPage(@RequestParam(required = false) String status,
            @RequestParam(required = false) String type, @RequestParam(required = false) String sourceModule,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String text, @RequestParam(required = false) String account,
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size,
            @RequestParam(required = false) String sort, @RequestParam(required = false) String direction) {
        return journals.searchPage(new JournalService.SearchFilter(status, type, sourceModule, from, to, text, account),
                ph.gov.pcso.fas.shared.web.PageView.request(page, size, sort, direction, JournalService.SORTABLE, "postingDate"));
    }

    @PostMapping("/journals")
    @ResponseStatus(HttpStatus.CREATED)
    public JournalService.JournalView create(@RequestBody JournalService.JournalInput body) {
        return journals.create(body);
    }

    @GetMapping("/journals/{id}")
    public JournalService.JournalView get(@PathVariable UUID id) {
        return journals.get(id);
    }

    @PutMapping("/journals/{id}")
    public JournalService.JournalView update(@PathVariable UUID id, @RequestBody JournalService.JournalInput body) {
        return journals.update(id, body);
    }

    @PostMapping("/journals/{id}/submit")
    public JournalService.JournalView submit(@PathVariable UUID id) {
        return journals.submit(id);
    }

    @PostMapping("/journals/{id}/cancel")
    public JournalService.JournalView cancel(@PathVariable UUID id, @Valid @RequestBody Reason b) {
        return journals.cancel(id, b.reason());
    }

    @PostMapping("/journals/{id}/copy")
    @ResponseStatus(HttpStatus.CREATED)
    public JournalService.JournalView copy(@PathVariable UUID id) {
        return journals.copy(id);
    }

    record ReversalBody(LocalDate reversalDate, @NotBlank @Size(max = 1000) String reason) {
    }

    @PostMapping("/journals/{id}/reversals")
    @ResponseStatus(HttpStatus.CREATED)
    public JournalService.JournalView reverse(@PathVariable UUID id, @Valid @RequestBody ReversalBody b) {
        return journals.requestReversal(id, b.reversalDate(), b.reason());
    }

    // --- reports ---

    @GetMapping("/reports/trial-balance")
    public LedgerReports.TrialBalance trialBalance(@RequestParam UUID periodId, @RequestParam(required = false) String fund,
            @RequestParam(required = false) UUID orgUnitId, @RequestParam(defaultValue = "false") boolean includeSubUnits) {
        return reports.trialBalance(periodId, fund, orgUnitId, includeSubUnits);
    }

    @GetMapping(value = "/reports/trial-balance.csv", produces = "text/csv")
    public ResponseEntity<byte[]> trialBalanceCsv(@RequestParam UUID periodId, @RequestParam(required = false) String fund,
            @RequestParam(required = false) UUID orgUnitId, @RequestParam(defaultValue = "false") boolean includeSubUnits) throws IOException {
        var tb = reports.trialBalance(periodId, fund, orgUnitId, includeSubUnits);
        var out = new StringWriter();
        try (var csv = new CSVPrinter(out, CSVFormat.DEFAULT.builder().setHeader("Account", "Title", "Type", "Opening",
                "Period debit", "Period credit", "Closing").get())) {
            for (var r : tb.rows()) {
                csv.printRecord(cell(r.accountCode()), cell(r.accountName()), r.accountType(), r.opening().toPlainString(),
                        r.periodDebit().toPlainString(), r.periodCredit().toPlainString(), r.closing().toPlainString());
            }
            csv.printRecord("", "Totals", "", "", tb.periodDebit().toPlainString(), tb.periodCredit().toPlainString(), "");
        }
        return ResponseEntity.ok().contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"trial-balance-" + tb.startDate() + ".csv\"")
                .body(("﻿" + out).getBytes(StandardCharsets.UTF_8));
    }

    @GetMapping("/reports/general-ledger")
    public LedgerReports.GeneralLedger generalLedger(@RequestParam String account,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String fund, @RequestParam(required = false) UUID orgUnitId) {
        return reports.generalLedger(account, from, to, fund, orgUnitId);
    }

    /** Spreadsheet formula injection guard (the same neutralization the import error report uses). */
    private static String cell(String v) {
        if (v == null) {
            return "";
        }
        return !v.isEmpty() && "=+-@\t\r".indexOf(v.charAt(0)) >= 0 ? "'" + v : v;
    }
}
