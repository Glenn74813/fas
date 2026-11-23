package ph.gov.pcso.fas.accountsreceivable.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accountsreceivable.AgentDirectory;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The agent's master file (TOR 25.2.1): kept one by one (TOR 25.1.14) or uploaded from the systems provider / BOS
 * (TOR 25.1.2). Every change is audited with the values before and after. The agency code never changes.
 */
@Service
class AgentService implements AgentDirectory {

    static final String READ = "ar:agent:read";
    static final String MANAGE = "ar:agent:manage";
    static final String MODULE = "accountsreceivable";
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final Pattern CODE = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9_.-]{0,29}$");

    private final AgentRepository agents;
    private final OrgDirectory org;
    private final AccessGuard access;
    private final BusinessClock clock;
    private final AuditTrail audit;

    AgentService(AgentRepository agents, OrgDirectory org, AccessGuard access, BusinessClock clock, AuditTrail audit) {
        this.agents = agents;
        this.org = org;
        this.access = access;
        this.clock = clock;
        this.audit = audit;
    }

    record AgentInput(String agencyCode, String agencyName, String branchCode, String agentType, String bondType, BigDecimal bondAmount,
            LocalDate bondExpiry, BigDecimal insuranceClaimsAmount, LocalDate agreementExpiry, String address, String email,
            String contactNo, Boolean active) {
    }

    record AgentView(UUID id, String agencyCode, String agencyName, String branchCode, String branchName, String regionCode,
            String regionName, String areaCode, String areaName, String agentType, String bondType, BigDecimal bondAmount,
            LocalDate bondExpiry, BigDecimal insuranceClaimsAmount, LocalDate agreementExpiry, String address, String email,
            String contactNo, String status, boolean bondExpired, boolean agreementExpired) {
    }

    // --- published lookups ---

    @Override
    @Transactional(readOnly = true)
    public Optional<AgentRef> findByCode(String agencyCode) {
        return agencyCode == null ? Optional.empty() : agents.findByAgencyCode(agencyCode.trim().toUpperCase(Locale.ROOT)).map(AgentService::ref);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<AgentRef> findById(long id) {
        return agents.findById(id).map(AgentService::ref);
    }

    private static AgentRef ref(Agent a) {
        return new AgentRef(a.getId(), a.getPublicId(), a.getAgencyCode(), a.getAgencyName(), a.getBranchUnitId(), a.active());
    }

    // --- maintenance ---

    @Transactional
    public AgentView create(AgentInput in) {
        access.require(MANAGE);
        var code = code(in.agencyCode());
        if (agents.findByAgencyCode(code).isPresent()) {
            throw new Errors.Conflict("AGENCY_CODE_EXISTS", "Agency " + code + " is already in the master file");
        }
        var a = agents.save(new Agent(code, details(in, true), clock.now()));
        audit.record(AuditEntry.of(MODULE, "agents", "AGENT_CREATED").object("Agent", code).after(snapshot(a)).build());
        return view(a, clock.today(), new HashMap<>());
    }

    @Transactional
    public AgentView update(UUID id, AgentInput in) {
        access.require(MANAGE);
        var found = agents.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Agent"));
        var a = agents.lockByAgencyCode(found.getAgencyCode()).orElseThrow();
        if (in.agencyCode() != null && !in.agencyCode().isBlank() && !code(in.agencyCode()).equals(a.getAgencyCode())) {
            throw new Errors.RuleViolation("AGENCY_CODE_FIXED", "The agency code cannot be changed");
        }
        var before = snapshot(a);
        a.update(details(in, a.active()), clock.now());
        audit.record(AuditEntry.of(MODULE, "agents", "AGENT_UPDATED").object("Agent", a.getAgencyCode())
                .severity(AuditEntry.Severity.MEDIUM).before(before).after(snapshot(a)).build());
        return view(a, clock.today(), new HashMap<>());
    }

    /** Insert or update from the master-file upload, already approved by a checker. Returns true if the agent is new. */
    boolean upsert(AgentInput in, String jobId) {
        var code = code(in.agencyCode());
        var existing = agents.lockByAgencyCode(code);
        if (existing.isEmpty()) {
            var a = agents.save(new Agent(code, details(in, true), clock.now()));
            audit.record(AuditEntry.of(MODULE, "agents", "AGENT_CREATED").object("Agent", code).transactionRef(jobId).after(snapshot(a)).build());
            return true;
        }
        var a = existing.get();
        var before = snapshot(a);
        a.update(details(in, a.active()), clock.now());
        audit.record(AuditEntry.of(MODULE, "agents", "AGENT_UPDATED").object("Agent", code).transactionRef(jobId)
                .before(before).after(snapshot(a)).build());
        return false;
    }

    @Transactional(readOnly = true)
    public List<AgentView> list(String area, String region, String branch, String q) {
        access.require(READ);
        var today = clock.today();
        var cache = new HashMap<Long, OrgDirectory.AreaRegionBranch>();
        var text = q == null ? "" : q.trim().toUpperCase(Locale.ROOT);
        return agents.findAllByOrderByAgencyCodeAsc().stream().map(a -> view(a, today, cache))
                .filter(v -> matches(v.areaCode(), area) && matches(v.regionCode(), region) && matches(v.branchCode(), branch))
                .filter(v -> text.isEmpty() || v.agencyCode().contains(text) || v.agencyName().toUpperCase(Locale.ROOT).contains(text))
                .toList();
    }

    @Transactional(readOnly = true)
    public AgentView get(UUID id) {
        access.require(READ);
        return view(agents.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Agent")), clock.today(), new HashMap<>());
    }

    /** Field and reference checks shared by the screen and the upload; empty if the input is acceptable. */
    List<String> problems(AgentInput in) {
        try {
            details(in, true);
            if (in.agencyCode() == null || !CODE.matcher(in.agencyCode().trim()).matches()) {
                return List.of("Agency code: letters, digits, '.', '-' or '_', up to 30 characters");
            }
            return List.of();
        } catch (DomainException e) {
            return e.violations().isEmpty() ? List.of(e.getMessage()) : e.violations().stream().map(DomainException.Violation::message).toList();
        }
    }

    private Agent.Details details(AgentInput in, boolean currentlyActive) {
        var problems = new ArrayList<DomainException.Violation>();
        if (in.agencyName() == null || in.agencyName().isBlank()) {
            problems.add(v("agencyName", "REQUIRED", "The agency name is required"));
        }
        var branch = in.branchCode() == null || in.branchCode().isBlank() ? Optional.<OrgDirectory.UnitRef>empty()
                : org.unitByCodeOn(in.branchCode().trim(), clock.today());
        if (branch.isEmpty()) {
            problems.add(v("branchCode", "UNKNOWN_BRANCH", "Branch code " + in.branchCode() + " is not in the org structure"));
        }
        if (in.agentType() == null || in.agentType().isBlank()) {
            problems.add(v("agentType", "REQUIRED", "The agent type is required (e.g. individual, corporation)"));
        }
        var bondType = in.bondType() == null || in.bondType().isBlank() ? null : in.bondType().trim().toUpperCase(Locale.ROOT);
        if (bondType != null && !bondType.equals("CASH") && !bondType.equals("SURETY")) {
            problems.add(v("bondType", "INVALID_BOND_TYPE", "Bond type is CASH or SURETY"));
        }
        if (negative(in.bondAmount()) || negative(in.insuranceClaimsAmount())) {
            problems.add(v("bondAmount", "INVALID_AMOUNT", "Amounts cannot be negative"));
        }
        if (in.email() != null && !in.email().isBlank() && !EMAIL.matcher(in.email().trim()).matches()) {
            problems.add(v("email", "INVALID_EMAIL", "The email address is not valid"));
        }
        if (!problems.isEmpty()) {
            throw new Errors.RuleViolation("INVALID_AGENT", "The agent record has errors", problems);
        }
        return new Agent.Details(in.agencyName().trim(), branch.get().id(), in.agentType().trim().toUpperCase(Locale.ROOT), bondType,
                in.bondAmount(), in.bondExpiry(), in.insuranceClaimsAmount(), in.agreementExpiry(), blank(in.address()), blank(in.email()),
                blank(in.contactNo()), in.active() == null ? currentlyActive : in.active());
    }

    private AgentView view(Agent a, LocalDate today, Map<Long, OrgDirectory.AreaRegionBranch> cache) {
        var place = cache.computeIfAbsent(a.getBranchUnitId(), id -> org.areaRegionBranch(id, today));
        var unit = org.unit(a.getBranchUnitId()).orElseThrow();
        var d = a.details();
        return new AgentView(a.getPublicId(), a.getAgencyCode(), d.agencyName(), unit.code(), unit.name(),
                place.region() == null ? null : place.region().code(), place.region() == null ? null : place.region().name(),
                place.area() == null ? null : place.area().code(), place.area() == null ? null : place.area().name(), d.agentType(),
                d.bondType(), d.bondAmount(), d.bondExpiry(), d.insuranceClaimsAmount(), d.agreementExpiry(), d.address(), d.email(),
                d.contactNo(), a.active() ? "ACTIVE" : "INACTIVE", d.bondExpiry() != null && d.bondExpiry().isBefore(today),
                d.agreementExpiry() != null && d.agreementExpiry().isBefore(today));
    }

    private static Map<String, Object> snapshot(Agent a) {
        var d = a.details();
        var m = new java.util.LinkedHashMap<String, Object>();
        m.put("agencyName", d.agencyName());
        m.put("branchUnitId", d.branchUnitId());
        m.put("agentType", d.agentType());
        m.put("bondType", String.valueOf(d.bondType()));
        m.put("bondAmount", d.bondAmount() == null ? "" : d.bondAmount().toPlainString());
        m.put("bondExpiry", String.valueOf(d.bondExpiry()));
        m.put("insuranceClaimsAmount", d.insuranceClaimsAmount() == null ? "" : d.insuranceClaimsAmount().toPlainString());
        m.put("agreementExpiry", String.valueOf(d.agreementExpiry()));
        m.put("address", String.valueOf(d.address()));
        m.put("email", String.valueOf(d.email()));
        m.put("contactNo", String.valueOf(d.contactNo()));
        m.put("active", d.active());
        return m;
    }

    private static boolean matches(String value, String filter) {
        return filter == null || filter.isBlank() || filter.trim().equalsIgnoreCase(value);
    }

    private static String code(String c) {
        if (c == null || !CODE.matcher(c.trim()).matches()) {
            throw new Errors.RuleViolation("INVALID_AGENCY_CODE", "Agency code: letters, digits, '.', '-' or '_', up to 30 characters");
        }
        return c.trim().toUpperCase(Locale.ROOT);
    }

    private static boolean negative(BigDecimal b) {
        return b != null && b.signum() < 0;
    }

    private static DomainException.Violation v(String f, String c, String m) {
        return new DomainException.Violation(f, c, m);
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
