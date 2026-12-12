package ph.gov.pcso.fas.revenueallocation.internal;

import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.organization.ReportingDimensions;

/** Revenue allocation reports and actions of TOR 19.3, 19.9, 19.10 and 19.11. */
@RestController
@RequestMapping("/api/v1/revenue")
class RevReportsController {

    private final SalesService sales;
    private final FundDistribution distribution;
    private final RatioHistory history;
    private final ForfeitureBooking forfeitures;
    private final AuditTrail audit;

    RevReportsController(SalesService sales, FundDistribution distribution, RatioHistory history, ForfeitureBooking forfeitures, AuditTrail audit) {
        this.sales = sales;
        this.distribution = distribution;
        this.history = history;
        this.forfeitures = forfeitures;
        this.audit = audit;
    }

    record ReportInput(@DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from, @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            String level, String period, String salesType) {
    }

    @PostMapping("/allocation/download")
    public ResponseEntity<byte[]> allocationCsv(@RequestBody ReportInput b) {
        var r = sales.allocation(b.from(), b.to(), b.level(), b.salesType(), ReportingDimensions.By.ALL, b.period());
        var sb = new StringBuilder("Period,Area,Region,Branch,Game,Sales,Fund,Category,Gross,Deductions,Net\n");
        for (var x : r.rows()) {
            sb.append(String.join(",", RevCsv.cell(x.period() == null ? r.from() + " to " + r.to() : x.period()), RevCsv.cell(x.areaCode()),
                    RevCsv.cell(x.regionCode()), RevCsv.cell(x.branchCode()), RevCsv.cell(x.gameCode()), RevCsv.cell(x.salesType()),
                    RevCsv.cell(x.fundCode()), RevCsv.cell(x.category()), x.gross().setScale(2, RoundingMode.HALF_UP).toPlainString(),
                    x.deductions().setScale(2, RoundingMode.HALF_UP).toPlainString(), x.net().setScale(2, RoundingMode.HALF_UP).toPlainString())).append('\n');
        }
        audit.record(AuditEntry.of(GameService.MODULE, "reports", "ALLOCATION_DOWNLOADED").object("RevenueAllocation", r.from() + ".." + r.to())
                .after(Map.of("level", r.level(), "period", r.period(), "rows", r.rows().size())).build());
        return file(sb.toString().getBytes(StandardCharsets.UTF_8), "revenue-allocation-" + r.from() + "-to-" + r.to() + ".csv");
    }

    @GetMapping("/fund-distribution")
    public FundDistribution.Report fundDistribution(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) String level,
            @RequestParam(required = false) String period) {
        return distribution.report(from, to, level, period);
    }

    @PostMapping("/fund-distribution/download")
    public ResponseEntity<byte[]> fundDistributionCsv(@RequestBody ReportInput b) {
        var bytes = distribution.csv(b.from(), b.to(), b.level(), b.period());
        return file(bytes, "fund-distribution.csv");
    }

    @GetMapping("/games/{id}/ratio-history")
    public RatioHistory.History ratioHistory(@PathVariable UUID id) {
        return history.history(id);
    }

    record Book(@DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
    }

    @PostMapping("/forfeitures/book")
    public ForfeitureBooking.Booking bookForfeitures(@RequestBody Book b) {
        return forfeitures.book(b == null ? null : b.asOf());
    }

    private static ResponseEntity<byte[]> file(byte[] bytes, String name) {
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "\"")
                .contentType(MediaType.parseMediaType("text/csv;charset=UTF-8")).body(bytes);
    }
}
