package ph.gov.pcso.fas.workflow.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/workflow")
class WorkflowController {

    private final WorkflowEngine engine;
    private final DefinitionService definitions;
    private final DelegationService delegations;
    private final BusinessCalendar calendar;
    private final SlaReports sla;

    WorkflowController(WorkflowEngine engine, DefinitionService definitions, DelegationService delegations, BusinessCalendar calendar,
            SlaReports sla) {
        this.calendar = calendar;
        this.sla = sla;
        this.engine = engine;
        this.definitions = definitions;
        this.delegations = delegations;
    }

    @GetMapping("/tasks")
    public List<WorkflowEngine.TaskView> myTasks() {
        return engine.myTasks();
    }

    record Comment(@Size(max = 1000) String comment) {
    }

    record Reason(@NotBlank @Size(max = 1000) String reason) {
    }

    /** Every open approval task, for reassignment by the workflow administrator. */
    @GetMapping("/tasks/open")
    public List<WorkflowEngine.TaskView> openTasks() {
        return engine.openTasks();
    }

    @PostMapping("/tasks/{id}/approve")
    public WorkflowEngine.InstanceView approve(@PathVariable UUID id, @Valid @RequestBody(required = false) Comment body) {
        return engine.act(id, WorkflowEngine.Action.APPROVE, body == null ? null : body.comment());
    }

    @PostMapping("/tasks/{id}/reject")
    public WorkflowEngine.InstanceView reject(@PathVariable UUID id, @Valid @RequestBody Reason body) {
        return engine.act(id, WorkflowEngine.Action.REJECT, body.reason());
    }

    @PostMapping("/tasks/{id}/return")
    public WorkflowEngine.InstanceView returnForCorrection(@PathVariable UUID id, @Valid @RequestBody Reason body) {
        return engine.act(id, WorkflowEngine.Action.RETURN, body.reason());
    }

    record Reassign(UUID userId, @NotBlank @Size(max = 1000) String reason) {
    }

    @PostMapping("/tasks/{id}/reassign")
    public void reassign(@PathVariable UUID id, @Valid @RequestBody Reassign body) {
        engine.reassign(id, body.userId(), body.reason());
    }

    @GetMapping("/submissions")
    public List<WorkflowEngine.InstanceView> mySubmissions() {
        return engine.mySubmissions();
    }

    @GetMapping("/instances/{id}")
    public WorkflowEngine.InstanceView instance(@PathVariable UUID id) {
        return engine.instance(id);
    }

    @PostMapping("/instances/{id}/cancel")
    public void cancel(@PathVariable UUID id, @Valid @RequestBody Reason body) {
        engine.cancel(id, body.reason());
    }

    @GetMapping("/instances")
    public List<WorkflowEngine.InstanceView> forDocument(@RequestParam String documentType, @RequestParam String documentRef) {
        return engine.forDocument(documentType, documentRef);
    }

    // --- definitions ---

    @GetMapping("/permissions")
    public List<ph.gov.pcso.fas.shared.security.PermissionCatalog.Entry> permissions() {
        return definitions.permissions();
    }

    @GetMapping("/definitions")
    public List<DefinitionService.DefinitionView> definitions() {
        return definitions.list();
    }

    record ProposeVersion(LocalDate effectiveFrom, @NotBlank @Size(max = 1000) String reason,
            @NotEmpty List<DefinitionService.StepSpec> steps) {
    }

    @PostMapping("/definitions/{documentType}/versions")
    @ResponseStatus(HttpStatus.CREATED)
    public DefinitionService.VersionView propose(@PathVariable String documentType, @Valid @RequestBody ProposeVersion body) {
        return definitions.propose(documentType, body.effectiveFrom(), body.reason(), body.steps());
    }

    @PostMapping("/versions/{id}/approve")
    public DefinitionService.VersionView approveVersion(@PathVariable UUID id, @Valid @RequestBody(required = false) Comment body) {
        return definitions.decide(id, true, body == null ? null : body.comment());
    }

    @PostMapping("/versions/{id}/reject")
    public DefinitionService.VersionView rejectVersion(@PathVariable UUID id, @Valid @RequestBody Reason body) {
        return definitions.decide(id, false, body.reason());
    }

    // --- business calendar (SLA due times) ---

    @GetMapping("/calendar/holidays")
    public List<BusinessCalendar.HolidayView> holidays(@RequestParam(required = false) Integer year) {
        return calendar.holidays(year);
    }

    record HolidayBody(@NotNull LocalDate date, @NotBlank @Size(max = 200) String name, @NotBlank String kind,
            @NotBlank @Size(max = 300) String authority, @NotBlank @Size(max = 1000) String reason) {
    }

    @PostMapping("/calendar/holidays")
    @ResponseStatus(HttpStatus.CREATED)
    public BusinessCalendar.HolidayView proposeHoliday(@Valid @RequestBody HolidayBody b) {
        return calendar.proposeHoliday(new BusinessCalendar.HolidayInput(b.date(), b.name(), b.kind(), b.authority(), b.reason()));
    }

    @PostMapping("/calendar/holidays/{id}/approve")
    public BusinessCalendar.HolidayView approveHoliday(@PathVariable UUID id, @Valid @RequestBody(required = false) Comment body) {
        return calendar.decideHoliday(id, true, body == null ? null : body.comment());
    }

    @PostMapping("/calendar/holidays/{id}/reject")
    public BusinessCalendar.HolidayView rejectHoliday(@PathVariable UUID id, @Valid @RequestBody Reason body) {
        return calendar.decideHoliday(id, false, body.reason());
    }

    @PostMapping("/calendar/holidays/{id}/remove")
    public BusinessCalendar.HolidayView removeHoliday(@PathVariable UUID id, @Valid @RequestBody Reason body) {
        return calendar.requestRemoval(id, body.reason());
    }

    @GetMapping("/calendar/office-hours")
    public List<BusinessCalendar.OfficeHoursView> officeHours() {
        return calendar.officeHours();
    }

    record OfficeHoursBody(LocalDate effectiveFrom, @NotNull java.time.LocalTime dayStart, @NotNull java.time.LocalTime dayEnd,
            java.time.LocalTime breakStart, java.time.LocalTime breakEnd, @NotEmpty List<Integer> workDays, @NotBlank @Size(max = 1000) String reason) {
    }

    @PostMapping("/calendar/office-hours")
    @ResponseStatus(HttpStatus.CREATED)
    public BusinessCalendar.OfficeHoursView proposeOfficeHours(@Valid @RequestBody OfficeHoursBody b) {
        return calendar.proposeOfficeHours(new BusinessCalendar.OfficeHoursInput(b.effectiveFrom(), b.dayStart(), b.dayEnd(), b.breakStart(),
                b.breakEnd(), b.workDays(), b.reason()));
    }

    @PostMapping("/calendar/office-hours/{id}/approve")
    public BusinessCalendar.OfficeHoursView approveOfficeHours(@PathVariable UUID id, @Valid @RequestBody(required = false) Comment body) {
        return calendar.decideOfficeHours(id, true, body == null ? null : body.comment());
    }

    @PostMapping("/calendar/office-hours/{id}/reject")
    public BusinessCalendar.OfficeHoursView rejectOfficeHours(@PathVariable UUID id, @Valid @RequestBody Reason body) {
        return calendar.decideOfficeHours(id, false, body.reason());
    }

    /** When a level opened at {@code from} (default now) with {@code slaHours} working hours falls due. */
    @GetMapping("/calendar/due")
    public BusinessCalendar.DuePreview due(@RequestParam(required = false) java.time.Instant from, @RequestParam int slaHours) {
        return calendar.preview(from, slaHours);
    }

    // --- SLA report ---

    private static SlaReports.Filter filter(LocalDate from, LocalDate to, String documentType, String stepName, UUID approverId, UUID orgUnitId,
            String groupBy) {
        SlaReports.GroupBy g;
        try {
            g = groupBy == null || groupBy.isBlank() ? SlaReports.GroupBy.DOCUMENT_TYPE : SlaReports.GroupBy.valueOf(groupBy);
        } catch (IllegalArgumentException e) {
            throw new ph.gov.pcso.fas.shared.error.Errors.RuleViolation("GROUP_INVALID", "Group by document type, level, approver or office");
        }
        return new SlaReports.Filter(from, to, documentType, stepName, approverId, orgUnitId, g);
    }

    @GetMapping("/reports/sla")
    public SlaReports.Report slaReport(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) String documentType,
            @RequestParam(required = false) String stepName, @RequestParam(required = false) UUID approverId,
            @RequestParam(required = false) UUID orgUnitId, @RequestParam(required = false) String groupBy) {
        return sla.report(filter(from, to, documentType, stepName, approverId, orgUnitId, groupBy));
    }

    @GetMapping("/reports/sla.csv")
    public ResponseEntity<byte[]> slaCsv(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) String documentType,
            @RequestParam(required = false) String stepName, @RequestParam(required = false) UUID approverId,
            @RequestParam(required = false) UUID orgUnitId, @RequestParam(required = false) String groupBy) {
        return file(sla.csv(filter(from, to, documentType, stepName, approverId, orgUnitId, groupBy)), "approval-sla-" + from + "-" + to + ".csv",
                "text/csv;charset=UTF-8");
    }

    @GetMapping("/reports/sla.xlsx")
    public ResponseEntity<byte[]> slaXlsx(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) String documentType,
            @RequestParam(required = false) String stepName, @RequestParam(required = false) UUID approverId,
            @RequestParam(required = false) UUID orgUnitId, @RequestParam(required = false) String groupBy) {
        return file(sla.xlsx(filter(from, to, documentType, stepName, approverId, orgUnitId, groupBy)), "approval-sla-" + from + "-" + to + ".xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
    }

    private static ResponseEntity<byte[]> file(byte[] body, String name, String type) {
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "\"")
                .contentType(MediaType.parseMediaType(type)).body(body);
    }

    // --- delegations ---

    @GetMapping("/delegations")
    public List<DelegationService.DelegationView> delegations() {
        return delegations.mine();
    }

    record CreateDelegation(@NotNull UUID delegateUserId, @Size(max = 60) String documentType, LocalDate validFrom,
            @NotNull LocalDate validTo, @NotBlank @Size(max = 1000) String reason) {
    }

    @PostMapping("/delegations")
    @ResponseStatus(HttpStatus.CREATED)
    public DelegationService.DelegationView delegate(@Valid @RequestBody CreateDelegation body) {
        return delegations.create(body.delegateUserId(), body.documentType(), body.validFrom(), body.validTo(), body.reason());
    }

    @PostMapping("/delegations/{id}/revoke")
    public DelegationService.DelegationView revoke(@PathVariable UUID id, @Valid @RequestBody Reason body) {
        return delegations.revoke(id, body.reason());
    }
}
