package ph.gov.pcso.fas.accountsreceivable.internal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.Period;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The write-off policy for receivables, the approved setting {@value ArSettings#WRITE_OFF_POLICY} (Increment 160): which
 * receivables may be written off (per kind of debtor: minimum age, dormancy, allowed grounds and accounts), the documents
 * each ground needs, the amount bands with the approving authority and the internal approval levels, and how the
 * write-off is booked (against the allowance for impairment or directly as an expense).
 *
 * <p>The placeholder ({@link #PLACEHOLDER}) follows COA Circular No. 2016-005 (19 December 2016, "Guidelines and procedures
 * on the write-off of dormant receivable accounts ...", as amended by COA Circular No. 2023-008): a dormant receivable is a
 * balance inactive or non-moving in the books for ten years or more whose collection can no longer be expected; recovery of
 * written-off accounts follows COA Circular No. 2022-001; the COA approving authorities by amount (up to P100,000; over
 * P100,000 to P1,000,000; over P1,000,000) follow the COA Citizen's Charter 2024. The values are demo values for PCSO to
 * confirm. Pure logic: parsing, checks with plain messages, and the evaluation of a receivable against the policy.
 */
final class WriteOffPolicy {

    static final List<String> TYPES = List.of("AGENT", "EMPLOYEE", "CUSTOMER", "OTHER");
    static final Map<String, String> TYPE_NAMES = Map.of("AGENT", "agents", "EMPLOYEE", "officers and employees", "CUSTOMER", "billing customers",
            "OTHER", "other debtors");
    static final List<String> GROUNDS = List.of("PRESCRIBED", "DECEASED", "INSOLVENT", "CANNOT_LOCATE", "NO_DOCUMENTS", "UNECONOMICAL");
    static final List<String> METHODS = List.of("ALLOWANCE", "DIRECT");

    record DocKind(String code, String name) {
    }

    record Ground(String code, String name, List<String> documents, BigDecimal maxAmount) {
    }

    record TypeRule(String type, boolean enabled, int minAgeYears, int minAgeDays, int dormantYears, List<String> grounds, List<String> accounts) {
    }

    /** An amount band: up to {@code upTo} (null: no upper limit), approved by {@code authority}; {@code steps} are the internal levels. */
    record Band(BigDecimal upTo, String authority, boolean external, List<String> steps) {
    }

    record Policy(String basis, BigDecimal residualLimit, String method, List<DocKind> documentKinds, List<Ground> grounds, List<TypeRule> types,
            List<Band> bands) {

        TypeRule type(String code) {
            return types.stream().filter(t -> t.type().equals(code)).findFirst().orElse(null);
        }

        Ground ground(String code) {
            return grounds.stream().filter(g -> g.code().equals(code)).findFirst().orElse(null);
        }

        String documentName(String code) {
            return documentKinds.stream().filter(d -> d.code().equals(code)).map(DocKind::name).findFirst().orElse(code);
        }

        /** The band an amount falls in (1-based number and the band); bands are in ascending order, the last open-ended. */
        int bandNo(BigDecimal amount) {
            for (int i = 0; i < bands.size(); i++) {
                var b = bands.get(i);
                if (b.upTo() == null || amount.compareTo(b.upTo()) <= 0) {
                    return i + 1;
                }
            }
            return bands.size();
        }
    }

    /** One receivable to write off: what it is, its amount, when it arose, its last movement and the account it is in. */
    record Item(String label, BigDecimal amount, LocalDate incurredOn, LocalDate lastMovementOn, String account) {
    }

    /** The outcome: whether the write-off may go ahead, every problem in plain words, the documents still missing, and the band. */
    record Evaluation(boolean qualifies, BigDecimal total, List<String> problems, List<String> missingDocuments, List<String> requiredDocuments,
            int bandNo, Band band) {
    }

    private WriteOffPolicy() {
    }

    // The placeholder, kept short: the setting's value is at most 4,000 characters.
    static final String PLACEHOLDER = """
            {"basis":"COA Circular No. 2016-005 (19 Dec 2016) as amended by COA Circular No. 2023-008; recovery per COA Circular No. 2022-001; \
            COA approving authorities per the COA Citizen's Charter 2024 (demo values for PCSO to confirm)","method":"ALLOWANCE",\
            "documentKinds":[{"code":"SL","name":"Subsidiary ledger and schedule of the account"},{"code":"DEMAND","name":"Copies of demand letters"},\
            {"code":"DEATH","name":"Death certificate"},{"code":"INSOLV","name":"Court declaration of insolvency"},\
            {"code":"LOCATE","name":"Certification that the debtor cannot be located"},{"code":"NODOCS","name":"Certification that the records cannot be found"},\
            {"code":"LEGAL","name":"Legal opinion that the claim has prescribed"},{"code":"COST","name":"Computation of the cost of collection"}],\
            "grounds":[{"code":"PRESCRIBED","name":"Claim has prescribed (Civil Code Art. 1144-1146)","documents":["SL","DEMAND","LEGAL"]},\
            {"code":"DECEASED","name":"Debtor died leaving no estate","documents":["SL","DEATH"]},\
            {"code":"INSOLVENT","name":"Debtor declared insolvent or bankrupt","documents":["SL","INSOLV"]},\
            {"code":"CANNOT_LOCATE","name":"Debtor cannot be located","documents":["SL","DEMAND","LOCATE"]},\
            {"code":"NO_DOCUMENTS","name":"Records of the account cannot be found","documents":["SL","NODOCS"]},\
            {"code":"UNECONOMICAL","name":"Collection would cost more than the amount","documents":["SL","COST"],"maxAmount":5000}],\
            "types":[{"type":"AGENT","enabled":true,"minAgeYears":10,"minAgeDays":0,"dormantYears":10,\
            "grounds":["PRESCRIBED","DECEASED","INSOLVENT","CANNOT_LOCATE","NO_DOCUMENTS","UNECONOMICAL"],"accounts":[]},\
            {"type":"EMPLOYEE","enabled":true,"minAgeYears":10,"minAgeDays":0,"dormantYears":10,\
            "grounds":["PRESCRIBED","DECEASED","CANNOT_LOCATE","NO_DOCUMENTS"],"accounts":["10399020"]},\
            {"type":"CUSTOMER","enabled":true,"minAgeYears":10,"minAgeDays":0,"dormantYears":10,\
            "grounds":["PRESCRIBED","DECEASED","INSOLVENT","CANNOT_LOCATE","NO_DOCUMENTS","UNECONOMICAL"],"accounts":["10301010"]},\
            {"type":"OTHER","enabled":true,"minAgeYears":10,"minAgeDays":0,"dormantYears":10,\
            "grounds":["PRESCRIBED","DECEASED","INSOLVENT","CANNOT_LOCATE","NO_DOCUMENTS"],"accounts":["10399990"]}],\
            "bands":[{"upTo":100000,"authority":"COA Audit Team Leader and Supervising Auditor","external":true,\
            "steps":["AR Supervisor review","Chief Accountant certification"]},\
            {"upTo":1000000,"authority":"COA Cluster or Regional Director","external":true,\
            "steps":["AR Supervisor review","Chief Accountant certification","Legal review","General Manager approval"]},\
            {"authority":"COA Assistant Commissioner of the Sector","external":true,\
            "steps":["AR Supervisor review","Chief Accountant certification","Legal review","General Manager approval"]}]}""";

    // --- parsing and checks ---

    /** Parses the policy, adding every problem in plain words to {@code problems}; null when it cannot be read at all. */
    static Policy parse(String value, ObjectMapper mapper, List<String> problems) {
        JsonNode root;
        try {
            root = mapper.readTree(value == null ? "" : value);
        } catch (Exception e) {
            problems.add("The write-off policy could not be read; start again from the current policy or the placeholder");
            return null;
        }
        if (root == null || !root.isObject()) {
            problems.add("The write-off policy could not be read; start again from the current policy or the placeholder");
            return null;
        }
        var basis = text(root, "basis");
        if (basis == null) {
            problems.add("Say what the policy is based on (the circular or board resolution)");
        }
        var residual = amount(root, "residualLimit", "The residual balance limit", problems);
        if (residual != null && residual.signum() <= 0) {
            problems.add("The residual balance limit must be more than zero, or left empty to use the write-off threshold");
        }
        var method = text(root, "method");
        if (method == null || !METHODS.contains(method)) {
            problems.add("Choose how write-offs are booked: against the allowance for impairment, or directly as an expense");
        }

        var kinds = new ArrayList<DocKind>();
        var kindCodes = new HashSet<String>();
        for (var n : root.path("documentKinds")) {
            var code = upper(text(n, "code"));
            var name = text(n, "name");
            if (code == null || name == null) {
                problems.add("Each document needs a short code and a name");
                continue;
            }
            if (!kindCodes.add(code)) {
                problems.add("The document code " + code + " is used twice");
            }
            if (name.length() > 200) {
                problems.add("The document name \"" + name.substring(0, 40) + "…\" is longer than 200 characters");
            }
            kinds.add(new DocKind(code, name));
        }

        var grounds = new ArrayList<Ground>();
        var groundCodes = new HashSet<String>();
        for (var n : root.path("grounds")) {
            var code = upper(text(n, "code"));
            if (code == null || !GROUNDS.contains(code)) {
                problems.add("Unknown ground " + (code == null ? "(blank)" : code) + "; the grounds are prescribed claim, debtor deceased, insolvent, "
                        + "cannot be located, records lost and uneconomical to collect");
                continue;
            }
            if (!groundCodes.add(code)) {
                problems.add("The ground \"" + groundName(code) + "\" is listed twice");
            }
            var name = text(n, "name");
            var docs = strings(n.path("documents"));
            docs.stream().filter(d -> !kindCodes.contains(d)).forEach(d -> problems.add("The ground \"" + (name == null ? groundName(code) : name)
                    + "\" asks for the document " + d + ", which is not in the list of documents"));
            var max = amount(n, "maxAmount", "The amount limit of \"" + (name == null ? groundName(code) : name) + "\"", problems);
            if ("UNECONOMICAL".equals(code) && (max == null || max.signum() <= 0)) {
                problems.add("Give the largest amount that is uneconomical to collect");
            }
            grounds.add(new Ground(code, name == null ? groundName(code) : name, docs, max));
        }

        var types = new ArrayList<TypeRule>();
        var typeCodes = new HashSet<String>();
        for (var n : root.path("types")) {
            var code = upper(text(n, "type"));
            if (code == null || !TYPES.contains(code)) {
                problems.add("Unknown kind of debtor " + (code == null ? "(blank)" : code) + "; the kinds are agents, officers and employees, billing customers and others");
                continue;
            }
            if (!typeCodes.add(code)) {
                problems.add("The rules for " + TYPE_NAMES.get(code) + " are given twice");
            }
            var enabled = n.path("enabled").asBoolean(true);
            int age = whole(n, "minAgeYears", "The minimum age in years for " + TYPE_NAMES.get(code), 100, problems);
            int days = whole(n, "minAgeDays", "The minimum age in days for " + TYPE_NAMES.get(code), 3660, problems);
            int dormant = whole(n, "dormantYears", "The years without movement for " + TYPE_NAMES.get(code), 100, problems);
            var g = strings(n.path("grounds"));
            g.stream().filter(x -> !groundCodes.contains(x)).forEach(x -> problems.add("The ground " + groundName(x) + " allowed for " + TYPE_NAMES.get(code)
                    + " is not described under Grounds"));
            if (enabled && g.isEmpty()) {
                problems.add("Choose at least one ground for " + TYPE_NAMES.get(code) + ", or switch their write-offs off");
            }
            var accounts = strings(n.path("accounts"));
            if (enabled && !"AGENT".equals(code) && accounts.isEmpty()) {
                problems.add("Choose the receivable accounts that may be written off for " + TYPE_NAMES.get(code));
            }
            types.add(new TypeRule(code, enabled, age, days, dormant, g, accounts));
        }
        if (types.isEmpty()) {
            problems.add("Give the rules for at least one kind of debtor");
        }

        var bands = new ArrayList<Band>();
        BigDecimal last = null;
        var open = 0;
        for (var n : root.path("bands")) {
            var up = amount(n, "upTo", "The upper limit of a band", problems);
            var authority = text(n, "authority");
            var steps = new ArrayList<String>();
            n.path("steps").forEach(s -> {
                if (s.isTextual() && !s.asText().isBlank()) {
                    steps.add(s.asText().trim());
                }
            });
            var label = "The band " + (up == null ? "above " + (last == null ? "0" : plain(last)) : "up to " + plain(up));
            if (authority == null) {
                problems.add(label + " needs the approving authority");
            }
            if (steps.isEmpty()) {
                problems.add(label + " needs at least one approval level");
            }
            if (steps.size() > 10) {
                problems.add(label + " has more than 10 approval levels");
            }
            if (up == null) {
                open++;
            } else if (up.signum() <= 0) {
                problems.add(label + " must have a limit above zero");
            } else if (last != null && up.compareTo(last) <= 0) {
                problems.add("List the bands from the smallest amount up: " + plain(up) + " comes after " + plain(last));
            }
            if (open > 0 && up != null) {
                problems.add("Only the last band may be without an upper limit");
            }
            if (up != null) {
                last = up;
            }
            bands.add(new Band(up, authority, n.path("external").asBoolean(false), steps));
        }
        if (bands.isEmpty()) {
            problems.add("Give at least one amount band with its approving authority");
        } else if (open != 1 || bands.get(bands.size() - 1).upTo() != null) {
            problems.add("The last band must have no upper limit, so every amount has an approving authority");
        }
        return new Policy(basis, residual, method, kinds, grounds, types, bands);
    }

    /** The account codes the policy names, for the chart check. */
    static Set<String> accounts(Policy p) {
        var out = new java.util.TreeSet<String>();
        p.types().forEach(t -> out.addAll(t.accounts()));
        return out;
    }

    // --- evaluation ---

    /**
     * Checks the items of one debtor against the policy on {@code asOf}: the kind of debtor allows write-offs and the
     * ground; each item is old enough and dormant long enough and (except agents, whose accounts come from the posting
     * rules) in an allowed account; the uneconomical limit; and the ground's documents among those filed.
     */
    static Evaluation evaluate(Policy p, String type, String ground, List<Item> items, LocalDate asOf, Collection<String> filed) {
        var problems = new ArrayList<String>();
        var missing = new ArrayList<String>();
        var required = new ArrayList<String>();
        var total = items.stream().map(Item::amount).filter(java.util.Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
        var rule = type == null ? null : p.type(type);
        var who = TYPE_NAMES.getOrDefault(type, "this kind of debtor");
        if (rule == null || !rule.enabled()) {
            problems.add("The policy does not allow write-offs of receivables from " + who);
        }
        var g = ground == null ? null : p.ground(ground);
        if (g == null) {
            problems.add("Choose a ground that the policy describes");
        } else if (rule != null && !rule.grounds().contains(g.code())) {
            problems.add("The ground \"" + g.name() + "\" is not allowed for " + who);
        }
        if (items.isEmpty() || total.signum() <= 0) {
            problems.add("There is nothing to write off");
        }
        if (rule != null) {
            for (var i : items) {
                if (i.amount() == null || i.amount().signum() <= 0) {
                    problems.add(i.label() + ": the amount must be more than zero");
                }
                if (i.incurredOn() == null) {
                    problems.add(i.label() + ": give the date the receivable arose");
                    continue;
                }
                var oldEnough = i.incurredOn().plusYears(rule.minAgeYears()).plusDays(rule.minAgeDays());
                if (oldEnough.isAfter(asOf)) {
                    problems.add(i.label() + " is " + age(i.incurredOn(), asOf) + " old; the policy needs at least " + need(rule.minAgeYears(), rule.minAgeDays())
                            + " (from " + oldEnough + ")");
                }
                var moved = i.lastMovementOn() == null ? i.incurredOn() : i.lastMovementOn();
                if (moved.isAfter(asOf)) {
                    problems.add(i.label() + ": the last movement cannot be after " + asOf);
                } else if (moved.plusYears(rule.dormantYears()).isAfter(asOf)) {
                    problems.add(i.label() + " last moved on " + moved + "; the policy needs " + rule.dormantYears() + " year" + (rule.dormantYears() == 1 ? "" : "s")
                            + " without movement (from " + moved.plusYears(rule.dormantYears()) + ")");
                }
                if (!"AGENT".equals(type) && (i.account() == null || !rule.accounts().contains(i.account()))) {
                    problems.add(i.label() + ": the account " + (i.account() == null ? "(none)" : i.account()) + " is not one the policy allows for " + who);
                }
            }
        }
        if (g != null) {
            if (g.maxAmount() != null && total.compareTo(g.maxAmount()) > 0) {
                problems.add("The total " + plain(total) + " is above " + plain(g.maxAmount()) + ", the limit for \"" + g.name() + "\"");
            }
            var have = new HashSet<String>();
            filed.forEach(f -> have.add(f.trim().toLowerCase(Locale.ROOT)));
            for (var code : g.documents()) {
                var name = p.documentName(code);
                required.add(name);
                if (!have.contains(name.toLowerCase(Locale.ROOT)) && !have.contains(code.toLowerCase(Locale.ROOT))) {
                    missing.add(name);
                }
            }
        }
        int bandNo = p.bands().isEmpty() ? 0 : p.bandNo(total);
        var band = bandNo == 0 ? null : p.bands().get(bandNo - 1);
        return new Evaluation(problems.isEmpty() && missing.isEmpty(), total, problems, missing, required, bandNo, band);
    }

    static String groundName(String code) {
        return switch (code == null ? "" : code) {
            case "PRESCRIBED" -> "prescribed claim";
            case "DECEASED" -> "debtor deceased";
            case "INSOLVENT" -> "debtor insolvent";
            case "CANNOT_LOCATE" -> "debtor cannot be located";
            case "NO_DOCUMENTS" -> "records lost";
            case "UNECONOMICAL" -> "uneconomical to collect";
            default -> code;
        };
    }

    // --- helpers ---

    private static String age(LocalDate from, LocalDate to) {
        if (from.isAfter(to)) {
            return "not yet due";
        }
        var p = Period.between(from, to);
        var days = to.toEpochDay() - from.plusYears(p.getYears()).toEpochDay();
        return need(p.getYears(), (int) days);
    }

    private static String need(int years, int days) {
        if (years == 0 && days == 0) {
            return "0 days";
        }
        var parts = new ArrayList<String>();
        if (years > 0) {
            parts.add(years + " year" + (years == 1 ? "" : "s"));
        }
        if (days > 0) {
            parts.add(days + " day" + (days == 1 ? "" : "s"));
        }
        return String.join(" and ", parts);
    }

    static String plain(BigDecimal v) {
        return v.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
    }

    private static String text(JsonNode n, String field) {
        var v = n.path(field);
        return v.isTextual() && !v.asText().isBlank() ? v.asText().trim() : null;
    }

    private static String upper(String s) {
        return s == null ? null : s.toUpperCase(Locale.ROOT);
    }

    private static List<String> strings(JsonNode n) {
        var out = new ArrayList<String>();
        n.forEach(x -> {
            if (x.isTextual() && !x.asText().isBlank()) {
                out.add(x.asText().trim().toUpperCase(Locale.ROOT));
            }
        });
        return out.stream().distinct().toList();
    }

    private static BigDecimal amount(JsonNode n, String field, String what, List<String> problems) {
        var v = n.path(field);
        if (v.isMissingNode() || v.isNull() || (v.isTextual() && v.asText().isBlank())) {
            return null;
        }
        try {
            return new BigDecimal(v.asText().trim());
        } catch (NumberFormatException e) {
            problems.add(what + " must be an amount");
            return null;
        }
    }

    private static int whole(JsonNode n, String field, String what, int max, List<String> problems) {
        var v = n.path(field);
        if (v.isMissingNode() || v.isNull()) {
            return 0;
        }
        Integer i = v.isIntegralNumber() && v.canConvertToInt() ? Integer.valueOf(v.asInt())
                : v.isTextual() && v.asText().trim().matches("\\d{1,6}") ? Integer.valueOf(v.asText().trim()) : null;
        if (i == null || i < 0 || i > max) {
            problems.add(what + " must be a whole number from 0 to " + max);
            return 0;
        }
        return i;
    }
}
