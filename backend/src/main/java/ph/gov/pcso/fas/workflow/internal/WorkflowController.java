package ph.gov.pcso.fas.workflow.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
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

    WorkflowController(WorkflowEngine engine, DefinitionService definitions, DelegationService delegations) {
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
