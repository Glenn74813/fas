package ph.gov.pcso.fas.accountsreceivable.internal;

import static ph.gov.pcso.fas.systemconfiguration.ConfigSchema.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.ConfigPlaceholders;
import ph.gov.pcso.fas.systemconfiguration.ConfigSchema;
import ph.gov.pcso.fas.systemconfiguration.ConfigSchemaContributor;
import ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator;

/**
 * What "float" and "Not-on-Us" mean for agents' remittances (Increment 183, TOR 25.1.10, CL-028): the approved setting
 * {@value #KEY}, with a demo placeholder in force until PCSO approves its own.
 *
 * <ul>
 * <li>Each mode of payment in the banks' remittance reports is a <b>channel</b> with an instrument (cash, check,
 * e-payment), whether it is on-us (paid at the depository bank), not-on-us (from another bank) or decided by the bank a
 * check is drawn on, and its clearing period in banking days.
 * <li>A remittance is <b>in float</b> from the day the bank credits it until it clears: the clearing period has passed
 * (channels that need no confirmation) or the bank's clearing advice is recorded (checks). A check past its clearing
 * period with no advice is <b>overdue</b>, still in float. A returned check is not float but listed on its own.
 * <li><b>Not-on-Us</b>: paid through a bank other than the depository bank of the PCSO account it went into.
 * </ul>
 */
final class FloatPolicy {

    static final String KEY = "ar.float-policy";

    static final Set<String> INSTRUMENTS = Set.of("CASH", "CHECK", "EPAY", "OTHER");
    static final Set<String> ON_US = Set.of("DEPOSITORY", "OTHER_BANK", "DRAWEE");
    static final String ANY = "*";

    static final String NOTE = "PLACEHOLDER (demo) — for PCSO to confirm: check clearing per the PCHC Check Image Clearing System (one banking day "
            + "since 20 January 2017; on-us checks the same day; dishonoured checks returned by the next banking day, BSP Circular No. 705 s. 2010); "
            + "InstaPay credited in real time and PESONet in batches by the next banking day (National Retail Payment System, BSP Circular No. 980 "
            + "s. 2017). The modes of payment are those of the demo remittance reports.";

    static final String PLACEHOLDER = """
            {"basis":"Demo definitions (PCSO to confirm, CL-028): PCHC Check Image Clearing System, one banking day; BSP Circular No. 705 s. 2010 \
            (returns by the next banking day); BSP Circular No. 980 s. 2017 (InstaPay, PESONet)",\
            "checkClearingDays":1,"onUsCheckClearingDays":0,"ageing":[1,2,5],"channels":[\
            {"paymentMode":"ONCOLL","name":"Over-the-counter collection at the depository bank","instrument":"CASH","onUs":"DEPOSITORY","clearingDays":0,"confirm":false},\
            {"paymentMode":"EPAY","name":"Depository bank's online or bills payment","instrument":"EPAY","onUs":"DEPOSITORY","clearingDays":0,"confirm":false},\
            {"paymentMode":"CHECK","name":"Check deposited at the depository bank","instrument":"CHECK","onUs":"DRAWEE","clearingDays":1,"confirm":true},\
            {"paymentMode":"INSTAPAY","name":"InstaPay transfer from another bank","instrument":"EPAY","onUs":"OTHER_BANK","clearingDays":0,"confirm":false},\
            {"paymentMode":"PESONET","name":"PESONet transfer from another bank","instrument":"EPAY","onUs":"OTHER_BANK","clearingDays":1,"confirm":false},\
            {"paymentMode":"*","name":"Any other mode of payment","instrument":"OTHER","onUs":"OTHER_BANK","clearingDays":1,"confirm":true}]}""";

    /** One mode of payment. {@code clearingDays}: banking days from the credit to the funds' availability. */
    record Channel(String paymentMode, String name, String instrument, String onUs, int clearingDays, boolean confirm) {
    }

    /**
     * The definitions in force. {@code ageing}: upper limits (days in float) of the ageing columns, the last column being
     * "over" the largest. {@code versionId} is null while the placeholder is in force.
     */
    record Policy(String basis, int checkClearingDays, int onUsCheckClearingDays, List<Integer> ageing, List<Channel> channels, UUID versionId,
            LocalDate effectiveFrom) {

        Channel channel(String paymentMode) {
            var mode = paymentMode == null ? "" : paymentMode.trim().toUpperCase(Locale.ROOT);
            return channels.stream().filter(c -> c.paymentMode().equals(mode)).findFirst()
                    .or(() -> channels.stream().filter(c -> c.paymentMode().equals(ANY)).findFirst())
                    .orElse(new Channel(mode, mode, "OTHER", "OTHER_BANK", checkClearingDays, true));
        }

        boolean placeholder() {
            return versionId == null;
        }
    }

    private FloatPolicy() {
    }

    /** The banking day {@code days} banking days after {@code from} (0: the same day). */
    static LocalDate plusBankingDays(LocalDate from, int days, Predicate<LocalDate> bankingDay) {
        var d = from;
        for (int left = days, guard = 0; left > 0 && guard < 400; guard++) {
            d = d.plusDays(1);
            if (bankingDay.test(d)) {
                left--;
            }
        }
        return d;
    }

    static Policy parse(String value, ObjectMapper mapper, List<String> problems, UUID versionId, LocalDate effectiveFrom) {
        JsonNode root;
        try {
            root = mapper.readTree(value == null ? "" : value);
        } catch (Exception e) {
            root = null;
        }
        if (root == null || !root.isObject()) {
            problems.add("The float and Not-on-Us definitions could not be read; start again from the current ones or the placeholder");
            return null;
        }
        var basis = str(root, "basis");
        if (basis == null) {
            problems.add("Say what the definitions are based on (the bank's clearing rules or PCSO's policy)");
        }
        var checkDays = days(root, "checkClearingDays", 1, "The clearing period of checks drawn on other banks", problems);
        var onUsDays = days(root, "onUsCheckClearingDays", 0, "The clearing period of checks drawn on the depository bank", problems);
        var ageing = new ArrayList<Integer>();
        for (var n : root.path("ageing")) {
            if (!n.canConvertToInt() || n.asInt() < 0 || n.asInt() > 365) {
                problems.add("Each ageing limit must be a whole number of days from 0 to 365");
            } else if (!ageing.isEmpty() && n.asInt() <= ageing.get(ageing.size() - 1)) {
                problems.add("List the ageing limits from the smallest up, each larger than the one before");
            } else {
                ageing.add(n.asInt());
            }
        }
        if (ageing.isEmpty()) {
            problems.add("Give at least one ageing limit (days in float), e.g. 1, 2 and 5");
        }
        var channels = new ArrayList<Channel>();
        var modes = new HashSet<String>();
        for (var n : root.path("channels")) {
            var mode = str(n, "paymentMode");
            mode = mode == null ? null : mode.toUpperCase(Locale.ROOT);
            var name = str(n, "name");
            var instrument = upper(str(n, "instrument"));
            var onUs = upper(str(n, "onUs"));
            if (mode == null || name == null) {
                problems.add("Each channel needs its mode of payment (as in the banks' reports, or * for any other) and a name");
                continue;
            }
            if (!modes.add(mode)) {
                problems.add("The mode of payment " + mode + " is listed twice");
            }
            if (instrument == null || !INSTRUMENTS.contains(instrument)) {
                problems.add(mode + ": choose the instrument (cash, check, e-payment or other)");
            }
            if (onUs == null || !ON_US.contains(onUs)) {
                problems.add(mode + ": choose whether it is paid at the depository bank, from another bank, or as the check's drawee bank says");
            }
            var cd = days(n, "clearingDays", 0, mode + ": the clearing period", problems);
            channels.add(new Channel(mode, name, instrument, onUs, cd, n.path("confirm").asBoolean(false)));
        }
        if (channels.isEmpty()) {
            problems.add("List at least one channel (mode of payment)");
        }
        return problems.isEmpty() ? new Policy(basis, checkDays, onUsDays, List.copyOf(ageing), List.copyOf(channels), versionId, effectiveFrom) : null;
    }

    private static int days(JsonNode n, String field, int dflt, String what, List<String> problems) {
        var v = n.get(field);
        if (v == null || v.isNull()) {
            return dflt;
        }
        if (!v.canConvertToInt() || v.asInt() < 0 || v.asInt() > 30) {
            problems.add(what + " must be a whole number of banking days from 0 to 30");
            return dflt;
        }
        return v.asInt();
    }

    private static String str(JsonNode n, String field) {
        var v = n.path(field);
        return v.isTextual() && !v.asText().isBlank() ? v.asText().trim() : null;
    }

    private static String upper(String s) {
        return s == null ? null : s.toUpperCase(Locale.ROOT);
    }

    /** Reads the definitions in force on a date: the approved version, else the demo placeholder. */
    @Component
    static class FloatPolicySettings {

        private final ConfigLookup config;
        private final ObjectMapper mapper;

        FloatPolicySettings(ConfigLookup config, ObjectMapper mapper) {
            this.config = config;
            this.mapper = mapper;
        }

        Policy policy(LocalDate date) {
            var v = config.effective(KEY, date);
            var problems = new ArrayList<String>();
            var policy = v.isPresent() ? parse(v.get().value(), mapper, problems, v.get().versionId(), v.get().effectiveFrom())
                    : parse(PLACEHOLDER, mapper, problems, null, null);
            if (policy == null) {
                throw new Errors.RuleViolation("SETTING_INVALID", "The approved " + KEY + " setting is invalid: " + String.join("; ", problems));
            }
            return policy;
        }
    }

    /** The demo placeholder, in force until a value is approved so the report works out of the box. */
    @Component
    static class FloatPolicyPlaceholder implements ConfigPlaceholders {

        @Override
        public Map<String, Placeholder> placeholders() {
            return Map.of(KEY, new Placeholder(PLACEHOLDER, NOTE));
        }

        @Override
        public boolean inForceUntilApproved() {
            return true;
        }
    }

    /** Checks a proposed value when proposed and again at approval. */
    @Component
    static class FloatPolicyValidator implements ConfigValueValidator {

        private final ObjectMapper mapper;

        FloatPolicyValidator(ObjectMapper mapper) {
            this.mapper = mapper;
        }

        @Override
        public boolean supports(String key) {
            return KEY.equals(key);
        }

        @Override
        public List<String> validate(String key, String value) {
            var problems = new ArrayList<String>();
            parse(value, mapper, problems, null, null);
            return problems;
        }
    }

    /** The form on Settings (AR and write-offs). */
    @Component
    static class FloatPolicySchema implements ConfigSchemaContributor {

        @Override
        public List<ConfigSchema> schemas() {
            return List.of(new ConfigSchema(KEY, Group.AR, "Float and Not-on-Us definitions",
                    "How agents' remittances are classified in the float and Not-on-Us report: per mode of payment in the banks' reports, the "
                            + "instrument, whether it is paid at PCSO's depository bank or from another bank (or as the check's drawee bank says), and "
                            + "how many banking days it takes to clear. A remittance is in float from the bank's credit until it clears; checks wait "
                            + "for the bank's clearing advice. The ageing limits set the columns of the float ageing.",
                    "PCHC Check Image Clearing System (one banking day); BSP Circular No. 705 s. 2010; BSP Circular No. 980 s. 2017 (demo values for PCSO to confirm)",
                    PLACEHOLDER,
                    object(
                            longText("basis", "Basis").req(),
                            integer("checkClearingDays", "Checks drawn on other banks clear in").range(0, 30).unit("days").req(),
                            integer("onUsCheckClearingDays", "Checks drawn on the depository bank clear in").range(0, 30).unit("days").req(),
                            list("ageing", "Ageing limits (days in float, smallest first)", integer("", "Up to").range(0, 365).unit("days").distinct()).req(),
                            table("channels", "Channels (modes of payment; * is any other)",
                                    text("paymentMode", "Mode of payment").req().distinct().maxLength(30),
                                    text("name", "Name shown").req().maxLength(200),
                                    choice("instrument", "Instrument", "CASH=Cash", "CHECK=Check", "EPAY=Electronic payment", "OTHER=Other").req(),
                                    choice("onUs", "Paid through", "DEPOSITORY=The depository bank (on-us)", "OTHER_BANK=Another bank (Not-on-Us)",
                                            "DRAWEE=As the check's drawee bank says").req(),
                                    integer("clearingDays", "Clears in").range(0, 30).unit("days").req(),
                                    bool("confirm", "Stays in float until the bank's advice is recorded")).req())));
        }
    }
}
