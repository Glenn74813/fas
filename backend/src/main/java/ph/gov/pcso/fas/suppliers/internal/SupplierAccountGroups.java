package ph.gov.pcso.fas.suppliers.internal;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator;

/**
 * Account groups of the supplier and claimant master (TOR 12.2-12.4, 12.9), from the approved, effective-dated setting
 * {@value #KEY}. A group says whether its records are suppliers or claimants (prize winners, beneficiaries and other
 * non-supplier payees), which details are mandatory, which numbering series assigns its codes, its default
 * reconciliation (control) account, how many vouchers a one-time payee may have and whether its records are
 * confidential. Until PCSO approves its own list, the built-in regular, one-time and claimant groups apply.
 */
@Component
class SupplierAccountGroups {

    static final String KEY = "sup.account-groups";

    /** Details a group may make mandatory; name, type, VAT status and account group are always required. */
    static final Map<String, String> FIELDS = fields();

    private static Map<String, String> fields() {
        var m = new LinkedHashMap<String, String>();
        m.put("address", "Address");
        m.put("tin", "TIN (local payees)");
        m.put("contactPerson", "Contact person");
        m.put("phoneOrFax", "Phone or fax");
        m.put("phone", "Phone");
        m.put("fax", "Fax");
        m.put("email", "Email");
        m.put("paymentTermsDays", "Payment terms");
        m.put("tradeName", "Trade name");
        m.put("philgepsNo", "PhilGEPS number");
        m.put("taxCategory", "Tax category");
        return java.util.Collections.unmodifiableMap(m);
    }

    /** The TOR 12.2 list, used for a regular supplier and for an unknown group. */
    static final List<String> TOR_FIELDS = List.of("address", "tin", "contactPerson", "phoneOrFax", "email", "paymentTermsDays");

    record Group(String code, String name, String kind, boolean oneTime, String series, String reconciliationAccount,
            List<String> requiredFields, Integer maxVouchers, boolean confidential, boolean manualCode, Boolean active) {

        boolean claimant() {
            return "CLAIMANT".equals(kind);
        }

        boolean isActive() {
            return active == null || active;
        }

        boolean requires(String field) {
            return requiredFields != null && requiredFields.contains(field);
        }
    }

    static final List<Group> DEFAULTS = List.of(
            new Group("REGULAR", "Regular suppliers", "SUPPLIER", false, "SUPPLIER_REGULAR", null, TOR_FIELDS, null, false, true, true),
            new Group("ONE_TIME", "One-time suppliers", "SUPPLIER", true, "SUPPLIER_ONE_TIME", null, List.of("address", "tin"), 1, false, true, true),
            new Group("CLAIMANT", "Claimants (prize winners, beneficiaries)", "CLAIMANT", false, "CLAIMANT", null, List.of("address"), null, true,
                    true, true));

    private final ConfigLookup config;
    private final ObjectMapper json;

    SupplierAccountGroups(ConfigLookup config, ObjectMapper json) {
        this.config = config;
        this.json = json;
    }

    /** The groups in force on {@code date}: PCSO's approved list, else the built-in defaults. */
    List<Group> on(LocalDate date) {
        return config.effective(KEY, date).map(v -> parse(v.value(), json)).orElse(DEFAULTS);
    }

    Optional<Group> find(String code, LocalDate date) {
        return code == null ? Optional.empty() : on(date).stream().filter(g -> g.code().equals(code)).findFirst();
    }

    /** Whether the setting is PCSO's own (false: built-in defaults). */
    boolean configured(LocalDate date) {
        return config.effective(KEY, date).isPresent();
    }

    static List<Group> parse(String value, ObjectMapper json) {
        List<Group> groups;
        try {
            groups = json.readValue(value, new TypeReference<List<Group>>() {
            });
        } catch (Exception e) {
            throw new IllegalArgumentException("The account groups are not a valid JSON list of groups");
        }
        var problems = problems(groups);
        if (!problems.isEmpty()) {
            throw new IllegalArgumentException(String.join("; ", problems));
        }
        return groups;
    }

    static List<String> problems(List<Group> groups) {
        var p = new ArrayList<String>();
        if (groups == null || groups.isEmpty()) {
            p.add("List at least one account group");
            return p;
        }
        var codes = new HashSet<String>();
        for (var g : groups) {
            if (g.code() == null || !g.code().matches("[A-Z0-9_]{2,20}")) {
                p.add("Group code " + g.code() + ": 2-20 capital letters, digits or _");
            } else if (!codes.add(g.code())) {
                p.add("Group " + g.code() + " is listed twice");
            }
            if (g.name() == null || g.name().isBlank()) {
                p.add("Group " + g.code() + " needs a name");
            }
            if (!"SUPPLIER".equals(g.kind()) && !"CLAIMANT".equals(g.kind())) {
                p.add("Group " + g.code() + ": kind is SUPPLIER or CLAIMANT");
            }
            if (g.series() != null && !g.series().isBlank() && !g.series().matches("[A-Z0-9_]{2,30}")) {
                p.add("Group " + g.code() + ": series is a numbering series code");
            }
            if (g.maxVouchers() != null && g.maxVouchers() < 1) {
                p.add("Group " + g.code() + ": maxVouchers is at least 1 (leave it out for no limit)");
            }
            for (var f : g.requiredFields() == null ? List.<String>of() : g.requiredFields()) {
                if (!FIELDS.containsKey(f)) {
                    p.add("Group " + g.code() + ": unknown required field " + f + " (one of " + FIELDS.keySet() + ")");
                }
            }
            if (!g.manualCode() && (g.series() == null || g.series().isBlank())) {
                p.add("Group " + g.code() + ": codes are entered by hand or taken from a series; name the series");
            }
        }
        return p;
    }
}

/** Checks a proposed {@value SupplierAccountGroups#KEY}: well formed, and no group in use is dropped. */
@Component
class SupplierAccountGroupsValidator implements ConfigValueValidator {

    private final ObjectMapper json;
    private final JdbcClient jdbc;

    SupplierAccountGroupsValidator(ObjectMapper json, JdbcClient jdbc) {
        this.json = json;
        this.jdbc = jdbc;
    }

    @Override
    public boolean supports(String key) {
        return SupplierAccountGroups.KEY.equals(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        List<SupplierAccountGroups.Group> groups;
        try {
            groups = SupplierAccountGroups.parse(value, json);
        } catch (IllegalArgumentException e) {
            return List.of(e.getMessage());
        }
        Set<String> codes = new HashSet<>();
        groups.forEach(g -> codes.add(g.code()));
        var p = new ArrayList<String>();
        for (var used : jdbc.sql("SELECT DISTINCT account_group FROM sup.supplier").query(String.class).list()) {
            if (!codes.contains(used)) {
                p.add("Group " + used + " has suppliers; keep it (mark it inactive to stop new records)");
            }
        }
        return p;
    }
}
