package ph.gov.pcso.fas.cashmanagement.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.documents.DocumentFormat;
import ph.gov.pcso.fas.documents.ReportDocuments;
import ph.gov.pcso.fas.organization.ReportingDimensions;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/** The cashier's session, receipts with their bank account, deposits and the summary (TOR 10.2.2, 10.2.4, 10.2.6–10.2.9). */
@RestController
@RequestMapping("/api/v1/cash")
class CollectionDeskController {

    private final CollectionDesk desk;

    CollectionDeskController(CollectionDesk desk) {
        this.desk = desk;
    }

    // --- cashier sessions (TOR 10.2.4) ---

    @GetMapping("/cashier-sessions/current")
    public CollectionDesk.CurrentSession currentSession() {
        return desk.current();
    }

    record OpenSession(BigDecimal openingFloat) {
    }

    @PostMapping("/cashier-sessions")
    @ResponseStatus(HttpStatus.CREATED)
    public CollectionDesk.SessionView openSession(@RequestBody(required = false) OpenSession b) {
        return desk.open(b == null ? null : b.openingFloat());
    }

    record CloseSession(List<CollectionDesk.Pieces> counts, @Size(max = 1000) String explanation) {
    }

    @PostMapping("/cashier-sessions/{id}/close")
    public CollectionDesk.SessionView closeSession(@PathVariable UUID id, @Valid @RequestBody CloseSession b) {
        return desk.close(id, b.counts(), b.explanation());
    }

    @GetMapping("/cashier-sessions")
    public List<CollectionDesk.SessionView> sessions(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return desk.sessions(from, to);
    }

    @GetMapping("/cashier-sessions/{id}")
    public CollectionDesk.SessionView session(@PathVariable UUID id) {
        return desk.sessionById(id);
    }

    // --- receipts and their bank account (TOR 10.2.2) ---

    @GetMapping("/receipts")
    public List<CollectionDesk.ReceiptRow> receipts(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) String fund,
            @RequestParam(required = false) String state, @RequestParam(required = false) UUID bankAccountId) {
        return desk.receipts(from, to, fund, state, bankAccountId);
    }

    record Assign(@NotEmpty List<UUID> receiptIds, @NotNull UUID bankAccountId, @Size(max = 1000) String reason) {
    }

    @PostMapping("/receipts/bank-account")
    public List<CollectionDesk.ReceiptRow> assign(@Valid @RequestBody Assign b) {
        return desk.assign(b.receiptIds(), b.bankAccountId(), b.reason());
    }

    @GetMapping("/receipts/{id}/bank-assignments")
    public List<CollectionDesk.Assignment> assignments(@PathVariable UUID id) {
        return desk.assignments(id);
    }

    // --- deposits (TOR 10.2.6, 10.2.7) ---

    @GetMapping("/deposits")
    public List<CollectionDesk.DepositRow> deposits(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) String state,
            @RequestParam(required = false) UUID bankAccountId) {
        return desk.deposits(from, to, state, bankAccountId);
    }

    @GetMapping("/deposits/{id}/slip")
    public CollectionDesk.DepositSlip slip(@PathVariable UUID id) {
        return desk.slip(id);
    }

    record Validate(@Size(max = 60) String validationRef, LocalDate validatedOn) {
    }

    @PostMapping("/deposits/{id}/validate")
    public CollectionDesk.DepositRow validate(@PathVariable UUID id, @Valid @RequestBody Validate b) {
        return desk.validate(id, b.validationRef(), b.validatedOn());
    }

    // --- summary (TOR 10.2.9) ---

    @GetMapping("/collection-summary")
    public CollectionDesk.Summary summary(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) UUID dimensionUnitId,
            @RequestParam(required = false) String dimensionAsOf) {
        return desk.summary(from, to, new ReportingDimensions.By(dimensionUnitId, dimensionAsOf));
    }
}

/**
 * The deposit slip (TOR 10.2.6, 10.2.7) and the cashier's daily cash count (TOR 10.2.4), printed through PCSO's
 * approved templates. The slip follows the banks' common layout: account name and number, date, cash by bill and
 * coin, each check with its bank, number and date, and the receipts deposited.
 */
@Component
class CollectionDeskDocuments extends ReportDocuments {

    private final CollectionDesk desk;
    private final BusinessClock clock;

    CollectionDeskDocuments(CollectionDesk desk, BusinessClock clock) {
        this.desk = desk;
        this.clock = clock;
    }

    @Override
    protected LocalDate today() {
        return clock.today();
    }

    @Override
    protected List<Report> reports() {
        return List.of(
                new Report("DEPOSIT_SLIP", "Deposit slip", "the deposit's ID",
                        List.of("depositNo", "date", "bankName", "branch", "accountName", "accountNumber", "accountType", "fundCluster",
                                "cash[denomination, pieces, amount]", "checks[checkNo, bank, checkDate, amount, receiptNo]", "checkCount",
                                "receipts[receiptNo, date, payor, amount]", "totalCash", "totalCheck", "total", "amountInWords", "depositedBy",
                                "validationRef", "validatedOn", "copyLabel", "printedBy", "printedAt"),
                        this::slip),
                new Report("CASHIER_CASH_COUNT", "Cashier's collections and cash count", "the cashier session's ID",
                        List.of("cashier", "sessionDate", "openedAt", "closedAt", "status", "openingFloat", "receipts[receiptNo, date, payor, cash, check, tendered, change, status]",
                                "cashCollected", "checkCollected", "cashDeposited", "counts[denomination, pieces, amount]", "countedCash", "expectedCash",
                                "variance", "varianceLabel", "varianceAccounting", "checksOnHand", "checkCount", "explanation", "copyLabel", "printedBy", "printedAt"),
                        this::cashCount));
    }

    private Map<String, Object> slip(Request r) {
        var s = desk.slip(r.id("Deposit"));
        var m = new HashMap<String, Object>();
        m.put("depositNo", s.depositNo());
        m.put("date", date(s.depositDate()));
        m.put("bankName", s.bankName());
        m.put("branch", text(s.branch()));
        m.put("accountName", s.accountName());
        m.put("accountNumber", s.accountNumber());
        m.put("accountType", words(s.accountType()));
        m.put("fundCluster", s.fundCode());
        m.put("cash", s.cash().stream().map(c -> row("denomination", c.denomination().toPlainString(), "pieces", Integer.toString(c.pieces()), "amount",
                amount(c.amount()))).toList());
        m.put("checks", s.checks().stream().map(c -> row("checkNo", c.checkNo(), "bank", c.checkBank(), "checkDate", date(c.checkDate()), "amount",
                amount(c.amount()), "receiptNo", c.receiptNo())).toList());
        m.put("checkCount", Integer.toString(s.checks().size()));
        m.put("receipts", s.receipts().stream().map(x -> row("receiptNo", x.receiptNo(), "date", date(x.receiptDate()), "payor", x.payorName(), "amount",
                amount(x.amount()))).toList());
        m.put("totalCash", amount(s.totalCash()));
        m.put("totalCheck", amount(s.totalCheck()));
        m.put("total", amount(s.totalAmount()));
        m.put("amountInWords", DocumentFormat.pesosInWords(s.totalAmount()));
        m.put("depositedBy", s.depositedBy());
        m.put("validationRef", text(s.validationRef()));
        m.put("validatedOn", s.validatedOn() == null ? "" : date(s.validatedOn()));
        return m;
    }

    private Map<String, Object> cashCount(Request r) {
        var s = desk.sessionById(r.id("Cashier session"));
        var m = new HashMap<String, Object>();
        m.put("cashier", s.cashierName());
        m.put("sessionDate", date(s.sessionDate()));
        m.put("openedAt", manila(s.openedAt()));
        m.put("closedAt", s.closedAt() == null ? "" : manila(s.closedAt()));
        m.put("status", "CLOSED".equals(s.status()) ? "Closed" : "Open");
        m.put("openingFloat", amount(s.openingFloat()));
        m.put("receipts", s.receipts().stream().map(x -> row("receiptNo", x.receiptNo(), "date", date(x.receiptDate()), "payor", x.payorName(), "cash",
                amountOrBlank(x.cash()), "check", amountOrBlank(x.check()), "tendered", x.cashTendered() == null ? "" : amount(x.cashTendered()), "change",
                x.changeGiven() == null ? "" : amount(x.changeGiven()), "status", words(x.status()))).toList());
        m.put("cashCollected", amount(s.cashCollected()));
        m.put("checkCollected", amount(s.checkCollected()));
        m.put("cashDeposited", amount(s.cashDeposited()));
        m.put("counts", s.counts().stream().map(c -> row("denomination", c.denomination().toPlainString(), "pieces", Integer.toString(c.pieces()), "amount",
                amount(c.amount()))).toList());
        m.put("countedCash", s.countedCash() == null ? "" : amount(s.countedCash()));
        m.put("expectedCash", amount(s.cashOnHand()));
        m.put("variance", s.variance() == null ? "" : amount(s.variance().abs()));
        m.put("varianceLabel", s.variance() == null ? "Not yet counted" : s.variance().signum() < 0 ? "Shortage" : s.variance().signum() > 0 ? "Overage"
                : "None");
        m.put("varianceAccounting", varianceAccounting(s));
        m.put("checksOnHand", amount(s.checksOnHand()));
        m.put("checkCount", Integer.toString(s.checksOnHandCount()));
        m.put("explanation", text(s.explanation()));
        return m;
    }

    /** How the shortage or overage is accounted for (TOR 10.2.4): waiting for the supervisor, posted, refused or recorded by hand. */
    static String varianceAccounting(CollectionDesk.SessionView s) {
        if (s.varianceStatus() == null) {
            return "";
        }
        var shortage = s.variance() != null && s.variance().signum() < 0;
        return switch (s.varianceStatus()) {
            case "PENDING_APPROVAL" -> "Waiting for the supervisor's approval to post it " + (shortage ? "as a receivable from the cashier" : "as an overage");
            case "POSTED" -> (shortage ? "Charged to the cashier as a receivable" : "Recorded as an overage") + ", journal " + s.varianceJournalNo();
            case "REJECTED" -> "Not posted: the supervisor refused it";
            default -> "To be recorded under Dishonored checks and cash counts";
        };
    }

    @Override
    public Map<String, String> timelinePermissions() {
        return Map.of(CollectionDesk.VARIANCE_WORKFLOW, CollectionService.REPORT);
    }

    private static String manila(java.time.Instant t) {
        return t == null ? "" : java.time.format.DateTimeFormatter.ofPattern("MM/dd/yyyy hh:mm a").format(t.atZone(BusinessClock.BUSINESS_ZONE));
    }
}
