package ph.gov.pcso.fas.procurement.internal;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.persistence.BaseEntity;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Certificates of Non-Availability of Stock (CNAS) received from the Procurement Service - DBM. PCSO asks PS-DBM for
 * common-use supplies by Agency Procurement Request (APR); for the items PS-DBM's depots cannot supply it issues a CNAS,
 * which lets PCSO buy them through another mode of procurement (RA 12009 and its IRR). The certificate is recorded
 * against the approved PR whose lines it covers, with PS-DBM's numbers, and printed as PCSO's file copy.
 */
@Service
class CnasService {

    private final CnasRepository certificates;
    private final PurchaseRequestRepository requests;
    private final OrgDirectory org;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    CnasService(CnasRepository certificates, PurchaseRequestRepository requests, OrgDirectory org, AccessGuard access, CurrentUser currentUser,
            BusinessClock clock, AuditTrail audit) {
        this.certificates = certificates;
        this.requests = requests;
        this.org = org;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    record LineInput(UUID prLineId, BigDecimal quantity, String remarks) {
    }

    record CnasInput(UUID prId, String cnasNo, LocalDate issuedOn, String aprNo, LocalDate aprDate, String certifiedBy, String remarks, List<LineInput> lines) {
    }

    record LineView(int lineNo, UUID prLineId, String itemCode, String description, String unit, BigDecimal quantity, String remarks) {
    }

    record CnasView(UUID id, String cnasNo, LocalDate issuedOn, String aprNo, LocalDate aprDate, UUID prId, String prNo, String endUser, String certifiedBy,
            String remarks, List<LineView> lines) {
    }

    @Transactional
    public CnasView record(CnasInput in) {
        access.requireAny(CanvassService.MANAGE);
        var pr = requests.findByPublicId(in.prId() == null ? new UUID(0, 0) : in.prId()).orElseThrow(() -> new Errors.NotFound("Purchase request"));
        access.requireRecord(CanvassService.MANAGE, pr.getOrgUnitId(), pr.getFundCode(), "Purchase request");
        if (pr.getStatus() != PurchaseRequest.Status.APPROVED && pr.getStatus() != PurchaseRequest.Status.COMPLETED) {
            throw new Errors.RuleViolation("PR_NOT_APPROVED", "A CNAS is recorded against an approved purchase request; " + pr.getPrNo() + " is "
                    + pr.getStatus().name().toLowerCase(java.util.Locale.ROOT));
        }
        var no = text(in.cnasNo(), "the CNAS number", 50).toUpperCase(java.util.Locale.ROOT);
        if (certificates.findByCnasNo(no).isPresent()) {
            throw new Errors.Conflict("CNAS_EXISTS", "CNAS " + no + " is already recorded");
        }
        var apr = text(in.aprNo(), "the APR number", 50).toUpperCase(java.util.Locale.ROOT);
        if (in.issuedOn() == null || in.aprDate() == null) {
            throw new Errors.RuleViolation("REQUIRED", "Give the dates of the APR and of the certificate");
        }
        if (in.issuedOn().isBefore(in.aprDate()) || in.issuedOn().isAfter(clock.today())) {
            throw new Errors.RuleViolation("INVALID_DATE", "The certificate is dated between the APR date and today");
        }
        if (in.lines() == null || in.lines().isEmpty()) {
            throw new Errors.RuleViolation("REQUIRED", "List the PR items the certificate covers");
        }
        var c = new Cnas(no, in.issuedOn(), apr, in.aprDate(), pr.getId(), blank(in.certifiedBy()), blank(in.remarks()), currentUser.requireId(), clock.now());
        var seen = new HashSet<Long>();
        int n = 0;
        for (var l : in.lines()) {
            var line = pr.getLines().stream().filter(x -> x.getPublicId().equals(l.prLineId())).findFirst()
                    .orElseThrow(() -> new Errors.RuleViolation("UNKNOWN_LINE", "Choose the items from " + pr.getPrNo()));
            if (!seen.add(line.getId())) {
                throw new Errors.RuleViolation("DUPLICATE_LINE", "Item " + line.getLineNo() + " is listed twice");
            }
            var qty = l.quantity() == null ? line.getQuantity() : l.quantity();
            if (qty.signum() <= 0 || qty.compareTo(line.getQuantity()) > 0) {
                throw new Errors.RuleViolation("INVALID_QUANTITY", "Item " + line.getLineNo() + ": the quantity is more than nil and at most the "
                        + line.getQuantity().stripTrailingZeros().toPlainString() + " requested");
            }
            c.add(++n, line.getId(), qty, l.remarks() == null || l.remarks().isBlank() ? "Not available" : l.remarks().trim());
        }
        c = certificates.save(c);
        audit.record(AuditEntry.of(Proc.MODULE, "cnas", "CNAS_RECORDED").object("CNAS", no)
                .after(Map.of("prNo", String.valueOf(pr.getPrNo()), "aprNo", apr, "items", n)).build());
        return view(c);
    }

    @Transactional(readOnly = true)
    public CnasView get(UUID id) {
        access.requireAny(Proc.READ);
        var c = certificates.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("CNAS"));
        var pr = requests.findById(c.getPrId()).orElseThrow();
        access.requireRecord(Proc.READ, pr.getOrgUnitId(), pr.getFundCode(), "CNAS"); // placed by its PR (Inc 166)
        return view(c);
    }

    /** Certificates dated in the period, newest first; or those of one PR. */
    @Transactional(readOnly = true)
    public List<CnasView> list(UUID prId, LocalDate from, LocalDate to) {
        var visible = access.requireAny(Proc.READ);
        if (prId != null) {
            var pr = requests.findByPublicId(prId).orElseThrow(() -> new Errors.NotFound("Purchase request"));
            access.requireRecord(Proc.READ, pr.getOrgUnitId(), pr.getFundCode(), "Purchase request");
            return certificates.findByPrIdOrderByIssuedOnDesc(pr.getId()).stream().map(this::view).toList();
        }
        var end = to == null ? clock.today() : to;
        var start = from == null ? end.withDayOfYear(1) : from;
        var prOffice = new java.util.HashMap<Long, Boolean>();
        return certificates.findByIssuedOnBetweenOrderByIssuedOnDescIdDesc(start, end).stream()
                .filter(c -> visible.everything() || prOffice.computeIfAbsent(c.getPrId(), k -> requests.findById(k)
                        .map(p -> visible.allows(p.getOrgUnitId(), p.getFundCode())).orElse(false)))
                .map(this::view).toList();
    }

    private CnasView view(Cnas c) {
        var pr = requests.findById(c.getPrId()).orElseThrow();
        var lines = new ArrayList<LineView>();
        for (var l : c.getLines()) {
            var p = pr.getLines().stream().filter(x -> x.getId().equals(l.getPrLineId())).findFirst().orElseThrow();
            lines.add(new LineView(l.getLineNo(), p.getPublicId(), p.getItemCode(), p.getDescription(), p.getUnit(), l.getQuantity(), l.getRemarks()));
        }
        var unit = org.unit(pr.getOrgUnitId()).map(OrgDirectory.UnitRef::name).orElse(null);
        return new CnasView(c.getPublicId(), c.getCnasNo(), c.getIssuedOn(), c.getAprNo(), c.getAprDate(), pr.getPublicId(), pr.getPrNo(), unit,
                c.getCertifiedBy(), c.getRemarks(), lines);
    }

    private static String text(String s, String what, int max) {
        if (s == null || s.isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", "Give " + what);
        }
        if (s.trim().length() > max) {
            throw new Errors.RuleViolation("TOO_LONG", what.substring(0, 1).toUpperCase(java.util.Locale.ROOT) + what.substring(1) + ": up to " + max
                    + " characters");
        }
        return s.trim();
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}

@RestController
@RequestMapping("/api/v1/procurement/cnas")
class CnasController {

    private final CnasService service;

    CnasController(CnasService service) {
        this.service = service;
    }

    @PostMapping
    public CnasService.CnasView record(@RequestBody CnasService.CnasInput b) {
        return service.record(b);
    }

    @GetMapping
    public List<CnasService.CnasView> list(@RequestParam(required = false) UUID prId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return service.list(prId, from, to);
    }

    @GetMapping("/{id}")
    public CnasService.CnasView get(@PathVariable UUID id) {
        return service.get(id);
    }
}

/** A CNAS received from PS-DBM (see {@link CnasService}). */
@Entity
@Table(name = "cnas", schema = "procurement")
class Cnas extends BaseEntity {

    @Column(name = "cnas_no", nullable = false, updatable = false, length = 50)
    private String cnasNo;
    @Column(name = "issued_on", nullable = false, updatable = false)
    private LocalDate issuedOn;
    @Column(name = "apr_no", nullable = false, updatable = false, length = 50)
    private String aprNo;
    @Column(name = "apr_date", nullable = false, updatable = false)
    private LocalDate aprDate;
    @Column(name = "pr_id", nullable = false, updatable = false)
    private long prId;
    @Column(name = "certified_by", updatable = false, length = 300)
    private String certifiedBy;
    @Column(name = "remarks", updatable = false, length = 1000)
    private String remarks;
    @Column(name = "created_by", nullable = false, updatable = false)
    private long createdBy;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @OneToMany(mappedBy = "cnas", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    @OrderBy("lineNo")
    private List<CnasLine> lines = new ArrayList<>();

    protected Cnas() {
    }

    Cnas(String cnasNo, LocalDate issuedOn, String aprNo, LocalDate aprDate, long prId, String certifiedBy, String remarks, long by, Instant now) {
        this.cnasNo = cnasNo;
        this.issuedOn = issuedOn;
        this.aprNo = aprNo;
        this.aprDate = aprDate;
        this.prId = prId;
        this.certifiedBy = certifiedBy;
        this.remarks = remarks;
        this.createdBy = by;
        this.createdAt = now;
    }

    void add(int lineNo, long prLineId, BigDecimal qty, String remarks) {
        lines.add(new CnasLine(this, lineNo, prLineId, qty, remarks));
    }

    String getCnasNo() {
        return cnasNo;
    }

    LocalDate getIssuedOn() {
        return issuedOn;
    }

    String getAprNo() {
        return aprNo;
    }

    LocalDate getAprDate() {
        return aprDate;
    }

    long getPrId() {
        return prId;
    }

    String getCertifiedBy() {
        return certifiedBy;
    }

    String getRemarks() {
        return remarks;
    }

    List<CnasLine> getLines() {
        return lines;
    }
}

@Entity
@Table(name = "cnas_line", schema = "procurement")
class CnasLine {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "cnas_id", nullable = false, updatable = false)
    private Cnas cnas;
    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;
    @Column(name = "pr_line_id", nullable = false, updatable = false)
    private long prLineId;
    @Column(name = "quantity", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal quantity;
    @Column(name = "remarks", nullable = false, updatable = false, length = 300)
    private String remarks;

    protected CnasLine() {
    }

    CnasLine(Cnas cnas, int lineNo, long prLineId, BigDecimal quantity, String remarks) {
        this.cnas = cnas;
        this.lineNo = lineNo;
        this.prLineId = prLineId;
        this.quantity = quantity;
        this.remarks = remarks;
    }

    int getLineNo() {
        return lineNo;
    }

    long getPrLineId() {
        return prLineId;
    }

    BigDecimal getQuantity() {
        return quantity;
    }

    String getRemarks() {
        return remarks;
    }
}

interface CnasRepository extends JpaRepository<Cnas, Long> {

    Optional<Cnas> findByPublicId(UUID id);

    Optional<Cnas> findByCnasNo(String cnasNo);

    List<Cnas> findByPrIdOrderByIssuedOnDesc(long prId);

    List<Cnas> findByIssuedOnBetweenOrderByIssuedOnDescIdDesc(LocalDate from, LocalDate to);
}
