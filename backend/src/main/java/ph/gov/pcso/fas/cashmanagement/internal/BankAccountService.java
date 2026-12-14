package ph.gov.pcso.fas.cashmanagement.internal;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.ChartApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.cashmanagement.BankAccountDirectory;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Bank accounts and their fund and GL cash account (TOR 10.1.15, 10.2.2). Opening and closing an account are approved
 * through {@value #WORKFLOW}. Each bank account posts to its own detail GL account, so the GL balance of that account
 * is the bank account's book balance (G §5, bank reconciliation).
 */
@Service
class BankAccountService implements BankAccountDirectory {

    static final String READ = "cash:bank:read";
    static final String MANAGE = "cash:bank:manage";
    static final String WORKFLOW = "CASH_BANK_ACCOUNT";
    private static final Pattern CODE = Pattern.compile("[A-Z0-9][A-Z0-9_\\-]{1,29}");

    private final BankAccountRepository accounts;
    private final BankAccountRequestRepository requests;
    private final ChartApi chart;
    private final OrgDirectory org;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final ObjectMapper json;
    private final ph.gov.pcso.fas.accounting.LedgerApi ledger;
    private final ph.gov.pcso.fas.accounting.ForeignExchangeApi fx;

    BankAccountService(ph.gov.pcso.fas.accounting.ForeignExchangeApi fx, BankAccountRepository accounts, BankAccountRequestRepository requests, ChartApi chart, OrgDirectory org,
            WorkflowApi workflow, AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit,
            ObjectMapper json, ph.gov.pcso.fas.accounting.LedgerApi ledger) {
        this.fx = fx;
        this.ledger = ledger;
        this.accounts = accounts;
        this.requests = requests;
        this.chart = chart;
        this.org = org;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
        this.json = json;
    }

    /** @param currency PHP (or blank) or the foreign currency of a foreign-currency deposit account (TOR 1.14) */
    record Spec(String code, String bankName, String branch, String accountName, String accountNumber, String accountType,
            String fundCode, UUID orgUnitId, String glAccountCode, String currency) {

        Spec(String code, String bankName, String branch, String accountName, String accountNumber, String accountType, String fundCode,
                UUID orgUnitId, String glAccountCode) {
            this(code, bankName, branch, accountName, accountNumber, accountType, fundCode, orgUnitId, glAccountCode, null);
        }
    }

    record View(UUID id, String code, String bankName, String branch, String accountName, String accountNumberMasked,
            String accountType, String fundCode, String orgUnitCode, String glAccountCode, String status, String currency) {
    }

    record RequestView(UUID id, String code, String kind, String status, String reason, java.time.Instant requestedAt) {
    }

    @Transactional(readOnly = true)
    public List<View> list() {
        var visible = access.requireAny(READ);
        return accounts.findAllByOrderByCodeAsc().stream().filter(a -> visible.allows(a.getOrgUnitId(), a.getFundCode())).map(this::view).toList();
    }

    @Transactional(readOnly = true)
    public List<RequestView> pending() {
        var visible = access.requireAny(READ);
        return requests.findByStatusOrderByRequestedAtAsc(BankAccountRequest.Status.PENDING_APPROVAL).stream()
                .filter(r -> visible.everything() || requestVisible(r, visible))
                .map(r -> new RequestView(r.getPublicId(), r.getBankAccountCode(), r.getKind().name(), r.getStatus().name(),
                        r.getReason(), r.getRequestedAt())).toList();
    }

    /** A request's office: the account's for a closing, the requested account's for an opening (Inc 164). */
    private boolean requestVisible(BankAccountRequest r, ph.gov.pcso.fas.shared.security.DataScope visible) {
        if (r.getKind() == BankAccountRequest.Kind.CLOSE) {
            return accounts.findByCode(r.getBankAccountCode()).map(a -> visible.allows(a.getOrgUnitId(), a.getFundCode())).orElse(false);
        }
        var s = fromJson(r.getPayloadJson());
        var unit = s.orgUnitId() == null ? null : org.unitOn(s.orgUnitId(), clock.today()).map(OrgDirectory.UnitRef::id).orElse(null);
        return visible.allows(unit, s.fundCode());
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<BankAccountRef> find(UUID id) {
        return accounts.findByPublicId(id).map(BankAccountService::ref);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<BankAccountRef> findByCode(String code) {
        return accounts.findByCode(code).map(BankAccountService::ref);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<BankAccountRef> findById(long id) {
        return accounts.findById(id).map(BankAccountService::ref);
    }

    @Override
    @Transactional(readOnly = true)
    public List<BankAccountRef> all() {
        return accounts.findAll().stream().map(BankAccountService::ref).sorted(java.util.Comparator.comparing(BankAccountRef::code)).toList();
    }

    static BankAccountRef ref(BankAccount a) {
        return new BankAccountRef(a.getId(), a.getPublicId(), a.getCode(), a.getBankName(), a.getAccountName(),
                a.getAccountNumber(), a.getFundCode(), a.getOrgUnitId(), a.getGlAccountCode(), a.active(), a.getCurrencyCode());
    }

    @Transactional
    public RequestView requestOpen(Spec in, String reason) {
        access.requireAny(MANAGE);
        var s = normalize(in);
        validate(s);
        access.require(MANAGE, AccessGuard.Scope.of(org.unitOn(s.orgUnitId(), clock.today()).orElseThrow().id(), s.fundCode()));
        if (accounts.findByCode(s.code()).isPresent() || requests.existsByBankAccountCodeAndStatus(s.code(),
                BankAccountRequest.Status.PENDING_APPROVAL)) {
            throw new Errors.Conflict("BANK_ACCOUNT_EXISTS", "Bank account " + s.code() + " exists or has a pending request");
        }
        return submit(s.code(), BankAccountRequest.Kind.OPEN, toJson(s), reason, "Open bank account " + s.code() + " ("
                + s.bankName() + ", " + s.fundCode() + ")");
    }

    @Transactional
    public RequestView requestClose(String code, String reason) {
        access.requireAny(MANAGE);
        var a = accounts.findByCode(code).orElseThrow(() -> new Errors.NotFound("Bank account " + code));
        access.requireRecord(MANAGE, a.getOrgUnitId(), a.getFundCode(), "Bank account " + code);
        if (!a.active()) {
            throw new Errors.Conflict("BANK_ACCOUNT_CLOSED", "Bank account " + code + " is already closed");
        }
        // A balance left in the books (which includes checks issued but not yet presented) must be transferred or
        // cleared first; an account is closed only when it holds nothing.
        var balance = ledger.bookBalance(a.getGlAccountCode(), a.getFundCode());
        if (balance != null && balance.signum() != 0) {
            throw new Errors.RuleViolation("BANK_ACCOUNT_HAS_BALANCE", "Bank account " + code + " still has a book balance of "
                    + String.format("%,.2f", balance) + "; transfer it or clear the outstanding checks before closing the account");
        }
        return submit(code, BankAccountRequest.Kind.CLOSE, "{}", reason, "Close bank account " + code);
    }

    private RequestView submit(String code, BankAccountRequest.Kind kind, String payload, String reason, String summary) {
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "A reason is required");
        }
        var r = requests.save(new BankAccountRequest(code, kind, payload, reason.trim(), currentUser.requireId(), clock.now()));
        audit.record(AuditEntry.of("cashmanagement", "bank", "BANK_ACCOUNT_" + kind.name() + "_REQUESTED").object("BankAccount", code)
                .severity(AuditEntry.Severity.MEDIUM).reason(reason).build());
        workflow.start(new WorkflowApi.StartRequest(WORKFLOW, r.getPublicId().toString(), summary, null, null, null, null, Set.of()));
        return new RequestView(r.getPublicId(), code, kind.name(), r.getStatus().name(), r.getReason(), r.getRequestedAt());
    }

    @Transactional
    void complete(WorkflowEvents.InstanceCompleted e) {
        var r = requests.findByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        switch (e.outcome()) {
            case APPROVED -> {
                if (r.getKind() == BankAccountRequest.Kind.OPEN) {
                    var s = fromJson(r.getPayloadJson());
                    validate(s);
                    var unit = org.unitOn(s.orgUnitId(), clock.today()).orElseThrow();
                    accounts.save(new BankAccount(s.code(), s.bankName(), s.branch(), s.accountName(), s.accountNumber(),
                            s.accountType(), s.fundCode(), unit.id(), s.glAccountCode(), clock.now()).currency(s.currency()));
                } else {
                    accounts.findByCode(r.getBankAccountCode()).orElseThrow().close();
                }
                r.decide(BankAccountRequest.Status.APPLIED, e.actorUserId(), clock.now());
                audit.record(AuditEntry.of("cashmanagement", "bank", "BANK_ACCOUNT_" + r.getKind().name() + "ED")
                        .object("BankAccount", r.getBankAccountCode()).severity(AuditEntry.Severity.HIGH).build());
            }
            case REJECTED, RETURNED -> r.decide(BankAccountRequest.Status.REJECTED, e.actorUserId(), clock.now());
            case CANCELLED -> r.decide(BankAccountRequest.Status.WITHDRAWN, null, clock.now());
        }
    }

    private static Spec normalize(Spec s) {
        return new Spec(upper(s.code()), trim(s.bankName()), trim(s.branch()), trim(s.accountName()),
                s.accountNumber() == null ? null : s.accountNumber().replaceAll("[\\s-]", ""), upper(s.accountType()),
                upper(s.fundCode()), s.orgUnitId(), upper(s.glAccountCode()), upper(s.currency()));
    }

    private void validate(Spec s) {
        if (s.code() == null || !CODE.matcher(s.code()).matches()) {
            throw new Errors.RuleViolation("INVALID_CODE", "Bank account codes are 2-30 characters: A-Z, 0-9, '_' and '-'");
        }
        if (s.bankName() == null || s.accountName() == null || s.accountNumber() == null || !s.accountNumber().matches("[0-9A-Za-z]{4,40}")) {
            throw new Errors.RuleViolation("INVALID_BANK_ACCOUNT", "Bank, account name and an account number of 4-40 letters or digits are required");
        }
        if (!"CURRENT".equals(s.accountType()) && !"SAVINGS".equals(s.accountType())) {
            throw new Errors.RuleViolation("INVALID_TYPE", "Account type must be CURRENT or SAVINGS");
        }
        if (s.fundCode() == null || !org.fundIsActive(s.fundCode())) {
            throw new Errors.RuleViolation("UNKNOWN_FUND", "Unknown or inactive fund " + s.fundCode());
        }
        if (s.orgUnitId() == null || org.unitOn(s.orgUnitId(), clock.today()).isEmpty()) {
            throw new Errors.RuleViolation("UNKNOWN_ORG_UNIT", "Choose the office that owns the account");
        }
        if (accounts.existsByBankNameAndAccountNumber(s.bankName(), s.accountNumber())) {
            throw new Errors.Conflict("BANK_ACCOUNT_NUMBER_EXISTS", "Account " + s.accountNumber() + " at " + s.bankName()
                    + " is already registered");
        }
        var gl = s.glAccountCode() == null ? Optional.<ChartApi.AccountRef>empty() : chart.account(s.glAccountCode(), clock.today());
        if (gl.isEmpty() || !gl.get().type().equals("ASSET") || !gl.get().postable() || !gl.get().active()) {
            throw new Errors.RuleViolation("INVALID_GL_ACCOUNT", "The GL account must be an active detail ASSET (cash in bank) account");
        }
        var currency = fx.foreignCurrency(s.currency()); // an active currency, or null for pesos
        if (currency != null) {
            // a foreign-currency account posts to its own GL account, so its foreign balance is the account's (PAS 21.23 revaluation)
            var shared = accounts.findAll().stream().filter(a -> a.getGlAccountCode().equals(s.glAccountCode()) && a.getFundCode().equals(s.fundCode())
                    && !a.getCurrencyCode().equals(currency)).findFirst();
            if (shared.isPresent()) {
                throw new Errors.RuleViolation("GL_ACCOUNT_CURRENCY", "GL account " + s.glAccountCode() + " already holds " + shared.get().getCurrencyCode()
                        + " bank account " + shared.get().getCode() + "; a " + currency + " account needs its own GL account");
            }
        }
    }

    private View view(BankAccount a) {
        var number = a.getAccountNumber();
        var masked = number.length() <= 4 ? "****" : "*".repeat(Math.min(8, number.length() - 4)) + number.substring(number.length() - 4);
        return new View(a.getPublicId(), a.getCode(), a.getBankName(), a.getBranch(), a.getAccountName(), masked, a.getAccountType(),
                a.getFundCode(), org.unit(a.getOrgUnitId()).map(OrgDirectory.UnitRef::code).orElse(null), a.getGlAccountCode(),
                a.getStatus(), a.getCurrencyCode());
    }

    private String toJson(Spec s) {
        try {
            return json.writeValueAsString(s);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private Spec fromJson(String s) {
        try {
            return json.readValue(s, Spec.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String trim(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String upper(String s) {
        return s == null || s.isBlank() ? null : s.trim().toUpperCase();
    }
}
