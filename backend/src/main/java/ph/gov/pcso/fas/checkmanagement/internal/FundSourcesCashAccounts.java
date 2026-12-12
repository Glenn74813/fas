package ph.gov.pcso.fas.checkmanagement.internal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.accounting.ChartApi;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;

/**
 * Which accounts count as cash in the statement of sources and application of funds (TOR 15.2): the approved,
 * effective-dated setting {@value #KEY}, JSON {@code {"accounts": ["101"], "includeBankAccounts": true}}. Each code
 * takes the accounts below it (by the chart's hierarchy, or, for a UACS group that is not itself an account, every
 * account whose code starts with it); {@code includeBankAccounts} adds the cash account of every PCSO bank account.
 * Until PCSO's list is approved the placeholder (UACS 101 Cash and Cash Equivalents, plus the bank accounts' cash
 * accounts) is in force and the statement says so.
 *
 * <p>Kept apart from {@code fr.cash-accounts} (the statement of cash flows' cash and cash equivalents) because that
 * setting has no value in force until approved and names exact accounts only; PCSO may approve the same list in both.
 */
@Component
class FundSourcesCashAccounts {

    static final String KEY = "checks.fund-sources.cash-accounts";

    record Choice(List<String> accounts, boolean includeBankAccounts) {
    }

    private final ConfigLookup config;
    private final ObjectMapper json;

    FundSourcesCashAccounts(ConfigLookup config, ObjectMapper json) {
        this.config = config;
        this.json = json;
    }

    /** The setting in force on a date (the placeholder when none is approved). */
    ConfigLookup.Value inForce(LocalDate date) {
        return config.effective(KEY, date).orElseThrow(() -> new IllegalStateException("No value or placeholder for " + KEY));
    }

    Choice choice(ConfigLookup.Value v) {
        return parse(v.value(), json);
    }

    static Choice parse(String value, ObjectMapper json) {
        JsonNode n;
        try {
            n = json.readTree(value);
        } catch (Exception e) {
            throw new IllegalArgumentException("Give JSON, e.g. {\"accounts\": [\"101\"], \"includeBankAccounts\": true}");
        }
        if (n == null || !n.isObject() || !n.has("accounts") || !n.get("accounts").isArray()) {
            throw new IllegalArgumentException("Give the list of accounts, e.g. {\"accounts\": [\"101\"], \"includeBankAccounts\": true}");
        }
        var codes = new ArrayList<String>();
        for (var c : n.get("accounts")) {
            var code = c.isTextual() ? c.asText().trim().toUpperCase(Locale.ROOT) : "";
            if (code.isEmpty() || code.length() > 30) {
                throw new IllegalArgumentException("Each account is a code of 1 to 30 characters");
            }
            if (codes.contains(code)) {
                throw new IllegalArgumentException("Account " + code + " is listed twice");
            }
            codes.add(code);
        }
        var banks = !n.has("includeBankAccounts") || n.get("includeBankAccounts").asBoolean(true);
        if (n.has("includeBankAccounts") && !n.get("includeBankAccounts").isBoolean()) {
            throw new IllegalArgumentException("includeBankAccounts is true or false");
        }
        if (codes.isEmpty() && !banks) {
            throw new IllegalArgumentException("Name at least one account, or include the bank accounts");
        }
        return new Choice(List.copyOf(codes), banks);
    }

    /** The codes no account of the chart is or falls under. */
    static List<String> unknown(Choice c, List<ChartApi.AccountRef> chart) {
        return c.accounts().stream().filter(code -> chart.stream().noneMatch(a -> a.code().equals(code) || a.code().startsWith(code))).toList();
    }

    /** The ids of the accounts counted as cash: each listed account and the accounts below it, and the bank accounts' cash accounts. */
    static Set<Long> resolve(Choice c, List<ChartApi.AccountRef> chart, List<String> bankGlCodes) {
        var listed = new HashSet<Long>();
        chart.stream().filter(a -> c.accounts().contains(a.code())).forEach(a -> listed.add(a.id()));
        var banks = c.includeBankAccounts() ? new HashSet<>(bankGlCodes) : Set.<String>of();
        var out = new HashSet<Long>();
        for (var a : chart) {
            var under = a.selfAndAncestorIds() != null && a.selfAndAncestorIds().stream().anyMatch(listed::contains);
            var byPrefix = c.accounts().stream().anyMatch(code -> a.code().startsWith(code));
            if (under || byPrefix || banks.contains(a.code())) {
                out.add(a.id());
            }
        }
        return out;
    }
}
