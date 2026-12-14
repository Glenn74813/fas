package ph.gov.pcso.fas.cashmanagement.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * The investments register (GAM Vol. I ch. 9): cash placed in time deposits, treasury bills and bonds. A placement is
 * recorded from the bank account the cash leaves and approved by the treasurer ({@value #WORKFLOW}); approval posts
 * Dr the investment account / Cr the bank account's cash account. The investment account follows its PFRS 9
 * classification (¶4.1.1-4.1.5): at amortised cost {@code INVESTMENT/<kind>}, at fair value through other comprehensive
 * income {@code INVESTMENT/FVOCI}, through profit or loss {@code INVESTMENT/FVTPL}.
 *
 * <p>Interest is recognised by the effective interest method (PFRS 9 ¶5.4.1): the effective rate is the one that brings
 * the cost to the face value at maturity, with the nominal (coupon) interest on the face value accruing over the term
 * ({@link #effectiveRate}). Each month-end posts the interest income at the effective rate on the amortised cost, Dr
 * {@code INVESTMENT/INTEREST_RECEIVABLE} for the coupon part, and the difference to the investment account (the discount
 * or premium amortised) / Cr {@code INVESTMENT/INTEREST_INCOME}; actual days over 365. When cost equals face value the
 * effective rate is the nominal rate and nothing is amortised. A credit-impaired investment (stage 3) earns interest on
 * its amortised cost net of the loss allowance (¶5.4.1(b)). At maturity the proceeds received are recorded: Dr the bank
 * account / Cr the investment at its carrying amount, the interest accrued, and interest income for the rest; the fair
 * value reserve of an FVOCI investment is reclassified to profit or loss (¶5.7.10) and any loss allowance released.
 */
@Service
class Investments {

    static final String WORKFLOW = "CASH_INVESTMENT";
    static final String EVENT = "INVESTMENT";
    static final String MANAGE = "cash:transfer:request";
    private static final Set<String> KINDS = Set.of("TIME_DEPOSIT", "TREASURY_BILL", "TREASURY_BOND", "OTHER");
    static final Set<String> KINDS_ALL = KINDS;

    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;
    private final WorkflowApi workflow;
    private final PostingApi posting;
    private final AccountDetermination rules;
    private final OrgDirectory org;

    Investments(JdbcClient jdbc, AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit, WorkflowApi workflow, PostingApi posting,
            AccountDetermination rules, OrgDirectory org) {
        this.jdbc = jdbc;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
        this.workflow = workflow;
        this.posting = posting;
        this.rules = rules;
        this.org = org;
    }

    static final Set<String> CLASSIFICATIONS = Set.of("AMORTISED_COST", "FVOCI", "FVTPL");

    /**
     * {@code annualRate}: the nominal (coupon) rate on the face value, % a year (0 for a treasury bill bought at a
     * discount). {@code classification} (default amortised cost) and the {@code businessModel} that supports it (PFRS 9
     * ¶4.1.2: held to collect contractual cash flows that are solely payments of principal and interest).
     */
    record PlaceInput(String kind, String issuer, String reference, String bankAccountCode, BigDecimal faceValue, BigDecimal cost, BigDecimal annualRate,
            LocalDate placedOn, LocalDate maturesOn, String classification, String businessModel) {

        PlaceInput(String kind, String issuer, String reference, String bankAccountCode, BigDecimal faceValue, BigDecimal cost, BigDecimal annualRate,
                LocalDate placedOn, LocalDate maturesOn) {
            this(kind, issuer, reference, bankAccountCode, faceValue, cost, annualRate, placedOn, maturesOn, null, null);
        }
    }

    record MatureInput(LocalDate maturedOn, BigDecimal proceeds) {
    }

    record InvestmentView(UUID id, String kind, String issuer, String reference, String bankAccount, String fundCode, BigDecimal faceValue, BigDecimal cost,
            BigDecimal annualRate, LocalDate placedOn, LocalDate maturesOn, String status, LocalDate accruedTo, BigDecimal accruedInterest, BigDecimal proceeds,
            LocalDate maturedOn, boolean mine, String decisionReason, String classification, String businessModel, BigDecimal effectiveRate,
            BigDecimal amortisation, BigDecimal fairValueAdjustment, BigDecimal carryingAmount, BigDecimal eclAllowance, int eclStage, BigDecimal fairValue,
            LocalDate fairValueOn, Integer fairValueLevel) {
    }

    /** One month of the effective interest schedule (PFRS 9 Appendix A). */
    record ScheduleRow(LocalDate from, LocalDate to, int days, BigDecimal opening, BigDecimal income, BigDecimal coupon, BigDecimal amortisation,
            BigDecimal closing) {
    }

    @Transactional(readOnly = true)
    public List<InvestmentView> list(String status) {
        var visible = access.requireAny("cash:report:read");
        var office = ph.gov.pcso.fas.shared.security.OfficeFilter.of(visible, "b.org_unit_id", "b.fund_code", "inv"); // by the bank account (Inc 164)
        var s = status == null || status.isBlank() ? null : status.trim().toUpperCase();
        return jdbc.sql(SELECT + " WHERE (:s IS NULL OR i.status = :s) AND " + office.sql() + " ORDER BY i.matures_on, i.id").params(office.params())
                .param("s", new SqlParameterValue(java.sql.Types.NVARCHAR, s))
                .query((rs, n) -> view(rs)).list();
    }

    @Transactional
    public InvestmentView place(PlaceInput in) {
        access.requireAny(MANAGE);
        var kind = in.kind() == null ? "" : in.kind().trim().toUpperCase();
        if (!KINDS.contains(kind)) {
            throw new Errors.RuleViolation("KIND", "The kind is TIME_DEPOSIT, TREASURY_BILL, TREASURY_BOND or OTHER");
        }
        if (blank(in.issuer()) || blank(in.reference())) {
            throw new Errors.RuleViolation("REQUIRED", "Give the issuer (bank or Bureau of the Treasury) and the certificate or confirmation number");
        }
        if (in.cost() == null || in.cost().signum() <= 0 || in.faceValue() == null || in.faceValue().signum() <= 0) {
            throw new Errors.RuleViolation("AMOUNT", "Give the face value and what was paid (both above zero)");
        }
        if (in.annualRate() == null || in.annualRate().signum() < 0 || in.annualRate().compareTo(BigDecimal.valueOf(100)) >= 0) {
            throw new Errors.RuleViolation("RATE_INVALID", "Give the interest or yield as a percentage a year");
        }
        var classification = in.classification() == null || in.classification().isBlank() ? "AMORTISED_COST"
                : in.classification().trim().toUpperCase(java.util.Locale.ROOT);
        if (!CLASSIFICATIONS.contains(classification)) {
            throw new Errors.RuleViolation("CLASSIFICATION", "Classify it at amortised cost, at fair value through other comprehensive income, or at fair value "
                    + "through profit or loss (PFRS 9 ¶4.1.1)");
        }
        if (!"FVTPL".equals(classification) && blank(in.businessModel()) && !"AMORTISED_COST".equals(classification)) {
            throw new Errors.RuleViolation("BUSINESS_MODEL", "Give the business model that supports the classification: held to collect and sell, with cash "
                    + "flows that are solely principal and interest (PFRS 9 ¶4.1.2A)");
        }
        var placed = in.placedOn() == null ? clock.today() : in.placedOn();
        if (in.maturesOn() == null || !in.maturesOn().isAfter(placed)) {
            throw new Errors.RuleViolation("MATURITY", "The investment matures after it is placed");
        }
        var bank = jdbc.sql("SELECT id, fund_code, org_unit_id, status FROM cash.bank_account WHERE code = :c").param("c", in.bankAccountCode() == null ? ""
                : in.bankAccountCode().trim()).query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getLong(3), rs.getString(4)}).optional()
                .orElseThrow(() -> new Errors.RuleViolation("BANK_ACCOUNT", "There is no bank account " + in.bankAccountCode()));
        access.require(MANAGE, ph.gov.pcso.fas.shared.security.AccessGuard.Scope.of((Long) bank[2], (String) bank[1]));
        if (!"ACTIVE".equals(bank[3])) {
            throw new Errors.RuleViolation("BANK_ACCOUNT", "The bank account is closed");
        }
        var id = UUID.randomUUID();
        try {
            jdbc.sql("""
                    INSERT INTO cash.investment (public_id, kind, issuer, reference, bank_account_id, fund_code, face_value, cost, annual_rate, placed_on, matures_on,
                                                 status, prepared_by, prepared_at, classification, business_model, effective_rate)
                    VALUES (:id, :k, :issuer, :ref, :bank, :fund, :face, :cost, :rate, :placed, :matures, 'PENDING', :by, :at, :cls, :bm, :eir)""").param("id", id).param("k", kind)
                    .param("cls", classification).param("bm", new SqlParameterValue(java.sql.Types.NVARCHAR, blank(in.businessModel()) ? null : in.businessModel().trim()))
                    .param("eir", effectiveRate(in.cost(), in.faceValue(), in.annualRate(), placed, in.maturesOn()))
                    .param("issuer", in.issuer().trim()).param("ref", in.reference().trim()).param("bank", bank[0]).param("fund", bank[1])
                    .param("face", in.faceValue()).param("cost", in.cost()).param("rate", in.annualRate()).param("placed", placed).param("matures", in.maturesOn())
                    .param("by", currentUser.requireId()).param("at", Timestamp.from(clock.now())).update();
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw new Errors.Conflict("INVESTMENT_EXISTS", "Certificate " + in.reference().trim() + " of " + in.issuer().trim() + " is already registered");
        }
        workflow.start(new WorkflowApi.StartRequest(WORKFLOW, id.toString(), "Investment " + in.reference().trim() + " · " + in.issuer().trim(), in.cost(), "PHP",
                (String) bank[1], (Long) bank[2], Set.of()));
        audit.record(AuditEntry.of("cashmanagement", "investment", "INVESTMENT_PLACED").object("Investment", in.reference().trim())
                .after(Map.of("kind", kind, "cost", in.cost().toPlainString(), "maturesOn", in.maturesOn().toString())).build());
        return get(id);
    }

    void complete(WorkflowEvents.InstanceCompleted e) {
        var id = UUID.fromString(e.documentRef());
        if (e.outcome() == WorkflowEvents.Outcome.APPROVED) {
            var i = get(id);
            var bank = bankOf(id);
            var text = "Investment " + i.reference() + " · " + i.issuer();
            var now = clock.now();
            var prep = jdbc.sql("SELECT prepared_by, prepared_at FROM cash.investment WHERE public_id = :id").param("id", id)
                    .query((rs, n) -> new Object[] {rs.getLong(1), rs.getTimestamp(2).toInstant()}).single();
            var journal = posting.post(new PostingApi.PostingRequest("cashmanagement", "INVESTMENT", i.reference(), "PLACED", "inv:" + id, i.placedOn(),
                    clock.today(), false, text, List.of(
                            new PostingApi.Line(assetAccount(i, i.placedOn()), i.fundCode(), (UUID) bank.get("unit"), i.cost(), null,
                                    text, null, null),
                            new PostingApi.Line((String) bank.get("gl"), i.fundCode(), (UUID) bank.get("unit"), null, i.cost(), text, null, null)))
                    .approvedBy((Long) prep[0], (java.time.Instant) prep[1], e.actorUserId(), now)).journalId();
            jdbc.sql("UPDATE cash.investment SET status = 'ACTIVE', placement_journal = :j, decided_by = :by, decided_at = :at, decision_reason = :why WHERE public_id = :id")
                    .param("j", journal).param("by", e.actorUserId()).param("at", Timestamp.from(now)).param("why", new SqlParameterValue(java.sql.Types.NVARCHAR, e.reason())).param("id", id).update();
        } else {
            jdbc.sql("UPDATE cash.investment SET status = :s, decided_by = :by, decided_at = :at, decision_reason = :why WHERE public_id = :id")
                    .param("s", e.outcome() == WorkflowEvents.Outcome.REJECTED ? "REJECTED" : "CANCELLED").param("by", e.actorUserId())
                    .param("at", Timestamp.from(clock.now()))
                    .param("why", new SqlParameterValue(java.sql.Types.NVARCHAR, e.reason())).param("id", id).update();
        }
    }

    /** Interest from {@code from} up to {@code to} on an amount at a rate (% a year), actual days over 365. */
    static BigDecimal interest(BigDecimal amount, BigDecimal annualRate, LocalDate from, LocalDate to) {
        var days = Math.max(0, ChronoUnit.DAYS.between(from, to));
        return amount.multiply(annualRate).multiply(BigDecimal.valueOf(days)).divide(BigDecimal.valueOf(36500), 2, RoundingMode.HALF_UP);
    }

    /** The account that carries the investment: by its kind at amortised cost, else the FVOCI or FVTPL account. */
    String assetAccount(InvestmentView i, LocalDate date) {
        return rules.account(EVENT, "AMORTISED_COST".equals(i.classification()) ? i.kind() : i.classification(), i.fundCode(), null, date);
    }

    /** The month-ends from {@code placed} to {@code matures}, the last period ending at maturity. */
    static List<LocalDate[]> periods(LocalDate placed, LocalDate matures) {
        var out = new ArrayList<LocalDate[]>();
        var from = placed;
        while (from.isBefore(matures)) {
            var end = from.withDayOfMonth(from.lengthOfMonth());
            if (!end.isAfter(from)) {
                end = from.plusMonths(1).withDayOfMonth(from.plusMonths(1).lengthOfMonth());
            }
            if (end.isAfter(matures)) {
                end = matures;
            }
            out.add(new LocalDate[] {from, end});
            from = end;
        }
        return out;
    }

    /**
     * The effective interest rate (% a year, actual/365 on the amortised cost each month) that brings the cost to the face
     * value at maturity while the nominal interest on the face value accrues (PFRS 9 Appendix A, "effective interest
     * rate"): found by bisection; equal to the nominal rate when the cost is the face value.
     */
    static BigDecimal effectiveRate(BigDecimal cost, BigDecimal face, BigDecimal nominalRate, LocalDate placed, LocalDate matures) {
        if (cost == null || face == null || nominalRate == null || placed == null || matures == null || !matures.isAfter(placed) || cost.signum() <= 0) {
            return null;
        }
        if (cost.compareTo(face) == 0) {
            return nominalRate.setScale(8, RoundingMode.HALF_UP);
        }
        var periods = periods(placed, matures);
        double c = cost.doubleValue();
        double f = face.doubleValue();
        double n = nominalRate.doubleValue();
        double lo = -99;
        double hi = 500;
        for (int k = 0; k < 200; k++) {
            double mid = (lo + hi) / 2;
            double carrying = c;
            for (var p : periods) {
                long days = ChronoUnit.DAYS.between(p[0], p[1]);
                carrying += carrying * mid * days / 36500 - f * n * days / 36500;
            }
            if (carrying < f) {
                lo = mid;
            } else {
                hi = mid;
            }
        }
        return BigDecimal.valueOf((lo + hi) / 2).setScale(8, RoundingMode.HALF_UP);
    }

    /** The effective interest schedule of an investment from placement to maturity. */
    @Transactional(readOnly = true)
    public List<ScheduleRow> schedule(UUID id) {
        access.requireAny("cash:report:read");
        requireInvestment("cash:report:read", id);
        var i = get(id);
        var eir = i.effectiveRate() != null ? i.effectiveRate() : effectiveRate(i.cost(), i.faceValue(), i.annualRate(), i.placedOn(), i.maturesOn());
        var out = new ArrayList<ScheduleRow>();
        var carrying = i.cost().setScale(2, RoundingMode.HALF_UP);
        for (var p : periods(i.placedOn(), i.maturesOn())) {
            var income = interest(carrying, eir, p[0], p[1]);
            var coupon = interest(i.faceValue(), i.annualRate(), p[0], p[1]);
            var closing = carrying.add(income).subtract(coupon);
            out.add(new ScheduleRow(p[0], p[1], (int) ChronoUnit.DAYS.between(p[0], p[1]), carrying, income, coupon, income.subtract(coupon), closing));
            carrying = closing;
        }
        return out;
    }

    /** Accrues interest of active investments to each month-end that has passed; returns how many accruals were posted. */
    @Transactional
    public int accrue(LocalDate today) {
        var count = 0;
        for (var active : jdbc.sql(SELECT + " WHERE i.status = 'ACTIVE'").query((rs, n) -> view(rs)).list()) {
            var i = active;
            var from = i.accruedTo() == null ? i.placedOn() : i.accruedTo();
            var monthEnd = from.withDayOfMonth(from.lengthOfMonth());
            if (!monthEnd.isAfter(from)) {
                monthEnd = from.plusMonths(1).withDayOfMonth(from.plusMonths(1).lengthOfMonth());
            }
            while (!monthEnd.isAfter(today) && monthEnd.isBefore(i.maturesOn())) {
                // the effective interest method (PFRS 9 ¶5.4.1): income at the effective rate on the amortised cost (net of the
                // allowance once credit-impaired), the coupon on the face value, the difference amortising the discount or premium
                var eir = i.effectiveRate() != null ? i.effectiveRate() : effectiveRate(i.cost(), i.faceValue(), i.annualRate(), i.placedOn(), i.maturesOn());
                var amortised = i.cost().add(i.amortisation());
                var base = i.eclStage() == 3 ? amortised.subtract(i.eclAllowance()) : amortised;
                var amount = interest(base, eir, from, monthEnd);
                var coupon = interest(i.faceValue(), i.annualRate(), from, monthEnd);
                var amortisation = amount.subtract(coupon);
                if (amount.signum() > 0 || coupon.signum() > 0) {
                    var bank = bankOf(i.id());
                    var unit = (UUID) bank.get("unit");
                    var text = "Interest accrued on investment " + i.reference() + " to " + monthEnd;
                    var lines = new ArrayList<PostingApi.Line>();
                    if (coupon.signum() > 0) {
                        lines.add(new PostingApi.Line(rules.account(EVENT, "INTEREST_RECEIVABLE", i.fundCode(), null, monthEnd), i.fundCode(), unit, coupon, null, text,
                                null, null));
                    }
                    if (amortisation.signum() != 0) {
                        var t = text + (amortisation.signum() > 0 ? " (discount amortised)" : " (premium amortised)");
                        lines.add(new PostingApi.Line(assetAccount(i, monthEnd), i.fundCode(), unit, amortisation.signum() > 0 ? amortisation : null,
                                amortisation.signum() < 0 ? amortisation.negate() : null, t, null, null));
                    }
                    if (amount.signum() > 0) {
                        lines.add(new PostingApi.Line(rules.account(EVENT, "INTEREST_INCOME", i.fundCode(), null, monthEnd), i.fundCode(), unit, null, amount, text, null,
                                null));
                    } else if (amount.signum() < 0) {
                        lines.add(new PostingApi.Line(rules.account(EVENT, "INTEREST_INCOME", i.fundCode(), null, monthEnd), i.fundCode(), unit, amount.negate(), null,
                                text, null, null));
                    }
                    posting.post(new PostingApi.PostingRequest("cashmanagement", "INVESTMENT", i.reference() + "/" + monthEnd, "ACCRUED",
                            "inv:" + i.id() + ":" + monthEnd, monthEnd, today, false, text, lines));
                    count++;
                }
                jdbc.sql("""
                        UPDATE cash.investment SET accrued_to = :to, accrued_interest = accrued_interest + :a, amortisation = amortisation + :m,
                            effective_rate = COALESCE(effective_rate, :eir) WHERE public_id = :id""").param("to", monthEnd)
                        .param("a", coupon).param("m", amortisation).param("eir", new SqlParameterValue(java.sql.Types.DECIMAL, eir)).param("id", i.id()).update();
                i = get(i.id());
                from = monthEnd;
                monthEnd = monthEnd.plusMonths(1).withDayOfMonth(monthEnd.plusMonths(1).lengthOfMonth());
            }
        }
        return count;
    }

    @Transactional
    public InvestmentView mature(UUID id, MatureInput in) {
        access.requireAny(MANAGE);
        requireInvestment(MANAGE, id);
        var i = get(id);
        if (!"ACTIVE".equals(i.status())) {
            throw new Errors.RuleViolation("INVESTMENT_STATUS", "Only an active investment matures");
        }
        var on = in.maturedOn() == null ? clock.today() : in.maturedOn();
        if (on.isBefore(i.placedOn())) {
            throw new Errors.RuleViolation("MATURITY", "It matures after it was placed");
        }
        if (in.proceeds() == null || in.proceeds().signum() <= 0) {
            throw new Errors.RuleViolation("PROCEEDS", "Give what the bank credited (principal and interest, net of final tax withheld)");
        }
        // the investment leaves the books at its carrying amount: cost, the discount or premium amortised and, at fair value, the remeasurement
        var carrying = i.carryingAmount().setScale(2, RoundingMode.HALF_UP);
        var income = in.proceeds().subtract(carrying).subtract(i.accruedInterest());
        var bank = bankOf(id);
        var unit = (UUID) bank.get("unit");
        var text = "Maturity of investment " + i.reference() + " · " + i.issuer();
        var lines = new ArrayList<PostingApi.Line>();
        lines.add(new PostingApi.Line((String) bank.get("gl"), i.fundCode(), unit, in.proceeds(), null, text, null, null));
        if (carrying.signum() > 0) {
            lines.add(new PostingApi.Line(assetAccount(i, on), i.fundCode(), unit, null, carrying, text, null, null));
        }
        var fv = i.fairValueAdjustment().setScale(2, RoundingMode.HALF_UP);
        var ecl = i.eclAllowance().setScale(2, RoundingMode.HALF_UP);
        if ("FVOCI".equals(i.classification())) {
            // the fair value reserve is reclassified to profit or loss on derecognition (PFRS 9 ¶5.7.10, ¶B5.7.1A)
            var reserve = rules.account(EVENT, "FV_RESERVE", i.fundCode(), null, on);
            if (fv.signum() > 0) {
                lines.add(new PostingApi.Line(reserve, i.fundCode(), unit, fv, null, text + " (fair value reserve reclassified)", null, null));
                lines.add(new PostingApi.Line(rules.account(EVENT, "FV_GAIN", i.fundCode(), null, on), i.fundCode(), unit, null, fv, text, null, null));
            } else if (fv.signum() < 0) {
                lines.add(new PostingApi.Line(rules.account(EVENT, "FV_LOSS", i.fundCode(), null, on), i.fundCode(), unit, fv.negate(), null, text, null, null));
                lines.add(new PostingApi.Line(reserve, i.fundCode(), unit, null, fv.negate(), text + " (fair value reserve reclassified)", null, null));
            }
            if (ecl.signum() > 0) {
                lines.add(new PostingApi.Line(reserve, i.fundCode(), unit, ecl, null, text + " (loss allowance released)", null, null));
                lines.add(new PostingApi.Line(rules.account(EVENT, "ECL_REVERSAL", i.fundCode(), null, on), i.fundCode(), unit, null, ecl, text, null, null));
            }
        } else if (ecl.signum() > 0) {
            lines.add(new PostingApi.Line(rules.account(EVENT, "ECL_ALLOWANCE", i.fundCode(), i.kind(), on), i.fundCode(), unit, ecl, null,
                    text + " (loss allowance released)", null, null));
            lines.add(new PostingApi.Line(rules.account(EVENT, "ECL_REVERSAL", i.fundCode(), null, on), i.fundCode(), unit, null, ecl, text, null, null));
        }
        if (i.accruedInterest().signum() > 0) {
            lines.add(new PostingApi.Line(rules.account(EVENT, "INTEREST_RECEIVABLE", i.fundCode(), null, on), i.fundCode(), unit, null, i.accruedInterest(), text,
                    null, null));
        }
        if (income.signum() != 0) {
            var account = rules.account(EVENT, "INTEREST_INCOME", i.fundCode(), null, on);
            lines.add(new PostingApi.Line(account, i.fundCode(), unit, income.signum() < 0 ? income.negate() : null, income.signum() > 0 ? income : null, text,
                    null, null));
        }
        var journal = posting.post(new PostingApi.PostingRequest("cashmanagement", "INVESTMENT", i.reference(), "MATURED", "inv:" + id + ":matured", on,
                clock.today(), false, text, lines)).journalId();
        jdbc.sql("UPDATE cash.investment SET status = 'MATURED', proceeds = :p, matured_on = :on, maturity_journal = :j WHERE public_id = :id")
                .param("p", in.proceeds()).param("on", on).param("j", journal).param("id", id).update();
        audit.record(AuditEntry.of("cashmanagement", "investment", "INVESTMENT_MATURED").object("Investment", i.reference())
                .after(Map.of("proceeds", in.proceeds().toPlainString(), "maturedOn", on.toString())).build());
        return get(id);
    }

    Map<String, Object> bankOf(UUID id) {
        return jdbc.sql("SELECT b.gl_account_code, b.org_unit_id FROM cash.investment i JOIN cash.bank_account b ON b.id = i.bank_account_id WHERE i.public_id = :id")
                .param("id", id).query((rs, n) -> Map.<String, Object>of("gl", rs.getString(1), "unit", org.unit(rs.getLong(2)).orElseThrow().publicId())).single();
    }

    /** 404 unless the investment's bank account is of the user's offices and fund (Inc 164). */
    void requireInvestment(String permission, UUID id) {
        var office = jdbc.sql("SELECT b.org_unit_id, b.fund_code FROM cash.investment i JOIN cash.bank_account b ON b.id = i.bank_account_id WHERE i.public_id = :id")
                .param("id", id).query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2)}).optional()
                .orElseThrow(() -> new Errors.NotFound("Investment " + id));
        access.requireRecord(permission, (Long) office[0], (String) office[1], "Investment " + id);
    }

    InvestmentView get(UUID id) {
        return jdbc.sql(SELECT + " WHERE i.public_id = :id").param("id", id).query((rs, n) -> view(rs)).optional()
                .orElseThrow(() -> new Errors.NotFound("Investment " + id));
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private InvestmentView view(java.sql.ResultSet rs) throws java.sql.SQLException {
        var me = RequestContext.current() == null ? null : RequestContext.current().actorUserId();
        return new InvestmentView(rs.getObject("public_id", UUID.class), rs.getString("kind"), rs.getString("issuer"), rs.getString("reference"),
                rs.getString("bank_code"), rs.getString("fund_code"), rs.getBigDecimal("face_value"), rs.getBigDecimal("cost"), rs.getBigDecimal("annual_rate"),
                rs.getDate("placed_on").toLocalDate(), rs.getDate("matures_on").toLocalDate(), rs.getString("status"),
                rs.getDate("accrued_to") == null ? null : rs.getDate("accrued_to").toLocalDate(), rs.getBigDecimal("accrued_interest"), rs.getBigDecimal("proceeds"),
                rs.getDate("matured_on") == null ? null : rs.getDate("matured_on").toLocalDate(), me != null && me == rs.getLong("prepared_by"),
                rs.getString("decision_reason"), rs.getString("classification"), rs.getString("business_model"), rs.getBigDecimal("effective_rate"),
                rs.getBigDecimal("amortisation"), rs.getBigDecimal("fair_value_adjustment"),
                rs.getBigDecimal("cost").add(rs.getBigDecimal("amortisation")).add("AMORTISED_COST".equals(rs.getString("classification")) ? BigDecimal.ZERO
                        : rs.getBigDecimal("fair_value_adjustment")), rs.getBigDecimal("ecl_allowance"), rs.getInt("ecl_stage"), rs.getBigDecimal("fair_value"),
                rs.getDate("fair_value_on") == null ? null : rs.getDate("fair_value_on").toLocalDate(), (Integer) rs.getObject("fair_value_level", Integer.class));
    }

    private static final String SELECT = """
            SELECT i.*, b.code AS bank_code FROM cash.investment i JOIN cash.bank_account b ON b.id = i.bank_account_id""";
}

@RestController
@RequestMapping("/api/v1/cash/investments")
class InvestmentsController {

    private final Investments investments;

    InvestmentsController(Investments investments) {
        this.investments = investments;
    }

    @GetMapping
    public List<Investments.InvestmentView> list(@RequestParam(required = false) String status) {
        return investments.list(status);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Investments.InvestmentView place(@RequestBody Investments.PlaceInput body) {
        return investments.place(body);
    }

    @GetMapping("/{id}/schedule")
    public List<Investments.ScheduleRow> schedule(@PathVariable UUID id) {
        return investments.schedule(id);
    }

    @PostMapping("/{id}/maturity")
    public Investments.InvestmentView mature(@PathVariable UUID id, @RequestBody Investments.MatureInput body) {
        return investments.mature(id, body);
    }
}

@Component
class InvestmentsListener {

    private final Investments investments;

    InvestmentsListener(Investments investments) {
        this.investments = investments;
    }

    @EventListener
    void on(WorkflowEvents.InstanceCompleted e) {
        if (Investments.WORKFLOW.equals(e.documentType())) {
            investments.complete(e);
        }
    }
}

/** Accrues the interest of active investments at each month-end that has passed. */
@Component
class InvestmentsJob {

    private static final Logger log = LoggerFactory.getLogger(InvestmentsJob.class);

    private final Investments investments;
    private final BusinessClock clock;
    private final boolean enabled;

    InvestmentsJob(Investments investments, BusinessClock clock, @Value("${fas.scheduling.enabled:true}") boolean enabled) {
        this.investments = investments;
        this.clock = clock;
        this.enabled = enabled;
    }

    @Scheduled(cron = "${fas.cash.investment-cron:0 45 1 * * *}", zone = "Asia/Manila")
    void scheduled() {
        if (!enabled) {
            return;
        }
        RequestContext.set(RequestContext.system("cash-investments"));
        try {
            var n = investments.accrue(clock.today());
            if (n > 0) {
                log.info("Accrued interest on {} investment month-end(s)", n);
            }
        } catch (RuntimeException e) {
            log.warn("Investment interest could not accrue: {}", e.getMessage());
        } finally {
            RequestContext.clear();
        }
    }
}
