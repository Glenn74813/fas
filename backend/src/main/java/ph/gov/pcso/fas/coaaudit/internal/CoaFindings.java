package ph.gov.pcso.fas.coaaudit.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.LockModeType;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.notifications.AlertSource;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.persistence.BaseEntity;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/** A COA audit recommendation and the status of its implementation (AAPSI). */
@Entity
@Table(name = "audit_recommendation", schema = "coa")
class AuditRecommendation extends BaseEntity {
    @Column(name = "audit_year", nullable = false, updatable = false)
    private int auditYear;
    @Column(name = "report_reference", nullable = false, length = 200)
    private String reportReference;
    @Column(name = "observation", nullable = false, length = 4000)
    private String observation;
    @Column(name = "recommendation", nullable = false, length = 4000)
    private String recommendation;
    @Column(name = "office_id")
    private Long officeId;
    @Column(name = "responsible", length = 300)
    private String responsible;
    @Column(name = "target_date")
    private LocalDate targetDate;
    @Column(name = "status", nullable = false, length = 20)
    private String status = "NOT_IMPLEMENTED";
    @Column(name = "action_taken", length = 4000)
    private String actionTaken;
    @Column(name = "reason", length = 2000)
    private String reason;
    @Column(name = "status_date")
    private LocalDate statusDate;
    @Column(name = "created_by", nullable = false, updatable = false)
    private long createdBy;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "updated_by")
    private Long updatedBy;
    @Column(name = "updated_at")
    private Instant updatedAt;

    protected AuditRecommendation() {
    }

    AuditRecommendation(int auditYear, long createdBy, Instant createdAt) {
        this.auditYear = auditYear;
        this.createdBy = createdBy;
        this.createdAt = createdAt;
    }

    void details(String reportReference, String observation, String recommendation, Long officeId, String responsible, LocalDate targetDate) {
        this.reportReference = reportReference;
        this.observation = observation;
        this.recommendation = recommendation;
        this.officeId = officeId;
        this.responsible = responsible;
        this.targetDate = targetDate;
    }

    void status(String status, String actionTaken, String reason, LocalDate on, long by, Instant at) {
        this.status = status;
        this.actionTaken = actionTaken;
        this.reason = reason;
        this.statusDate = on;
        this.updatedBy = by;
        this.updatedAt = at;
    }

    int getAuditYear() {
        return auditYear;
    }

    String getReportReference() {
        return reportReference;
    }

    String getObservation() {
        return observation;
    }

    String getRecommendation() {
        return recommendation;
    }

    Long getOfficeId() {
        return officeId;
    }

    String getResponsible() {
        return responsible;
    }

    LocalDate getTargetDate() {
        return targetDate;
    }

    String getStatus() {
        return status;
    }

    String getActionTaken() {
        return actionTaken;
    }

    String getReason() {
        return reason;
    }

    LocalDate getStatusDate() {
        return statusDate;
    }
}

/** A COA Notice of Suspension, Disallowance or Charge and its settlement. */
@Entity
@Table(name = "audit_notice", schema = "coa")
class AuditNotice extends BaseEntity {
    @Column(name = "notice_type", nullable = false, updatable = false, length = 12)
    private String noticeType;
    @Column(name = "notice_no", nullable = false, updatable = false, length = 60)
    private String noticeNo;
    @Column(name = "notice_date", nullable = false, updatable = false)
    private LocalDate noticeDate;
    @Column(name = "received_on", nullable = false, updatable = false)
    private LocalDate receivedOn;
    @Column(name = "transaction_ref", nullable = false, updatable = false, length = 200)
    private String transactionRef;
    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal amount;
    @Column(name = "reason", nullable = false, updatable = false, length = 4000)
    private String reason;
    @Column(name = "persons_liable", updatable = false, length = 2000)
    private String personsLiable;
    @Column(name = "response_due")
    private LocalDate responseDue;
    @Column(name = "status", nullable = false, length = 12)
    private String status = "OPEN";
    @Column(name = "settled_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal settledAmount = BigDecimal.ZERO;
    @Column(name = "closing_reference", length = 200)
    private String closingReference;
    @Column(name = "closed_on")
    private LocalDate closedOn;
    @Column(name = "remarks", length = 2000)
    private String remarks;
    @Column(name = "created_by", nullable = false, updatable = false)
    private long createdBy;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected AuditNotice() {
    }

    AuditNotice(String noticeType, String noticeNo, LocalDate noticeDate, LocalDate receivedOn, String transactionRef, BigDecimal amount, String reason,
            String personsLiable, LocalDate responseDue, long createdBy, Instant createdAt) {
        this.noticeType = noticeType;
        this.noticeNo = noticeNo;
        this.noticeDate = noticeDate;
        this.receivedOn = receivedOn;
        this.transactionRef = transactionRef;
        this.amount = amount;
        this.reason = reason;
        this.personsLiable = personsLiable;
        this.responseDue = responseDue;
        this.createdBy = createdBy;
        this.createdAt = createdAt;
    }

    private void requireOpen() {
        if (!"OPEN".equals(status) && !"APPEALED".equals(status)) {
            throw new Errors.Conflict("NOTICE_CLOSED", noticeNo + " is " + status);
        }
    }

    void appealed(LocalDate on, String reference) {
        requireOpen();
        status = "APPEALED";
        remarks = "Appealed " + on + ": " + reference;
    }

    /** A payment or restitution; the notice is settled once the whole amount is. */
    void settled(BigDecimal value, LocalDate on, String reference) {
        requireOpen();
        if (value.add(settledAmount).compareTo(amount) > 0) {
            throw new Errors.RuleViolation("OVER_SETTLED", "Only " + amount.subtract(settledAmount).toPlainString() + " is left to settle on " + noticeNo);
        }
        settledAmount = settledAmount.add(value);
        if (settledAmount.compareTo(amount) == 0) {
            status = "SETTLED";
            closingReference = reference;
            closedOn = on;
        }
    }

    /** The suspension is lifted after compliance, or the disallowance or charge is set aside on appeal. */
    void lifted(LocalDate on, String reference) {
        requireOpen();
        status = "LIFTED";
        closingReference = reference;
        closedOn = on;
    }

    String getNoticeType() {
        return noticeType;
    }

    String getNoticeNo() {
        return noticeNo;
    }

    LocalDate getNoticeDate() {
        return noticeDate;
    }

    LocalDate getReceivedOn() {
        return receivedOn;
    }

    String getTransactionRef() {
        return transactionRef;
    }

    BigDecimal getAmount() {
        return amount;
    }

    String getReason() {
        return reason;
    }

    String getPersonsLiable() {
        return personsLiable;
    }

    LocalDate getResponseDue() {
        return responseDue;
    }

    String getStatus() {
        return status;
    }

    BigDecimal getSettledAmount() {
        return settledAmount;
    }

    String getClosingReference() {
        return closingReference;
    }

    LocalDate getClosedOn() {
        return closedOn;
    }

    String getRemarks() {
        return remarks;
    }
}

interface AuditRecommendationRepository extends JpaRepository<AuditRecommendation, Long> {
    Optional<AuditRecommendation> findByPublicId(UUID id);

    @Query("select r from AuditRecommendation r where (:year is null or r.auditYear = :year) order by r.auditYear desc, r.id")
    List<AuditRecommendation> search(@Param("year") Integer year);
}

interface AuditNoticeRepository extends JpaRepository<AuditNotice, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select n from AuditNotice n where n.publicId = :id")
    Optional<AuditNotice> lockByPublicId(@Param("id") UUID id);

    boolean existsByNoticeTypeAndNoticeNo(String type, String no);

    List<AuditNotice> findAllByOrderByNoticeDateDescIdDesc();
}

/**
 * The status of implementation of COA audit recommendations (AAPSI) and the notices of suspension, disallowance and
 * charge (PD 1445; 2009 Revised Rules of Procedure of the COA). A suspension must be answered within 90 days of receipt
 * and a disallowance or charge can be appealed within 6 months; the response date is proposed from these and can be
 * changed.
 */
@Service
class CoaFindingsService {

    static final String MODULE = "coaaudit";
    static final String READ = "coa:findings:read";
    static final String MANAGE = "coa:findings:manage";
    static final List<String> STATUSES = List.of("NOT_IMPLEMENTED", "PARTIAL", "IMPLEMENTED", "NOT_APPLICABLE");
    static final List<String> TYPES = List.of("SUSPENSION", "DISALLOWANCE", "CHARGE");

    record RecommendationInput(Integer auditYear, String reportReference, String observation, String recommendation, UUID officeId, String responsible,
            LocalDate targetDate) {
    }

    record StatusInput(String status, String actionTaken, String reason, LocalDate date) {
    }

    record RecommendationView(UUID id, int auditYear, String reportReference, String observation, String recommendation, String officeCode,
            String officeName, String responsible, LocalDate targetDate, String status, String actionTaken, String reason, LocalDate statusDate,
            boolean overdue) {
    }

    record Summary(Integer auditYear, Map<String, Long> byStatus, long total, long overdue) {
    }

    record NoticeInput(String noticeType, String noticeNo, LocalDate noticeDate, LocalDate receivedOn, String transactionRef, BigDecimal amount,
            String reason, String personsLiable, LocalDate responseDue) {
    }

    record NoticeActionInput(String action, BigDecimal amount, LocalDate date, String reference) {
    }

    record NoticeView(UUID id, String noticeType, String noticeNo, LocalDate noticeDate, LocalDate receivedOn, String transactionRef, BigDecimal amount,
            String reason, String personsLiable, LocalDate responseDue, String status, BigDecimal settledAmount, BigDecimal balance, String closingReference,
            LocalDate closedOn, String remarks) {
    }

    private final AuditRecommendationRepository recommendations;
    private final AuditNoticeRepository notices;
    private final OrgDirectory org;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    CoaFindingsService(AuditRecommendationRepository recommendations, AuditNoticeRepository notices, OrgDirectory org, AccessGuard access,
            CurrentUser currentUser, BusinessClock clock, AuditTrail audit) {
        this.recommendations = recommendations;
        this.notices = notices;
        this.org = org;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    // --- recommendations (AAPSI) ---

    @Transactional(readOnly = true)
    public List<RecommendationView> recommendations(Integer year) {
        access.require(READ);
        var today = clock.today();
        return recommendations.search(year).stream().map(r -> view(r, today)).toList();
    }

    @Transactional(readOnly = true)
    public Summary summary(Integer year) {
        access.require(READ);
        var today = clock.today();
        var list = recommendations.search(year);
        var by = new LinkedHashMap<String, Long>();
        STATUSES.forEach(s -> by.put(s, list.stream().filter(r -> r.getStatus().equals(s)).count()));
        return new Summary(year, by, list.size(), list.stream().filter(r -> view(r, today).overdue()).count());
    }

    @Transactional
    public RecommendationView saveRecommendation(UUID id, RecommendationInput in) {
        access.require(MANAGE);
        if (in.auditYear() == null || in.auditYear() < 2000 || in.auditYear() > 2100) {
            throw new Errors.RuleViolation("INVALID_YEAR", "Give the year the audit covers");
        }
        if (blank(in.reportReference()) == null || blank(in.observation()) == null || blank(in.recommendation()) == null) {
            throw new Errors.RuleViolation("REQUIRED", "Give the audit report reference, the observation and the recommendation");
        }
        var office = in.officeId() == null ? null : org.unitOn(in.officeId(), clock.today()).orElseThrow(() -> new Errors.RuleViolation("UNKNOWN_OFFICE",
                "Choose an active office"));
        AuditRecommendation r;
        if (id == null) {
            r = new AuditRecommendation(in.auditYear(), currentUser.requireId(), Instant.from(clock.now()));
        } else {
            r = recommendations.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Recommendation"));
            if (r.getAuditYear() != in.auditYear()) {
                throw new Errors.RuleViolation("YEAR_FIXED", "The audit year of a recommendation cannot change");
            }
        }
        r.details(blank(in.reportReference()), blank(in.observation()), blank(in.recommendation()), office == null ? null : office.id(),
                blank(in.responsible()), in.targetDate());
        r = recommendations.save(r);
        audit.record(AuditEntry.of(MODULE, "recommendations", id == null ? "RECOMMENDATION_RECORDED" : "RECOMMENDATION_UPDATED")
                .object("AuditRecommendation", r.getPublicId().toString()).transactionRef(r.getReportReference()).build());
        return view(r, clock.today());
    }

    @Transactional
    public RecommendationView updateStatus(UUID id, StatusInput in) {
        access.require(MANAGE);
        var r = recommendations.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Recommendation"));
        var status = in.status() == null ? "" : in.status().trim().toUpperCase(Locale.ROOT);
        if (!STATUSES.contains(status)) {
            throw new Errors.RuleViolation("INVALID_STATUS", "The status is " + String.join(", ", STATUSES));
        }
        if (!status.equals("NOT_IMPLEMENTED") && blank(in.actionTaken()) == null) {
            throw new Errors.RuleViolation("REQUIRED", "Describe the management action taken");
        }
        if ((status.equals("NOT_IMPLEMENTED") || status.equals("PARTIAL") || status.equals("NOT_APPLICABLE")) && blank(in.reason()) == null) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Give the reason for partial or no implementation");
        }
        var before = r.getStatus();
        r.status(status, blank(in.actionTaken()), blank(in.reason()), in.date() == null ? clock.today() : in.date(), currentUser.requireId(),
                Instant.from(clock.now()));
        audit.record(AuditEntry.of(MODULE, "recommendations", "RECOMMENDATION_STATUS").object("AuditRecommendation", r.getPublicId().toString())
                .transactionRef(r.getReportReference()).before(Map.of("status", before)).after(Map.of("status", status)).build());
        return view(r, clock.today());
    }

    // --- notices of suspension, disallowance and charge ---

    @Transactional(readOnly = true)
    public List<NoticeView> notices() {
        access.require(READ);
        return notices.findAllByOrderByNoticeDateDescIdDesc().stream().map(CoaFindingsService::view).toList();
    }

    @Transactional
    public NoticeView recordNotice(NoticeInput in) {
        access.require(MANAGE);
        var type = in.noticeType() == null ? "" : in.noticeType().trim().toUpperCase(Locale.ROOT);
        if (!TYPES.contains(type)) {
            throw new Errors.RuleViolation("INVALID_TYPE", "The notice is a SUSPENSION, DISALLOWANCE or CHARGE");
        }
        if (blank(in.noticeNo()) == null || in.noticeDate() == null || blank(in.transactionRef()) == null || blank(in.reason()) == null) {
            throw new Errors.RuleViolation("REQUIRED", "Give the notice number and date, the transaction concerned and the reason");
        }
        if (in.amount() == null || in.amount().signum() <= 0 || in.amount().stripTrailingZeros().scale() > 2) {
            throw new Errors.RuleViolation("INVALID_AMOUNT", "Give the amount, a positive amount in centavos");
        }
        if (notices.existsByNoticeTypeAndNoticeNo(type, in.noticeNo().trim())) {
            throw new Errors.Conflict("NOTICE_EXISTS", "Notice " + in.noticeNo().trim() + " is already recorded");
        }
        var received = in.receivedOn() == null ? clock.today() : in.receivedOn();
        if (received.isBefore(in.noticeDate())) {
            throw new Errors.RuleViolation("INVALID_DATE", "The notice cannot be received before it is dated");
        }
        var due = in.responseDue() != null ? in.responseDue() : type.equals("SUSPENSION") ? received.plusDays(90) : received.plusMonths(6);
        var n = notices.save(new AuditNotice(type, in.noticeNo().trim(), in.noticeDate(), received, in.transactionRef().trim(), in.amount(), in.reason().trim(),
                blank(in.personsLiable()), due, currentUser.requireId(), Instant.from(clock.now())));
        audit.record(AuditEntry.of(MODULE, "notices", "COA_NOTICE_RECORDED").object("AuditNotice", type + " " + n.getNoticeNo())
                .severity(AuditEntry.Severity.HIGH).transactionRef(n.getTransactionRef()).after(Map.of("amount", n.getAmount().toPlainString())).build());
        return view(n);
    }

    /** {@code action}: APPEAL, SETTLE (with an amount) or LIFT. */
    @Transactional
    public NoticeView act(UUID id, NoticeActionInput in) {
        access.require(MANAGE);
        var n = notices.lockByPublicId(id).orElseThrow(() -> new Errors.NotFound("Notice"));
        var action = in.action() == null ? "" : in.action().trim().toUpperCase(Locale.ROOT);
        if (blank(in.reference()) == null) {
            throw new Errors.RuleViolation("REQUIRED", "Give the reference: the appeal, the official receipt or the notice of settlement");
        }
        var on = in.date() == null ? clock.today() : in.date();
        switch (action) {
            case "APPEAL" -> n.appealed(on, in.reference().trim());
            case "SETTLE" -> {
                if (in.amount() == null || in.amount().signum() <= 0 || in.amount().stripTrailingZeros().scale() > 2) {
                    throw new Errors.RuleViolation("INVALID_AMOUNT", "Give the amount settled");
                }
                n.settled(in.amount(), on, in.reference().trim());
            }
            case "LIFT" -> n.lifted(on, in.reference().trim());
            default -> throw new Errors.RuleViolation("INVALID_ACTION", "APPEAL, SETTLE or LIFT");
        }
        audit.record(AuditEntry.of(MODULE, "notices", "COA_NOTICE_" + action).object("AuditNotice", n.getNoticeType() + " " + n.getNoticeNo())
                .transactionRef(in.reference().trim()).after(Map.of("status", n.getStatus(), "settled", n.getSettledAmount().toPlainString())).build());
        return view(n);
    }

    private RecommendationView view(AuditRecommendation r, LocalDate today) {
        var office = r.getOfficeId() == null ? null : org.unit(r.getOfficeId()).orElse(null);
        var open = r.getStatus().equals("NOT_IMPLEMENTED") || r.getStatus().equals("PARTIAL");
        return new RecommendationView(r.getPublicId(), r.getAuditYear(), r.getReportReference(), r.getObservation(), r.getRecommendation(),
                office == null ? null : office.code(), office == null ? null : office.name(), r.getResponsible(), r.getTargetDate(), r.getStatus(),
                r.getActionTaken(), r.getReason(), r.getStatusDate(), open && r.getTargetDate() != null && r.getTargetDate().isBefore(today));
    }

    private static NoticeView view(AuditNotice n) {
        return new NoticeView(n.getPublicId(), n.getNoticeType(), n.getNoticeNo(), n.getNoticeDate(), n.getReceivedOn(), n.getTransactionRef(), n.getAmount(),
                n.getReason(), n.getPersonsLiable(), n.getResponseDue(), n.getStatus(), n.getSettledAmount(), n.getAmount().subtract(n.getSettledAmount()),
                n.getClosingReference(), n.getClosedOn(), n.getRemarks());
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}

@RestController
@RequestMapping("/api/v1/coa-findings")
class CoaFindingsController {

    private final CoaFindingsService findings;

    CoaFindingsController(CoaFindingsService findings) {
        this.findings = findings;
    }

    @GetMapping("/recommendations")
    public List<CoaFindingsService.RecommendationView> recommendations(@RequestParam(required = false) Integer year) {
        return findings.recommendations(year);
    }

    @GetMapping("/recommendations/summary")
    public CoaFindingsService.Summary summary(@RequestParam(required = false) Integer year) {
        return findings.summary(year);
    }

    @PostMapping("/recommendations")
    public CoaFindingsService.RecommendationView create(@RequestBody CoaFindingsService.RecommendationInput b) {
        return findings.saveRecommendation(null, b);
    }

    @PutMapping("/recommendations/{id}")
    public CoaFindingsService.RecommendationView update(@PathVariable UUID id, @RequestBody CoaFindingsService.RecommendationInput b) {
        return findings.saveRecommendation(id, b);
    }

    @PostMapping("/recommendations/{id}/status")
    public CoaFindingsService.RecommendationView status(@PathVariable UUID id, @RequestBody CoaFindingsService.StatusInput b) {
        return findings.updateStatus(id, b);
    }

    @GetMapping("/notices")
    public List<CoaFindingsService.NoticeView> notices() {
        return findings.notices();
    }

    @PostMapping("/notices")
    public CoaFindingsService.NoticeView record(@RequestBody CoaFindingsService.NoticeInput b) {
        return findings.recordNotice(b);
    }

    @PostMapping("/notices/{id}/actions")
    public CoaFindingsService.NoticeView act(@PathVariable UUID id, @RequestBody CoaFindingsService.NoticeActionInput b) {
        return findings.act(id, b);
    }
}

/** Recommendations past their target date and notices whose response is due soon. */
@Configuration(proxyBeanMethods = false)
class CoaFindingsAlerts {

    @Bean
    AlertSource coaRecommendationAlert(JdbcClient jdbc) {
        return new AlertSource() {
            public String code() {
                return "COA_RECOMMENDATION_DUE";
            }

            public String name() {
                return "COA recommendations due";
            }

            public String description() {
                return "audit recommendations not fully implemented whose target date falls within the chosen number of days or has passed";
            }

            public String permission() {
                return CoaFindingsService.READ;
            }

            public Integer defaultDays() {
                return 15;
            }

            public List<Item> items(LocalDate today, Integer withinDays) {
                return jdbc.sql("""
                        SELECT audit_year, report_reference, target_date FROM coa.audit_recommendation
                        WHERE status IN ('NOT_IMPLEMENTED', 'PARTIAL') AND target_date <= :until ORDER BY target_date, id""")
                        .param("until", today.plusDays(withinDays == null ? 15 : withinDays))
                        .query((rs, n) -> new Item("CY " + rs.getInt(1) + " " + rs.getString(2) + ": target " + rs.getObject(3, LocalDate.class), "/coa-findings"))
                        .list();
            }
        };
    }

    @Bean
    AlertSource coaNoticeAlert(JdbcClient jdbc) {
        return new AlertSource() {
            public String code() {
                return "COA_NOTICE_DUE";
            }

            public String name() {
                return "COA notices to answer";
            }

            public String description() {
                return "notices of suspension, disallowance or charge still open whose response or appeal period ends within the chosen number of days";
            }

            public String permission() {
                return CoaFindingsService.READ;
            }

            public Integer defaultDays() {
                return 15;
            }

            public List<Item> items(LocalDate today, Integer withinDays) {
                return jdbc.sql("""
                        SELECT notice_type, notice_no, response_due FROM coa.audit_notice
                        WHERE status = 'OPEN' AND response_due <= :until ORDER BY response_due, id""")
                        .param("until", today.plusDays(withinDays == null ? 15 : withinDays))
                        .query((rs, n) -> new Item("Notice of " + rs.getString(1).toLowerCase(Locale.ROOT) + " " + rs.getString(2) + ": answer by "
                                + rs.getObject(3, LocalDate.class), "/coa-findings"))
                        .list();
            }
        };
    }
}
