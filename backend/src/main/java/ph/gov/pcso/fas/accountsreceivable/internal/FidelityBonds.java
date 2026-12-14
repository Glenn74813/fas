package ph.gov.pcso.fas.accountsreceivable.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.notifications.AlertSource;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.persistence.BaseEntity;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;

/** A fidelity bond of an accountable officer (PD 1445 s.101; GAM Vol. I ch. 6). */
@Entity
@Table(name = "fidelity_bond", schema = "ar")
class FidelityBond extends BaseEntity {
    @Column(name = "employee_id", nullable = false, updatable = false)
    private long employeeId;
    @Column(name = "bond_no", nullable = false, updatable = false, length = 60)
    private String bondNo;
    @Column(name = "issuer", nullable = false, updatable = false, length = 200)
    private String issuer;
    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal amount;
    @Column(name = "valid_from", nullable = false, updatable = false)
    private LocalDate validFrom;
    @Column(name = "valid_to", nullable = false, updatable = false)
    private LocalDate validTo;
    @Column(name = "status", nullable = false, length = 10)
    private String status = "ACTIVE";
    @Column(name = "cancel_reason", length = 1000)
    private String cancelReason;
    @Column(name = "created_by", nullable = false, updatable = false)
    private long createdBy;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected FidelityBond() {
    }

    FidelityBond(long employeeId, String bondNo, String issuer, BigDecimal amount, LocalDate validFrom, LocalDate validTo, long createdBy, Instant createdAt) {
        this.employeeId = employeeId;
        this.bondNo = bondNo;
        this.issuer = issuer;
        this.amount = amount;
        this.validFrom = validFrom;
        this.validTo = validTo;
        this.createdBy = createdBy;
        this.createdAt = createdAt;
    }

    void cancel(String reason) {
        if (!"ACTIVE".equals(status)) {
            throw new Errors.Conflict("BOND_STATUS", "Bond " + bondNo + " is already cancelled");
        }
        status = "CANCELLED";
        cancelReason = reason;
    }

    boolean covers(LocalDate date, BigDecimal value) {
        return "ACTIVE".equals(status) && !date.isBefore(validFrom) && !date.isAfter(validTo) && amount.compareTo(value) >= 0;
    }

    long getEmployeeId() {
        return employeeId;
    }

    String getBondNo() {
        return bondNo;
    }

    String getIssuer() {
        return issuer;
    }

    BigDecimal getAmount() {
        return amount;
    }

    LocalDate getValidFrom() {
        return validFrom;
    }

    LocalDate getValidTo() {
        return validTo;
    }

    String getStatus() {
        return status;
    }

    String getCancelReason() {
        return cancelReason;
    }
}

interface FidelityBondRepository extends JpaRepository<FidelityBond, Long> {
    Optional<FidelityBond> findByPublicId(UUID id);

    List<FidelityBond> findByEmployeeIdOrderByValidFromDesc(long employeeId);
}

/** The bonds of accountable officers, and whether a cash advance needs one (setting {@value #REQUIRED_KEY}). */
@Service
class FidelityBondService {

    static final String REQUIRED_KEY = "ar.advance-bond-required";

    record BondInput(String bondNo, String issuer, BigDecimal amount, LocalDate validFrom, LocalDate validTo) {
    }

    record BondView(UUID id, String employeeNo, String employeeName, String bondNo, String issuer, BigDecimal amount, LocalDate validFrom,
            LocalDate validTo, String status, String cancelReason) {
    }

    private final FidelityBondRepository bonds;
    private final EmployeeRepository employees;
    private final ConfigLookup config;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    FidelityBondService(FidelityBondRepository bonds, EmployeeRepository employees, ConfigLookup config, AccessGuard access, CurrentUser currentUser,
            BusinessClock clock, AuditTrail audit) {
        this.bonds = bonds;
        this.employees = employees;
        this.config = config;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public List<BondView> list(UUID employeeId) {
        access.requireAny(AgentService.READ);
        var emp = employees.findByPublicId(employeeId).orElseThrow(() -> new Errors.NotFound("Employee"));
        ArScopes.requireUnit(access, AgentService.READ, emp.getOrgUnitId(), "Employee");
        return bonds.findByEmployeeIdOrderByValidFromDesc(emp.getId()).stream().map(b -> view(b, emp)).toList();
    }

    @Transactional
    public BondView add(UUID employeeId, BondInput in) {
        access.requireAny(EmployeeAdvanceService.MANAGE);
        var emp = employees.findByPublicId(employeeId).orElseThrow(() -> new Errors.NotFound("Employee"));
        ArScopes.requireUnit(access, EmployeeAdvanceService.MANAGE, emp.getOrgUnitId(), "Employee");
        if (in.bondNo() == null || in.bondNo().isBlank() || in.issuer() == null || in.issuer().isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", "Give the bond number and who issued it");
        }
        if (in.amount() == null || in.amount().signum() <= 0 || in.amount().stripTrailingZeros().scale() > 2) {
            throw new Errors.RuleViolation("INVALID_AMOUNT", "Give the bond amount, a positive amount in centavos");
        }
        if (in.validFrom() == null || in.validTo() == null || in.validTo().isBefore(in.validFrom())) {
            throw new Errors.RuleViolation("INVALID_PERIOD", "Give the period the bond covers, the end not before the start");
        }
        var b = bonds.save(new FidelityBond(emp.getId(), in.bondNo().trim(), in.issuer().trim(), in.amount(), in.validFrom(), in.validTo(),
                currentUser.requireId(), Instant.from(clock.now())));
        audit.record(AuditEntry.of(AgentService.MODULE, "employees", "FIDELITY_BOND_RECORDED").object("Employee", emp.getEmployeeNo())
                .after(Map.of("bondNo", b.getBondNo(), "amount", b.getAmount().toPlainString(), "validTo", b.getValidTo().toString())).build());
        return view(b, emp);
    }

    @Transactional
    public BondView cancel(UUID id, String reason) {
        access.requireAny(EmployeeAdvanceService.MANAGE);
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "State why the bond is cancelled");
        }
        var b = bonds.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Bond"));
        var emp = employees.findById(b.getEmployeeId()).orElseThrow();
        ArScopes.requireUnit(access, EmployeeAdvanceService.MANAGE, emp.getOrgUnitId(), "Bond");
        b.cancel(reason.trim());
        audit.record(AuditEntry.of(AgentService.MODULE, "employees", "FIDELITY_BOND_CANCELLED").object("Employee", emp.getEmployeeNo())
                .severity(AuditEntry.Severity.MEDIUM).reason(reason).after(Map.of("bondNo", b.getBondNo())).build());
        return view(b, emp);
    }

    /** When PCSO requires it, refuses an advance the employee's bonds do not cover on {@code date}. */
    void requireCover(Employee emp, LocalDate date, BigDecimal amount) {
        var required = config.effective(REQUIRED_KEY, date).map(v -> Boolean.parseBoolean(v.value().trim())).orElse(false);
        if (required && bonds.findByEmployeeIdOrderByValidFromDesc(emp.getId()).stream().noneMatch(b -> b.covers(date, amount))) {
            throw new Errors.RuleViolation("NOT_BONDED", emp.getName() + " has no fidelity bond valid on " + date + " for at least "
                    + amount.toPlainString() + "; record the bond first");
        }
    }

    private static BondView view(FidelityBond b, Employee emp) {
        return new BondView(b.getPublicId(), emp.getEmployeeNo(), emp.getName(), b.getBondNo(), b.getIssuer(), b.getAmount(), b.getValidFrom(),
                b.getValidTo(), b.getStatus(), b.getCancelReason());
    }
}

@RestController
@RequestMapping("/api/v1/ar")
class FidelityBondController {

    private final FidelityBondService bonds;

    FidelityBondController(FidelityBondService bonds) {
        this.bonds = bonds;
    }

    record CancelBody(String reason) {
    }

    @GetMapping("/employees/{id}/bonds")
    public List<FidelityBondService.BondView> bonds(@PathVariable UUID id) {
        return bonds.list(id);
    }

    @PostMapping("/employees/{id}/bonds")
    public FidelityBondService.BondView add(@PathVariable UUID id, @RequestBody FidelityBondService.BondInput b) {
        return bonds.add(id, b);
    }

    @PostMapping("/bonds/{id}/cancel")
    public FidelityBondService.BondView cancel(@PathVariable UUID id, @RequestBody CancelBody b) {
        return bonds.cancel(id, b.reason());
    }
}

/** Bonds of accountable officers ending soon, so they are renewed before they lapse. */
@Configuration(proxyBeanMethods = false)
class FidelityBondAlerts {

    @Bean
    AlertSource fidelityBondAlert(JdbcClient jdbc) {
        return new AlertSource() {
            public String code() {
                return "AR_FIDELITY_BOND";
            }

            public String name() {
                return "Fidelity bonds ending";
            }

            public String description() {
                return "accountable officers' fidelity bonds that end within the chosen number of days";
            }

            public String permission() {
                return EmployeeAdvanceService.MANAGE;
            }

            public Integer defaultDays() {
                return 30;
            }

            public List<Item> items(LocalDate today, Integer withinDays) {
                return jdbc.sql("""
                        SELECT e.name, b.bond_no, b.valid_to FROM ar.fidelity_bond b JOIN ar.employee e ON e.id = b.employee_id
                        WHERE b.status = 'ACTIVE' AND b.valid_to BETWEEN :from AND :until
                          AND NOT EXISTS (SELECT 1 FROM ar.fidelity_bond n WHERE n.employee_id = b.employee_id AND n.status = 'ACTIVE' AND n.valid_from > b.valid_to)
                        ORDER BY b.valid_to, e.name""").param("from", today).param("until", today.plusDays(withinDays == null ? 30 : withinDays))
                        .query((rs, n) -> new Item(rs.getString(1) + ": bond " + rs.getString(2) + " ends " + rs.getObject(3, LocalDate.class), "/employee-receivables"))
                        .list();
            }
        };
    }
}
