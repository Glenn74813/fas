package ph.gov.pcso.fas.accountspayable.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;

/** Accounts payable tax compliance (TOR 11.2-11.10): BIR returns, DST, LGU shares, exemptions, remittances, scanning. */
@RestController
@RequestMapping("/api/v1/ap")
class TaxComplianceController {

    private final BirReturnsService returns;
    private final TaxComputationService computations;
    private final TaxExemptionService exemptions;
    private final RemittanceReports remittances;
    private final ApScanService scans;
    private final ApFundReports funds;
    private final ConfigLookup config;
    private final ObjectMapper json;
    private final BusinessClock clock;
    private final AccessGuard access;

    TaxComplianceController(BirReturnsService returns, TaxComputationService computations, TaxExemptionService exemptions, RemittanceReports remittances,
            ApScanService scans, ApFundReports funds, ConfigLookup config, ObjectMapper json, BusinessClock clock, AccessGuard access) {
        this.returns = returns;
        this.computations = computations;
        this.exemptions = exemptions;
        this.remittances = remittances;
        this.scans = scans;
        this.funds = funds;
        this.config = config;
        this.json = json;
        this.clock = clock;
        this.access = access;
    }

    // --- 11.7 BIR returns ---

    @GetMapping("/bir-returns/monthly")
    public BirReturnsService.Return monthly(@RequestParam int year, @RequestParam int month, @RequestParam(defaultValue = "E") String kind) {
        return returns.monthly(year, month, kind);
    }

    @GetMapping("/bir-returns/quarterly")
    public BirReturnsService.Return quarterly(@RequestParam int year, @RequestParam int quarter, @RequestParam(defaultValue = "E") String kind) {
        return returns.quarterly(year, quarter, kind);
    }

    @GetMapping("/bir-returns/annual")
    public BirReturnsService.Return annual(@RequestParam int year) {
        return returns.annual(year);
    }

    @GetMapping("/bir-returns/alphalist")
    public BirReturnsService.Alphalist alphalist(@RequestParam int year, @RequestParam(required = false) Integer quarter,
            @RequestParam(defaultValue = "E") String kind) {
        return returns.alphalist(year, quarter, kind);
    }

    /** The alphalist as a BIR DAT file (or CSV); needs ap:tax:confidential, logged. */
    @GetMapping("/bir-returns/alphalist/file")
    public ResponseEntity<byte[]> alphalistFile(@RequestParam int year, @RequestParam(required = false) Integer quarter,
            @RequestParam(defaultValue = "E") String kind, @RequestParam(defaultValue = "dat") String format) {
        return download(returns.alphalistFile(year, quarter, kind, format));
    }

    @GetMapping("/bir-returns/calendar")
    public List<BirReturnsService.Filing> calendar(@RequestParam int year) {
        return returns.calendar(year);
    }

    // --- 11.4 / 11.5 monthly computations ---

    @GetMapping("/tax-computations")
    public List<TaxComputationService.Summary> computations(@RequestParam String kind) {
        return computations.list(kind);
    }

    @GetMapping("/tax-computations/preview")
    public TaxComputationService.Computation preview(@RequestParam String kind, @RequestParam String month) {
        return computations.preview(kind, month);
    }

    record PrepareRequest(String kind, String month) {
    }

    @PostMapping("/tax-computations")
    public TaxComputationService.Computation prepare(@RequestBody PrepareRequest r) {
        return computations.prepare(r.kind(), r.month());
    }

    @GetMapping("/tax-computations/{id}")
    public TaxComputationService.Computation computation(@PathVariable UUID id) {
        return computations.get(id);
    }

    record Decision(boolean approve, String reason) {
    }

    @PostMapping("/tax-computations/{id}/decision")
    public TaxComputationService.Computation decide(@PathVariable UUID id, @RequestBody Decision d) {
        return computations.decide(id, d.approve(), d.reason());
    }

    record GenerateRequest(UUID orgUnitId) {
    }

    @PostMapping("/tax-computations/{id}/vouchers")
    public TaxComputationService.Computation generate(@PathVariable UUID id, @RequestBody GenerateRequest r) {
        return computations.generateVouchers(id, r.orgUnitId());
    }

    @GetMapping("/tax-computations/{id}/form-2000")
    public TaxComputationService.Form2000 form2000(@PathVariable UUID id) {
        return computations.form2000(id);
    }

    // --- 11.5 LGUs ---

    @GetMapping("/lgus")
    public List<TaxComputationService.LguView> lgus() {
        return computations.lguList();
    }

    @PostMapping("/lgus")
    public TaxComputationService.LguView addLgu(@RequestBody TaxComputationService.LguInput in) {
        return computations.saveLgu(null, in);
    }

    @PutMapping("/lgus/{id}")
    public TaxComputationService.LguView changeLgu(@PathVariable UUID id, @RequestBody TaxComputationService.LguInput in) {
        return computations.saveLgu(id, in);
    }

    record AgentsRequest(List<String> agentCodes) {
    }

    @PostMapping("/lgus/{id}/agents")
    public TaxComputationService.LguView assignAgents(@PathVariable UUID id, @RequestBody AgentsRequest r) {
        return computations.assignAgents(id, r.agentCodes());
    }

    // --- 11.3 exemptions ---

    @GetMapping("/tax-exemptions")
    public List<TaxExemptionService.ExemptionView> exemptions(@RequestParam(required = false) UUID supplierId) {
        return exemptions.list(supplierId);
    }

    @PostMapping("/tax-exemptions")
    public TaxExemptionService.ExemptionView recordExemption(@RequestBody TaxExemptionService.Input in) {
        return exemptions.record(in);
    }

    record ExemptionDecision(String decision, String reason) {
    }

    @PostMapping("/tax-exemptions/{id}/decision")
    public TaxExemptionService.ExemptionView decideExemption(@PathVariable UUID id, @RequestBody ExemptionDecision d) {
        return exemptions.decide(id, d.decision(), d.reason());
    }

    // --- 11.8 remittances ---

    @GetMapping("/remittances/agencies")
    public List<RemittanceReports.AgencyView> agencies() {
        return remittances.agencies(clock.today());
    }

    @GetMapping("/remittances/report")
    public RemittanceReports.Report remittance(@RequestParam String agency, @RequestParam String month) {
        return remittances.report(agency, month);
    }

    @GetMapping("/remittances/file")
    public ResponseEntity<byte[]> remittanceFile(@RequestParam String agency, @RequestParam String month) {
        return download(remittances.file(agency, month));
    }

    // --- 11.2 per fund, 11.10 scanning ---

    @GetMapping("/reports/by-fund")
    public ApFundReports.Report byFund(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return funds.byFund(asOf, from, to);
    }

    @GetMapping("/scan")
    public List<ApScanService.Match> scan(@RequestParam String code) {
        return scans.scan(code);
    }

    record Barcode(String text, String image) {
    }

    @GetMapping("/barcode")
    public Barcode barcode(@RequestParam String text) {
        access.requireAny(VoucherService.READ); // a picture of the text given: no office data
        return new Barcode(text, ApScanService.barcode(text));
    }

    // --- the settings in use ---

    /** A tax setting as in force today: approved or the built-in legal default, with its source and the default's JSON. */
    record SettingView(String key, String title, boolean legalDefault, LocalDate effectiveFrom, String basis, String value, String defaultValue) {
    }

    @GetMapping("/tax-settings")
    public List<SettingView> settings() {
        access.requireAny(VoucherService.READ); // entity-wide settings every office applies to its vouchers
        var today = clock.today();
        var wt = TaxDefaults.withholding(config, json, today);
        var dst = TaxDefaults.dst(config, json, today);
        var lgu = TaxDefaults.lgu(config, json, today);
        var rem = TaxDefaults.agencies(config, json, today);
        var prefixes = config.effective(TaxDefaults.FUND_PREFIX_KEY, today);
        return List.of(
                view(VoucherService.TAX_KEY, "Withholding tax table (TOR 11.3)", wt, TaxDefaults.WITHHOLDING_TABLE),
                new SettingView(TaxDefaults.FUND_PREFIX_KEY, "Fund prefixes in voucher numbers (TOR 11.2)", prefixes.isEmpty(),
                        prefixes.map(ConfigLookup.Value::effectiveFrom).orElse(null), prefixes.isEmpty() ? TaxDefaults.FUND_PREFIX_SOURCE
                                : TaxDefaults.APPROVED_BASIS, write(TaxDefaults.fundPrefixes(config, json, today)),
                        "{\"CHARITY\":\"CF\",\"PRIZE\":\"PF\",\"OPERATING\":\"OF\"}"),
                view(TaxDefaults.DST_KEY, "Documentary stamp tax (TOR 11.4)", dst, TaxDefaults.DST_DEFAULT),
                view(TaxDefaults.LGU_KEY, "LGU shares of the Charity Fund (TOR 11.5)", lgu, TaxDefaults.LGU_DEFAULT),
                view(TaxDefaults.REMITTANCE_KEY, "Remittance report formats (TOR 11.8)", rem, TaxDefaults.REMITTANCE_DEFAULT));
    }

    private SettingView view(String key, String title, TaxDefaults.Used<?> used, String defaultValue) {
        return new SettingView(key, title, used.isDefault(), used.effectiveFrom(), used.basis(),
                used.isDefault() ? defaultValue.strip() : config.effective(key, clock.today()).map(ConfigLookup.Value::value).orElse(""), defaultValue.strip());
    }

    private String write(Object o) {
        try {
            return json.writeValueAsString(o);
        } catch (Exception e) {
            return "";
        }
    }

    private static ResponseEntity<byte[]> download(BirReturnsService.File f) {
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + f.name() + "\"")
                .contentType(MediaType.parseMediaType(f.contentType())).body(f.content());
    }
}
