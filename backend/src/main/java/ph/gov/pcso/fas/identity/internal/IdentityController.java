package ph.gov.pcso.fas.identity.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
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
@RequestMapping("/api/v1")
class IdentityController {

    private final UserService users;
    private final GrantService grants;

    IdentityController(UserService users, GrantService grants) {
        this.users = users;
        this.grants = grants;
    }

    /** Who am I and what may the UI show me. Permissions here are presentation hints only (MP §3.2). */
    @GetMapping("/me")
    public UserService.Me me() {
        return users.me();
    }

    @GetMapping("/iam/users")
    public List<UserService.UserView> listUsers() {
        return users.list();
    }

    record RegisterUser(@NotNull UUID entraOid, @Size(max = 256) String upn, @Size(max = 200) String displayName,
            @Size(max = 256) String email) {
    }

    @PostMapping("/iam/users")
    @ResponseStatus(HttpStatus.CREATED)
    public UserService.UserView register(@Valid @RequestBody RegisterUser body) {
        return users.register(body.entraOid(), body.upn(), body.displayName(), body.email());
    }

    record Reason(@NotBlank @Size(max = 1000) String reason) {
    }

    @PostMapping("/iam/users/{id}/disable")
    public UserService.UserView disable(@PathVariable UUID id, @Valid @RequestBody Reason body) {
        return users.setEnabled(id, false, body.reason());
    }

    record Mobile(@Size(max = 20) String mobileNumber, @NotBlank @Size(max = 1000) String reason) {
    }

    @PostMapping("/iam/users/{id}/mobile")
    public UserService.UserView mobile(@PathVariable UUID id, @Valid @RequestBody Mobile body) {
        return users.setMobile(id, body.mobileNumber(), body.reason());
    }

    @PostMapping("/iam/users/{id}/enable")
    public UserService.UserView enable(@PathVariable UUID id, @Valid @RequestBody Reason body) {
        return users.setEnabled(id, true, body.reason());
    }

    @GetMapping("/iam/roles")
    public List<GrantService.RoleView> roles() {
        return grants.roles();
    }

    record RequestGrant(@NotNull UUID userId, @NotBlank @Size(max = 60) String roleCode, UUID orgUnitId,
            boolean includeDescendants, @Size(max = 30) String fundCode, LocalDate validFrom, LocalDate validTo,
            @NotBlank @Size(max = 1000) String reason) {
    }

    @PostMapping("/iam/grants")
    @ResponseStatus(HttpStatus.CREATED)
    public GrantService.GrantSnapshot request(@Valid @RequestBody RequestGrant body) {
        return grants.request(new GrantService.GrantRequest(body.userId(), body.roleCode(), body.orgUnitId(),
                body.includeDescendants(), body.fundCode(), body.validFrom(), body.validTo(), body.reason()));
    }

    @GetMapping("/iam/grants")
    public List<GrantService.GrantSnapshot> grants(@RequestParam(required = false) UUID userId) {
        return userId == null ? grants.pending() : grants.forUser(userId);
    }

    // Approval and rejection happen on the workflow task (POST /api/v1/workflow/tasks/{id}/approve|reject).

    @PostMapping("/iam/grants/{id}/revoke")
    public GrantService.GrantSnapshot revoke(@PathVariable UUID id, @Valid @RequestBody Reason body) {
        return grants.revoke(id, body.reason());
    }
}
