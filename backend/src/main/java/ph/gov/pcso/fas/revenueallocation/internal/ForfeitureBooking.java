package ph.gov.pcso.fas.revenueallocation.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator;

/**
 * How forfeited prizes are accounted for ({@value #KEY}, TOR 19.11; CL-073): the fund the unclaimed prize leaves and
 * the fund it goes to, with the legal basis. JSON {@code {"fromFund":"PRIZE","toFund":"CHARITY","basis":"..."}}.
 */
record ForfeitureTreatment(String fromFund, String toFund, String basis) {

    static final String KEY = "rev.forfeiture-treatment";

    static Optional<ForfeitureTreatment> parse(String json, ObjectMapper mapper, List<String> problems) {
        ForfeitureTreatment t;
        try {
            t = mapper.readValue(json, ForfeitureTreatment.class);
        } catch (Exception e) {
            problems.add(KEY + " must be JSON {fromFund, toFund, basis}");
            return Optional.empty();
        }
        if (t.fromFund() == null || t.fromFund().isBlank() || t.toFund() == null || t.toFund().isBlank()) {
            problems.add("Both the fund the forfeited prize leaves (fromFund) and the fund it goes to (toFund) are required");
            return Optional.empty();
        }
        return Optional.of(new ForfeitureTreatment(t.fromFund().trim().toUpperCase(Locale.ROOT), t.toFund().trim().toUpperCase(Locale.ROOT), t.basis()));
    }

    boolean interFund() {
        return !fromFund.equals(toFund);
    }
}

@Component
class ForfeitureTreatmentValidator implements ConfigValueValidator {

    private final ObjectMapper mapper;
    private final OrgDirectory org;

    ForfeitureTreatmentValidator(ObjectMapper mapper, OrgDirectory org) {
        this.mapper = mapper;
        this.org = org;
    }

    @Override
    public boolean supports(String key) {
        return ForfeitureTreatment.KEY.equals(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        var problems = new ArrayList<String>();
        ForfeitureTreatment.parse(value, mapper, problems).ifPresent(t -> {
            for (var f : List.of(t.fromFund(), t.toFund())) {
                if (!org.fundIsActive(f)) {
                    problems.add(f + " is not an active fund");
                }
            }
        });
        return problems;
    }
}

/**
 * Books the prizes forfeited by a date to the receiving fund (TOR 19.11; CL-073), once each, by the treatment approved
 * on that date. One journal, posted on the booking date, by branch and game: Dr {@code PRIZE_FORFEITURE/PRIZE} (the
 * prize the fund owed) / Cr {@code PRIZE_FORFEITURE/FORFEITED} (the receiving fund's income). Between two funds each
 * side balances through {@code DUE_TO} (in the fund the prize leaves) and {@code DUE_FROM} (in the receiving fund).
 */
@Service
class ForfeitureBooking {

    static final String EVENT = "PRIZE_FORFEITURE";

    private final PrizeRepository prizes;
    private final PrizeClaimPeriod period;
    private final ConfigLookup config;
    private final ObjectMapper mapper;
    private final AccountDetermination rules;
    private final PostingApi posting;
    private final OrgDirectory org;
    private final AccessGuard access;
    private final BusinessClock clock;
    private final AuditTrail audit;

    ForfeitureBooking(PrizeRepository prizes, PrizeClaimPeriod period, ConfigLookup config, ObjectMapper mapper, AccountDetermination rules,
            PostingApi posting, OrgDirectory org, AccessGuard access, BusinessClock clock, AuditTrail audit) {
        this.prizes = prizes;
        this.period = period;
        this.config = config;
        this.mapper = mapper;
        this.rules = rules;
        this.posting = posting;
        this.org = org;
        this.access = access;
        this.clock = clock;
        this.audit = audit;
    }

    record Booking(LocalDate asOf, int prizes, BigDecimal amount, String fromFund, String toFund, UUID journalId) {
    }

    /** The treatment approved on the date, if PCSO has approved one. */
    Optional<ForfeitureTreatment> treatment(LocalDate date) {
        return config.effective(ForfeitureTreatment.KEY, date).flatMap(v -> {
            var problems = new ArrayList<String>();
            var t = ForfeitureTreatment.parse(v.value(), mapper, problems);
            if (!problems.isEmpty()) {
                throw new Errors.RuleViolation("FORFEITURE_TREATMENT_INVALID", String.join("; ", problems));
            }
            return t;
        });
    }

    @Transactional
    public Booking book(LocalDate asOf) {
        access.require(SalesService.UPLOAD);
        var d = asOf == null ? clock.today() : asOf;
        if (d.isAfter(clock.today())) {
            throw new Errors.RuleViolation("FUTURE_DATE", "Forfeitures can be booked only as of today or earlier");
        }
        var t = treatment(d).orElseThrow(() -> new Errors.RuleViolation("NO_FORFEITURE_TREATMENT",
                "PCSO has not approved how forfeited prizes are accounted for (" + ForfeitureTreatment.KEY + ")"));
        var due = new ArrayList<Prize>();
        for (var p : prizes.lockUnbookedDrawnBy(d)) {
            if (period.deadline(p.getDrawDate()).isBefore(d)) {
                due.add(p);
            }
        }
        if (due.isEmpty()) {
            throw new Errors.RuleViolation("NOTHING_TO_BOOK", "No forfeited prize is waiting to be booked as of " + d);
        }
        var byPlace = new TreeMap<String, BigDecimal>(); // branch id or "" | game
        var units = new HashMap<String, UUID>();
        var total = BigDecimal.ZERO;
        for (var p : due) {
            var unit = p.getBranchUnitId() == null ? "" : p.getBranchUnitId().toString();
            if (!unit.isEmpty()) {
                units.computeIfAbsent(unit, u -> org.unit(Long.parseLong(u)).orElseThrow().publicId());
            }
            byPlace.merge(unit + "|" + p.getGameCode(), p.getAmount(), BigDecimal::add);
            total = total.add(p.getAmount());
        }
        var text = "Prizes forfeited as of " + d + " (" + due.size() + ")";
        var lines = new ArrayList<PostingApi.Line>();
        byPlace.forEach((k, amount) -> {
            var parts = k.split("\\|", -1);
            var unit = parts[0].isEmpty() ? null : units.get(parts[0]);
            var game = parts[1];
            lines.add(new PostingApi.Line(rules.account(EVENT, "PRIZE", t.fromFund(), game, d), t.fromFund(), unit, amount, null, text, null, null));
            if (t.interFund()) {
                lines.add(new PostingApi.Line(rules.account(EVENT, "DUE_TO", t.fromFund(), game, d), t.fromFund(), unit, null, amount, text, null, null));
                lines.add(new PostingApi.Line(rules.account(EVENT, "DUE_FROM", t.toFund(), game, d), t.toFund(), unit, amount, null, text, null, null));
            }
            lines.add(new PostingApi.Line(rules.account(EVENT, "FORFEITED", t.toFund(), game, d), t.toFund(), unit, null, amount, text, null, null));
        });
        var posted = posting.post(new PostingApi.PostingRequest(GameService.MODULE, "PRIZE_FORFEITURE", d + ":" + due.get(0).getPrizeRef(), "BOOKED",
                "prize-forfeiture:" + d + ":" + due.get(0).getPrizeRef(), d, d, false, text, lines));
        due.forEach(p -> p.forfeitureBooked(posted.journalId(), d));
        audit.record(AuditEntry.of(GameService.MODULE, "prizes", "FORFEITURES_BOOKED").object("PrizeForfeiture", d).severity(AuditEntry.Severity.MEDIUM)
                .after(Map.of("prizes", due.size(), "amount", total.toPlainString(), "from", t.fromFund(), "to", t.toFund())).build());
        return new Booking(d, due.size(), total, t.fromFund(), t.toFund(), posted.journalId());
    }
}
