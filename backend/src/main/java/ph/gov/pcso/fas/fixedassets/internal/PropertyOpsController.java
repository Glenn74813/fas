package ph.gov.pcso.fas.fixedassets.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Tags, physical counts, impairment, repairs and the self-service accountability (Increment 16). */
@RestController
@RequestMapping("/api/v1/property")
class PropertyOpsController {

    private final TagService tags;
    private final PropertyCountService counts;
    private final ImpairmentService impairments;
    private final RepairService repairs;
    private final GatePassService gatePasses;
    private final FaReports reports;

    PropertyOpsController(TagService tags, PropertyCountService counts, ImpairmentService impairments, RepairService repairs, FaReports reports,
            GatePassService gatePasses) {
        this.gatePasses = gatePasses;
        this.tags = tags;
        this.counts = counts;
        this.impairments = impairments;
        this.repairs = repairs;
        this.reports = reports;
    }

    record Reason(@Size(max = 500) String reason) {
    }

    // --- tags ---

    @PostMapping("/assets/{id}/tags")
    public TagService.Label issueTag(@PathVariable UUID id, @Valid @RequestBody(required = false) Reason b) {
        return tags.issue(id, b == null ? null : b.reason());
    }

    @GetMapping("/assets/{id}/tags")
    public List<TagService.TagView> tagHistory(@PathVariable UUID id) {
        return tags.history(id);
    }

    record LabelRequest(List<UUID> assetIds) {
    }

    @PostMapping("/labels")
    public List<TagService.Label> labels(@RequestBody LabelRequest b) {
        return tags.labels(b == null || b.assetIds() == null ? List.of() : b.assetIds());
    }

    @GetMapping("/scan")
    public TagService.ScanResult scan(@RequestParam String code) {
        return tags.scan(code);
    }

    // --- physical counts ---

    @GetMapping("/counts")
    public List<PropertyCountService.CountView> counts(@RequestParam(required = false) String status) {
        return counts.list(status);
    }

    @GetMapping("/counts/{id}")
    public PropertyCountService.CountView count(@PathVariable UUID id) {
        return counts.get(id);
    }

    @PostMapping("/counts")
    public PropertyCountService.CountView openCount(@RequestBody PropertyCountService.OpenInput b) {
        return counts.open(b);
    }

    @PostMapping("/counts/{id}/scan")
    public PropertyCountService.CountView scanInCount(@PathVariable UUID id, @RequestBody PropertyCountService.ScanInput b) {
        return counts.scan(id, b);
    }

    @PostMapping("/counts/{id}/submit")
    public PropertyCountService.CountView submitCount(@PathVariable UUID id) {
        return counts.submit(id);
    }

    @PostMapping("/counts/{id}/cancel")
    public PropertyCountService.CountView cancelCount(@PathVariable UUID id, @Valid @RequestBody Reason b) {
        return counts.cancel(id, b.reason());
    }

    // --- impairment ---

    @GetMapping("/impairments")
    public List<ImpairmentService.ImpairmentView> impairments(@RequestParam(required = false) String status) {
        return impairments.list(status);
    }

    @PostMapping("/impairments")
    public ImpairmentService.ImpairmentView requestImpairment(@RequestBody ImpairmentService.Request b) {
        return impairments.request(b);
    }

    // --- repairs ---

    @PostMapping("/repairs")
    public RepairService.RepairView sendForRepair(@RequestBody RepairService.SendInput b) {
        return repairs.send(b);
    }

    @PostMapping("/repairs/{id}/return")
    public RepairService.RepairView returnFromRepair(@PathVariable UUID id, @RequestBody RepairService.ReturnInput b) {
        return repairs.close(id, b);
    }

    @GetMapping("/assets/{id}/repairs")
    public List<RepairService.RepairView> assetRepairs(@PathVariable UUID id) {
        return repairs.forAsset(id);
    }

    @GetMapping("/reports/repairs")
    public RepairService.RepairReport repairReport(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return repairs.report(from, to);
    }

    // --- gate passes ---

    @PostMapping("/gate-passes")
    public GatePassService.GatePassView releaseOnGatePass(@RequestBody GatePassService.ReleaseInput b) {
        return gatePasses.release(b);
    }

    @PostMapping("/gate-passes/{id}/return")
    public GatePassService.GatePassView returnFromGatePass(@PathVariable UUID id, @RequestBody(required = false) GatePassService.ReturnInput b) {
        return gatePasses.returned(id, b);
    }

    @GetMapping("/gate-passes")
    public List<GatePassService.GatePassView> gatePasses(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) String status) {
        return gatePasses.list(from, to, status);
    }

    // --- reports ---

    @GetMapping("/reports/inactive")
    public List<FaReports.InactiveRow> inactive(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate since) {
        return reports.inactive(since);
    }

    @GetMapping("/my-accountability")
    public FaReports.EmployeeAccountability mine(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
        return reports.mine(asOf);
    }
}
