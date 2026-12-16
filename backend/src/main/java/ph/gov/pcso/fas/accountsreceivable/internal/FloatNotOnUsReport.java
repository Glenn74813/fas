package ph.gov.pcso.fas.accountsreceivable.internal;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.cashmanagement.BankAccountDirectory;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.workflow.WorkingHours;

/**
 * Float and Not-on-Us transactions of agents' remittances (Increment 183, TOR 25.1.10): each remittance of the period
 * classified by the definitions in force ({@link FloatPolicy}) as on-us or Not-on-Us and, as of a date, in float (with
 * its days in float and ageing), overdue, cleared or returned; summarised by date, area, branch, depository bank,
 * channel or on-us/Not-on-Us, with totals, and every transaction for the drilldown. Banking days are the working days of
 * the approved calendar (weekends and the approved holidays skipped).
 *
 * <p>The clearing facts the banks' remittance reports lack (the drawee bank of a check, its clearing or return) are
 * recorded per remittance from the bank's advices ({@link #recordClearing}).
 */
@Service
class FloatNotOnUsReport {

    static final Set<String> GROUP_BY = Set.of("DATE", "AREA", "BRANCH", "BANK", "CHANNEL", "ON_US");
    static final Set<String> CLEARING_STATUSES = Set.of("PENDING", "CLEARED", "RETURNED");
    static final int MAX_DAYS = 366;

    private final JdbcClient jdbc;
    private final FloatPolicy.FloatPolicySettings settings;
    private final BankAccountDirectory banks;
    private final OrgDirectory org;
    private final WorkingHours calendar;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    FloatNotOnUsReport(JdbcClient jdbc, FloatPolicy.FloatPolicySettings settings, BankAccountDirectory banks, OrgDirectory org, WorkingHours calendar,
            AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit) {
        this.jdbc = jdbc;
        this.settings = settings;
        this.banks = banks;
        this.org = org;
        this.calendar = calendar;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    record Definitions(String basis, boolean placeholder, UUID versionId, LocalDate effectiveFrom, int checkClearingDays, int onUsCheckClearingDays,
            List<FloatPolicy.Channel> channels, List<String> ageingLabels) {
    }

    /**
     * One remittance. {@code clearing}: IN_FLOAT (within its clearing period), OVERDUE (past it, no advice yet; still
     * float), CLEARED or RETURNED as of the report date. {@code clearedOn}: the date it cleared or was returned (for
     * channels needing no advice, the end of the clearing period). {@code onUsBasis} says why it is on-us or not.
     */
    record Transaction(UUID id, String bankRef, LocalDate remittanceDate, String bankAccountCode, String depositoryBank, String agencyCode,
            String agencyName, String areaCode, String areaName, String branchCode, String branchName, String paymentMode, String channelName,
            String instrument, String draweeBank, String checkNo, boolean notOnUs, String onUsBasis, int clearingDays, boolean confirm,
            LocalDate availableOn, String clearing, LocalDate clearedOn, int daysInFloat, String ageing, BigDecimal amount, String remittanceStatus,
            String clearingRecord, String returnReason, String note, String groupKey) {

        boolean inFloat() {
            return "IN_FLOAT".equals(clearing) || "OVERDUE".equals(clearing);
        }
    }

    /** A line of the summary (or the total): counts and amounts, the float and its ageing (one amount per ageing column). */
    record Group(String key, String label, int count, BigDecimal amount, int onUsCount, BigDecimal onUs, int notOnUsCount, BigDecimal notOnUs,
            int floatCount, BigDecimal inFloat, BigDecimal overdue, BigDecimal cleared, int returnedCount, BigDecimal returned,
            BigDecimal notOnUsInFloat, List<BigDecimal> ageing, int maxDaysInFloat) {
    }

    record Report(LocalDate from, LocalDate to, LocalDate asOf, String groupBy, Definitions definitions, List<Group> groups, Group total,
            List<Transaction> transactions) {
    }

    record Filters(String bankAccount, String paymentMode, String area, String branch, String onUs, String clearing) {
    }

    @Transactional(readOnly = true)
    public Report report(LocalDate from, LocalDate to, LocalDate asOf, String groupBy, Filters filters) {
        var visible = access.requireAny(AgentService.READ);
        var t = to == null ? clock.today() : to;
        var f = from == null ? t.minusDays(6) : from;
        var a = asOf == null ? t : asOf;
        if (f.isAfter(t)) {
            throw new Errors.RuleViolation("DATE_RANGE", "The first date is after the last");
        }
        if (ChronoUnit.DAYS.between(f, t) > MAX_DAYS) {
            throw new Errors.RuleViolation("DATE_RANGE", "Choose at most a year of remittances");
        }
        if (a.isBefore(t)) {
            throw new Errors.RuleViolation("DATE_RANGE", "The status date cannot be before the last remittance date");
        }
        var g = groupBy == null || groupBy.isBlank() ? "CHANNEL" : groupBy.trim().toUpperCase(Locale.ROOT);
        if (!GROUP_BY.contains(g)) {
            throw new Errors.RuleViolation("GROUP_BY", "Summarise by date, area, branch, bank, channel or on-us / Not-on-Us");
        }
        var fl = filters == null ? new Filters(null, null, null, null, null, null) : filters;
        var policy = settings.policy(a);
        var office = BankAccountDirectory.inScope(visible, "r.bank_account_id", "fnu");
        var rows = jdbc.sql("""
                SELECT r.public_id, r.bank_account_id, r.bank_ref, r.remittance_date, r.reported_agency_code, r.reported_agency_name,
                       r.reported_branch_code, r.payment_mode, r.amount, r.status, ag.agency_code, ag.agency_name, ag.branch_unit_id,
                       c.instrument, c.drawee_bank, c.check_no, c.status AS clearing_status, c.status_date, c.return_reason, c.note
                FROM ar.remittance r
                LEFT JOIN ar.agent ag ON ag.id = r.agent_id
                LEFT JOIN ar.remittance_clearing c ON c.remittance_id = r.id
                WHERE r.remittance_date BETWEEN :f AND :t AND (""" + office.sql() + """
                ) ORDER BY r.remittance_date, r.bank_ref""").param("f", f).param("t", t).params(office.params())
                .query((rs, n) -> new Row(rs.getObject(1, UUID.class), rs.getLong(2), rs.getString(3), rs.getObject(4, LocalDate.class), rs.getString(5),
                        rs.getString(6), rs.getString(7), rs.getString(8), rs.getBigDecimal(9), rs.getString(10), rs.getString(11), rs.getString(12),
                        (Long) rs.getObject(13), rs.getString(14), rs.getString(15), rs.getString(16), rs.getString(17), rs.getObject(18, LocalDate.class),
                        rs.getString(19), rs.getString(20))).list();
        var bankingDay = calendar.workingDays();
        var placements = new HashMap<String, OrgDirectory.AreaRegionBranch>();
        var labels = ageingLabels(policy.ageing());
        var list = new ArrayList<Transaction>();
        for (var r : rows) {
            var tx = classify(r, policy, labels, a, g, bankingDay, placements);
            if (matches(tx, fl)) {
                list.add(tx);
            }
        }
        var groups = new LinkedHashMap<String, List<Transaction>>();
        var groupLabels = new HashMap<String, String>();
        list.stream().sorted(Comparator.comparing(Transaction::groupKey)).forEach(x -> {
            groups.computeIfAbsent(x.groupKey(), k -> new ArrayList<>()).add(x);
            groupLabels.putIfAbsent(x.groupKey(), groupLabel(g, x));
        });
        var summary = groups.entrySet().stream().map(e -> group(e.getKey(), groupLabels.get(e.getKey()), e.getValue(), policy.ageing(), labels.size()))
                .toList();
        var definitions = new Definitions(policy.basis(), policy.placeholder(), policy.versionId(), policy.effectiveFrom(), policy.checkClearingDays(),
                policy.onUsCheckClearingDays(), policy.channels(), labels);
        return new Report(f, t, a, g, definitions, summary, group("TOTAL", "Total", list, policy.ageing(), labels.size()), list);
    }

    record ClearingInput(String instrument, String draweeBank, String checkNo, String status, LocalDate statusDate, String returnReason, String note) {
    }

    /** Records (or corrects) the bank's clearing facts of a remittance: drawee bank, check number, cleared or returned. */
    @Transactional
    public Transaction recordClearing(UUID remittanceId, ClearingInput in) {
        var scope = access.requireAny(RemittanceService.UPLOAD);
        var rem = jdbc.sql("SELECT id, bank_account_id, remittance_date, bank_ref FROM ar.remittance WHERE public_id = :p").param("p", remittanceId)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getLong(2), rs.getObject(3, LocalDate.class), rs.getString(4)}).optional()
                .orElseThrow(() -> new Errors.NotFound("Remittance"));
        var bank = banks.findById((Long) rem[1]).orElseThrow();
        if (!scope.everything() && !scope.allows(bank.orgUnitId(), bank.fundCode())) {
            throw access.outOfScope(RemittanceService.UPLOAD, "Remittance");
        }
        if (in == null) {
            throw new Errors.RuleViolation("CLEARING_REQUIRED", "Give the bank's clearing facts");
        }
        var status = in.status() == null ? "PENDING" : in.status().trim().toUpperCase(Locale.ROOT);
        if (!CLEARING_STATUSES.contains(status)) {
            throw new Errors.RuleViolation("CLEARING_STATUS", "Say whether it is still pending, cleared or returned");
        }
        var instrument = blank(in.instrument()) == null ? null : in.instrument().trim().toUpperCase(Locale.ROOT);
        if (instrument != null && !FloatPolicy.INSTRUMENTS.contains(instrument)) {
            throw new Errors.RuleViolation("CLEARING_INSTRUMENT", "Choose cash, check, electronic payment or other");
        }
        var remDate = (LocalDate) rem[2];
        if (!"PENDING".equals(status)) {
            if (in.statusDate() == null) {
                throw new Errors.RuleViolation("CLEARING_DATE", "Give the date it " + ("CLEARED".equals(status) ? "cleared" : "was returned"));
            }
            if (in.statusDate().isBefore(remDate) || in.statusDate().isAfter(clock.today())) {
                throw new Errors.RuleViolation("CLEARING_DATE", "The date must be between the remittance date and today");
            }
        }
        if ("RETURNED".equals(status) && blank(in.returnReason()) == null) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "Give the reason the bank returned it (e.g. drawn against insufficient funds)");
        }
        var drawee = limit(blank(in.draweeBank()), 200, "The drawee bank");
        var checkNo = limit(blank(in.checkNo()), 30, "The check number");
        var reason = "RETURNED".equals(status) ? limit(blank(in.returnReason()), 300, "The reason") : null;
        var note = limit(blank(in.note()), 1000, "The note");
        var date = "PENDING".equals(status) ? null : in.statusDate();
        long id = (Long) rem[0];
        var now = Timestamp.from(clock.now());
        var by = currentUser.requireId();
        var updated = jdbc.sql("""
                UPDATE ar.remittance_clearing SET instrument = :i, drawee_bank = :d, check_no = :c, status = :s, status_date = :sd, return_reason = :rr,
                       note = :n, recorded_by = :by, recorded_at = :at, row_version = row_version + 1 WHERE remittance_id = :id""")
                .param("i", instrument).param("d", drawee).param("c", checkNo).param("s", status).param("sd", date).param("rr", reason).param("n", note)
                .param("by", by).param("at", now).param("id", id).update();
        if (updated == 0) {
            jdbc.sql("""
                    INSERT INTO ar.remittance_clearing (remittance_id, instrument, drawee_bank, check_no, status, status_date, return_reason, note,
                                                        recorded_by, recorded_at, row_version)
                    VALUES (:id, :i, :d, :c, :s, :sd, :rr, :n, :by, :at, 0)""")
                    .param("i", instrument).param("d", drawee).param("c", checkNo).param("s", status).param("sd", date).param("rr", reason).param("n", note)
                    .param("by", by).param("at", now).param("id", id).update();
        }
        var after = new LinkedHashMap<String, Object>();
        after.put("status", status);
        after.put("statusDate", String.valueOf(date));
        after.put("instrument", String.valueOf(instrument));
        after.put("draweeBank", String.valueOf(drawee));
        after.put("checkNo", String.valueOf(checkNo));
        audit.record(AuditEntry.of(AgentService.MODULE, "remittances", "REMITTANCE_CLEARING_RECORDED").object("Remittance", (String) rem[3])
                .severity("RETURNED".equals(status) ? AuditEntry.Severity.MEDIUM : AuditEntry.Severity.LOW).reason(note == null ? reason : note)
                .after(after).build());
        var today = clock.today();
        return report(remDate, remDate, today.isBefore(remDate) ? remDate : today, "CHANNEL", null).transactions().stream()
                .filter(x -> x.id().equals(remittanceId)).findFirst().orElseThrow();
    }

    // --- classification ---

    private record Row(UUID id, long bankAccountId, String bankRef, LocalDate date, String reportedCode, String reportedName, String reportedBranch,
            String paymentMode, BigDecimal amount, String status, String agencyCode, String agencyName, Long branchUnitId, String instrument,
            String draweeBank, String checkNo, String clearingStatus, LocalDate statusDate, String returnReason, String note) {
    }

    private Transaction classify(Row r, FloatPolicy.Policy policy, List<String> labels, LocalDate asOf, String groupBy,
            java.util.function.Predicate<LocalDate> bankingDay, Map<String, OrgDirectory.AreaRegionBranch> placements) {
        var bank = banks.findById(r.bankAccountId()).orElseThrow();
        var channel = policy.channel(r.paymentMode());
        var instrument = r.instrument() != null ? r.instrument() : channel.instrument();
        boolean notOnUs;
        String basis;
        if (r.draweeBank() != null) {
            notOnUs = !sameBank(r.draweeBank(), bank.bankName());
            basis = ("CHECK".equals(instrument) ? "Drawn on " : "From ") + r.draweeBank();
        } else {
            switch (channel.onUs()) {
                case "DEPOSITORY" -> {
                    notOnUs = false;
                    basis = "Paid at the depository bank (" + channel.name() + ")";
                }
                case "DRAWEE" -> {
                    notOnUs = true;
                    basis = "Drawee bank not recorded; taken as Not-on-Us until it is";
                }
                default -> {
                    notOnUs = true;
                    basis = "From another bank (" + channel.name() + ")";
                }
            }
        }
        boolean check = "CHECK".equals(instrument);
        int days = check ? (notOnUs ? ("CHECK".equals(channel.instrument()) ? channel.clearingDays() : policy.checkClearingDays()) : policy.onUsCheckClearingDays())
                : channel.clearingDays();
        boolean confirm = check || channel.confirm();
        var available = FloatPolicy.plusBankingDays(r.date(), days, bankingDay);
        String clearing;
        LocalDate clearedOn = null;
        var advised = r.statusDate() != null && !r.statusDate().isAfter(asOf);
        if ("RETURNED".equals(r.clearingStatus()) && advised) {
            clearing = "RETURNED";
            clearedOn = r.statusDate();
        } else if ("CLEARED".equals(r.clearingStatus()) && advised) {
            clearing = "CLEARED";
            clearedOn = r.statusDate();
        } else if (!confirm && !available.isAfter(asOf)) {
            clearing = "CLEARED";
            clearedOn = available;
        } else {
            clearing = asOf.isAfter(available) ? "OVERDUE" : "IN_FLOAT";
        }
        var floatDays = (int) ChronoUnit.DAYS.between(r.date(), clearedOn == null ? asOf : clearedOn);
        var inFloat = clearedOn == null;
        String ageing = inFloat ? labels.get(bucket(floatDays, policy.ageing())) : null;
        var place = place(r, asOf, placements);
        var areaCode = place == null || place.area() == null ? null : place.area().code();
        var areaName = place == null || place.area() == null ? null : place.area().name();
        var branchCode = place == null || place.branch() == null ? r.reportedBranch() : place.branch().code();
        var branchName = place == null || place.branch() == null ? null : place.branch().name();
        var key = switch (groupBy) {
            case "DATE" -> r.date().toString();
            case "AREA" -> areaCode == null ? "~" : areaCode;
            case "BRANCH" -> branchCode == null ? "~" : branchCode;
            case "BANK" -> bank.code();
            case "ON_US" -> notOnUs ? "2" : "1";
            default -> channel.paymentMode().equals(FloatPolicy.ANY) ? "~" + r.paymentMode() : channel.paymentMode();
        };
        return new Transaction(r.id(), r.bankRef(), r.date(), bank.code(), bank.bankName(), r.agencyCode() != null ? r.agencyCode() : r.reportedCode(),
                r.agencyName() != null ? r.agencyName() : r.reportedName(), areaCode, areaName, branchCode, branchName, r.paymentMode(),
                channel.paymentMode().equals(FloatPolicy.ANY) ? channel.name() + " (" + r.paymentMode() + ")" : channel.name(), instrument,
                r.draweeBank(), r.checkNo(), notOnUs, basis, days, confirm, available, clearing, clearedOn, floatDays, ageing, r.amount(), r.status(),
                r.clearingStatus(), r.returnReason(), r.note(), key);
    }

    private OrgDirectory.AreaRegionBranch place(Row r, LocalDate asOf, Map<String, OrgDirectory.AreaRegionBranch> cache) {
        Long unit = r.branchUnitId();
        if (unit == null && r.reportedBranch() != null) {
            unit = org.unitByCodeOn(r.reportedBranch(), asOf).map(OrgDirectory.UnitRef::id).orElse(null);
        }
        if (unit == null) {
            return null;
        }
        long u = unit;
        return cache.computeIfAbsent(String.valueOf(u), k -> org.areaRegionBranch(u, asOf));
    }

    private static String groupLabel(String groupBy, Transaction x) {
        return switch (groupBy) {
            case "DATE" -> x.remittanceDate().toString();
            case "AREA" -> x.areaName() == null ? "No area" : x.areaName();
            case "BRANCH" -> x.branchName() != null ? x.branchName() : x.branchCode() != null ? x.branchCode() : "No branch";
            case "BANK" -> x.depositoryBank() + " (" + x.bankAccountCode() + ")";
            case "ON_US" -> x.notOnUs() ? "Not-on-Us" : "On-us";
            default -> x.channelName();
        };
    }

    private static boolean matches(Transaction x, Filters f) {
        return eq(f.bankAccount(), x.bankAccountCode()) && eq(f.paymentMode(), x.paymentMode()) && eq(f.area(), x.areaCode())
                && eq(f.branch(), x.branchCode())
                && (blank(f.onUs()) == null || (f.onUs().equalsIgnoreCase("NOT_ON_US") == x.notOnUs()))
                && (blank(f.clearing()) == null || switch (f.clearing().toUpperCase(Locale.ROOT)) {
                    case "FLOAT" -> x.inFloat();
                    case "OVERDUE" -> "OVERDUE".equals(x.clearing());
                    case "CLEARED" -> "CLEARED".equals(x.clearing());
                    case "RETURNED" -> "RETURNED".equals(x.clearing());
                    default -> true;
                });
    }

    private static boolean eq(String filter, String value) {
        return blank(filter) == null || filter.trim().equalsIgnoreCase(value == null ? "" : value);
    }

    static Group group(String key, String label, List<Transaction> list, List<Integer> limits, int columns) {
        Function<java.util.function.Predicate<Transaction>, BigDecimal> sum = p -> list.stream().filter(p).map(Transaction::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        var ageing = new ArrayList<BigDecimal>();
        for (int i = 0; i < columns; i++) {
            int col = i;
            ageing.add(sum.apply(x -> x.inFloat() && bucket(x.daysInFloat(), limits) == col));
        }
        return new Group(key, label, list.size(), sum.apply(x -> true), (int) list.stream().filter(x -> !x.notOnUs()).count(), sum.apply(x -> !x.notOnUs()),
                (int) list.stream().filter(Transaction::notOnUs).count(), sum.apply(Transaction::notOnUs),
                (int) list.stream().filter(Transaction::inFloat).count(), sum.apply(x -> "IN_FLOAT".equals(x.clearing())),
                sum.apply(x -> "OVERDUE".equals(x.clearing())), sum.apply(x -> "CLEARED".equals(x.clearing())),
                (int) list.stream().filter(x -> "RETURNED".equals(x.clearing())).count(), sum.apply(x -> "RETURNED".equals(x.clearing())),
                sum.apply(x -> x.inFloat() && x.notOnUs()), ageing,
                list.stream().filter(Transaction::inFloat).mapToInt(Transaction::daysInFloat).max().orElse(0));
    }

    /** The ageing column of {@code days}: the first limit it does not exceed, else the last ("over") column. */
    static int bucket(int days, List<Integer> limits) {
        for (int i = 0; i < limits.size(); i++) {
            if (days <= limits.get(i)) {
                return i;
            }
        }
        return limits.size();
    }

    /** "0–1 day", "2 days", "3–5 days", "Over 5 days" for the limits 1, 2, 5. */
    static List<String> ageingLabels(List<Integer> limits) {
        var out = new ArrayList<String>();
        int low = 0;
        for (var l : limits) {
            out.add(low == l ? l + (l == 1 ? " day" : " days") : low + "–" + l + (l == 1 ? " day" : " days"));
            low = l + 1;
        }
        out.add("Over " + limits.get(limits.size() - 1) + (limits.get(limits.size() - 1) == 1 ? " day" : " days"));
        return out;
    }

    /**
     * Same bank: the names compared without case, spacing, punctuation and a closing legal form ("BDO Unibank, Inc." =
     * "bdo unibank"; "Land Bank" = "LANDBANK").
     */
    static boolean sameBank(String a, String b) {
        return norm(a).equals(norm(b));
    }

    private static String norm(String s) {
        if (s == null) {
            return "";
        }
        var words = s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9 ]", " ").trim();
        words = words.replaceAll("(\\s+(inc|incorporated|corp|corporation|co|company|ltd))+$", "");
        return words.replaceAll("\\s", "");
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String limit(String s, int max, String what) {
        if (s != null && s.length() > max) {
            throw new Errors.RuleViolation("TOO_LONG", what + " is longer than " + max + " characters");
        }
        return s;
    }
}
