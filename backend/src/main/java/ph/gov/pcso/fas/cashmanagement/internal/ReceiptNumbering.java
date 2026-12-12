package ph.gov.pcso.fas.cashmanagement.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator;

/**
 * Which series numbers the receipts of a collecting office, and each cashier's code in it (setting {@value #KEY}, kept
 * per office; TOR 10.2.1, CL-022). As with the accountable forms each cashier is issued (AF 51, COA Circular 2001-004
 * and GAM Vol. I ch. 5), an office may give each cashier a series of their own: PCSO creates a number series kept per
 * {@code FUND}, {@code ORG_UNIT} and {@code CASHIER} (e.g. {@code AR-{FUND}-{ORG_UNIT}-{CASHIER}-{YYYY}-{SEQ:5}}) and
 * names it here. The cashier's code is the one listed for their sign-in name, else {@code C} and their user number.
 *
 * <p>Value: {@code {"series": "AR_CASHIER", "cashierCodes": {"leo.cashier@pcso.gov.ph": "C01"}, "basis": "..."}}.
 * Without an approved value for the office, its receipts are numbered by the series {@value CollectionService#RECEIPT_SERIES}
 * per fund and office, as before.
 */
@Component
class ReceiptNumbering {

    static final String KEY = "cash.receipt-numbering";
    private static final Pattern SERIES = Pattern.compile("[A-Z][A-Z0-9_]{1,29}");
    private static final Pattern CODE = Pattern.compile("[A-Z0-9-]{1,10}");

    record Settings(String series, Map<String, String> cashierCodes, String basis) {
    }

    /** The series and the scope values a receipt of {@code cashierId} at the office is numbered with. */
    record Use(String series, Map<String, String> scope, String cashierCode) {
    }

    private final ConfigLookup config;
    private final ObjectMapper json;
    private final JdbcClient jdbc;

    ReceiptNumbering(ConfigLookup config, ObjectMapper json, JdbcClient jdbc) {
        this.config = config;
        this.json = json;
        this.jdbc = jdbc;
    }

    Use use(String fund, UUID officeId, String officeCode, long cashierId, LocalDate date) {
        var settings = config.effective(KEY, officeId.toString(), date).map(v -> parse(v.value(), json)).orElse(null);
        var code = cashierCode(settings, cashierId);
        var scope = new LinkedHashMap<String, String>(CollectionService.scope(fund, officeCode));
        scope.put("CASHIER", code);
        return new Use(settings == null ? CollectionService.RECEIPT_SERIES : settings.series(), scope, code);
    }

    private String cashierCode(Settings settings, long cashierId) {
        if (settings != null && settings.cashierCodes() != null && !settings.cashierCodes().isEmpty()) {
            var names = jdbc.sql("SELECT upn, email FROM iam.fas_user WHERE id = :id").param("id", cashierId)
                    .query((rs, n) -> new String[] {rs.getString(1), rs.getString(2)}).optional().orElse(new String[0]);
            for (var name : names) {
                var c = name == null ? null : settings.cashierCodes().get(name.trim().toLowerCase(Locale.ROOT));
                if (c != null) {
                    return c;
                }
            }
        }
        return defaultCode(cashierId);
    }

    static String defaultCode(long cashierId) {
        return "C" + String.format("%03d", cashierId);
    }

    static Settings parse(String value, ObjectMapper json) {
        Settings s;
        try {
            s = json.readValue(value, Settings.class);
        } catch (Exception e) {
            throw new IllegalArgumentException("Give {\"series\": \"AR_CASHIER\", \"cashierCodes\": {\"sign-in name\": \"C01\"}, \"basis\": \"...\"}");
        }
        var series = s.series() == null ? "" : s.series().trim().toUpperCase(Locale.ROOT);
        if (!SERIES.matcher(series).matches()) {
            throw new IllegalArgumentException("Name the number series of the office's receipts (2-30 characters: A-Z, 0-9 and _)");
        }
        var codes = new LinkedHashMap<String, String>();
        for (var e : (s.cashierCodes() == null ? Map.<String, String>of() : s.cashierCodes()).entrySet()) {
            var c = e.getValue() == null ? "" : e.getValue().trim().toUpperCase(Locale.ROOT);
            if (e.getKey() == null || e.getKey().isBlank() || !CODE.matcher(c).matches()) {
                throw new IllegalArgumentException("Give each cashier's sign-in name and a code of 1-10 letters, digits or '-' (e.g. C01)");
            }
            if (codes.containsValue(c)) {
                throw new IllegalArgumentException("Two cashiers have the code " + c + ": each cashier keeps a series of their own");
            }
            codes.put(e.getKey().trim().toLowerCase(Locale.ROOT), c);
        }
        return new Settings(series, codes, s.basis() == null || s.basis().isBlank() ? null : s.basis().trim());
    }
}

/** Checks the setting when proposed and at approval (kept apart from {@link ReceiptNumbering}, which reads settings). */
@Component
class ReceiptNumberingValidator implements ConfigValueValidator {

    private final ObjectMapper json;

    ReceiptNumberingValidator(ObjectMapper json) {
        this.json = json;
    }

    @Override
    public boolean supports(String key) {
        return ReceiptNumbering.KEY.equals(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        try {
            ReceiptNumbering.parse(value, json);
            return List.of();
        } catch (IllegalArgumentException e) {
            return List.of(e.getMessage());
        }
    }
}
