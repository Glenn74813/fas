package ph.gov.pcso.fas.billing.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator;

/** Names shared by the billing services. */
final class Bill {
    static final String MODULE = "billing";
    static final String READ = "bill:read";
    static final String CUSTOMER_MANAGE = "bill:customer:manage";
    static final String CREATE = "bill:bill:create";
    static final String PAYMENT = "bill:payment:record";
    static final String TEMPLATE_MANAGE = "bill:template:manage";
    static final String EIS_ADMIN = "bill:eis:admin";

    static final String TEMPLATE_WORKFLOW = "BILL_TEMPLATE";
    static final String CANCEL_WORKFLOW = "BILL_CANCEL";

    static final String BILL_SERIES = "E_BILL";
    static final String INVOICE_SERIES = "E_INVOICE";
    static final String RECEIPT_SERIES = "E_RECEIPT";

    /** Posting-rule event; roles RECEIVABLE, REVENUE (subtype revenue code), OUTPUT_TAX (subtype tax code), CASH (subtype method), ADVANCES. */
    static final String EVENT = "BILLING";

    static final String TAX_KEY = "bill.tax-rates";
    static final String PRIORITY_KEY = "bill.payment-priority";
    static final String SELLER_KEY = "bill.seller";
    static final String COLLECTION_KEY = "bill.collection-instructions";
    static final String REALTIME_KEY = "bill.eis-realtime";
    static final String MANDATORY_KEY = "bill.eis-mandatory";
    static final String CASHIER_TAX_KEY = "bill.cashier-tax-codes";

    private Bill() {
    }
}

/** PCSO's approved billing settings (none seeded). */
@Component
class BillSettings {

    record Taxes(List<BillRules.Tax> taxes, UUID versionId) {
        Optional<BillRules.Tax> find(String code) {
            return taxes.stream().filter(t -> t.code().equals(code)).findFirst();
        }
    }

    /**
     * @param vatRegistered false for a non-VAT taxpayer; VAT-registered when not given
     * @param ptiNumber     the Permit to Issue electronic invoices (RMC 98-2026), printed on every e-invoice
     */
    @com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown = true)
    record Seller(String tin, String name, String address, String branchCode, String businessName, String email, Boolean vatRegistered, String ptiNumber) {
    }

    private final ConfigLookup config;
    private final ObjectMapper json;

    BillSettings(ConfigLookup config, ObjectMapper json) {
        this.config = config;
        this.json = json;
    }

    Taxes taxes(LocalDate date) {
        return config.effective(Bill.TAX_KEY, date).map(v -> new Taxes(BillRules.parseTaxes(v.value(), json), v.versionId()))
                .orElse(new Taxes(List.of(), null));
    }

    /** Nature of collection to tax code, for cashier receipts. */
    java.util.Map<String, String> cashierTaxCodes(LocalDate date) {
        return config.effective(Bill.CASHIER_TAX_KEY, date).map(v -> parseCashierTaxes(v.value(), json)).orElse(java.util.Map.of());
    }

    static java.util.Map<String, String> parseCashierTaxes(String value, ObjectMapper json) {
        try {
            return json.readValue(value, new com.fasterxml.jackson.core.type.TypeReference<java.util.LinkedHashMap<String, String>>() {
            });
        } catch (Exception e) {
            throw new IllegalArgumentException("Give a JSON object of nature of collection to tax code, e.g. {\"RENT\": \"VAT\"}");
        }
    }

    Optional<List<String>> priority(LocalDate date) {
        return config.effective(Bill.PRIORITY_KEY, date).map(v -> BillRules.parsePriority(v.value(), json));
    }

    /** PCSO's default collection instructions (TOR 16.5), printed when the bill and its customer give none. */
    Optional<String> collectionInstructions(LocalDate date) {
        return config.effective(Bill.COLLECTION_KEY, date).map(v -> v.value().strip()).filter(v -> !v.isEmpty());
    }

    Optional<Seller> seller(LocalDate date) {
        return config.effective(Bill.SELLER_KEY, date).map(v -> {
            try {
                return json.readValue(v.value(), Seller.class);
            } catch (Exception e) {
                throw new Errors.RuleViolation("SELLER_INVALID", "The approved " + Bill.SELLER_KEY + " is not valid");
            }
        });
    }

    /** Real-time EIS reporting is on unless PCSO approved turning it off (and it is not mandatory). */
    boolean realtime(LocalDate date) {
        if (flag(Bill.MANDATORY_KEY, date)) {
            return true;
        }
        return config.effective(Bill.REALTIME_KEY, date).map(v -> Boolean.parseBoolean(v.value().trim())).orElse(false);
    }

    private boolean flag(String key, LocalDate date) {
        return config.effective(key, date).map(v -> Boolean.parseBoolean(v.value().trim())).orElse(false);
    }
}

/**
 * Checks the billing settings when proposed and at approval. Real-time EIS reporting cannot be switched off while
 * PCSO has marked it mandatory (TOR 26.4.1.4); changes go through the settings' maker-checker and audit like any other.
 */
@Component
class BillConfigValidator implements ConfigValueValidator {

    private final ObjectMapper json;
    private final JdbcClient jdbc;
    private final BusinessClock clock;

    BillConfigValidator(ObjectMapper json, JdbcClient jdbc, BusinessClock clock) {
        this.json = json;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    public boolean supports(String key) {
        return List.of(Bill.TAX_KEY, Bill.PRIORITY_KEY, Bill.SELLER_KEY, Bill.REALTIME_KEY, Bill.MANDATORY_KEY, Bill.CASHIER_TAX_KEY).contains(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        var problems = new ArrayList<String>();
        try {
            switch (key) {
                case Bill.TAX_KEY -> BillRules.parseTaxes(value, json);
                case Bill.PRIORITY_KEY -> BillRules.parsePriority(value, json);
                case Bill.CASHIER_TAX_KEY -> BillSettings.parseCashierTaxes(value, json);
                case Bill.SELLER_KEY -> {
                    var s = json.readValue(value, BillSettings.Seller.class);
                    if (s.tin() == null || s.tin().isBlank() || s.name() == null || s.name().isBlank()) {
                        problems.add("The seller needs at least its TIN and registered name");
                    }
                }
                default -> {
                    var v = value.trim();
                    if (!v.equals("true") && !v.equals("false")) {
                        problems.add("Give true or false");
                    } else if (key.equals(Bill.REALTIME_KEY) && v.equals("false") && mandatoryNow()) {
                        problems.add("BIR real-time reporting is marked mandatory (" + Bill.MANDATORY_KEY + "); it cannot be switched off");
                    }
                }
            }
        } catch (IllegalArgumentException e) {
            problems.add(e.getMessage());
        } catch (Exception e) {
            problems.add("Not valid JSON for " + key);
        }
        return problems;
    }

    private boolean mandatoryNow() {
        return jdbc.sql("""
                SELECT TOP 1 value_text FROM cfg.config_version WHERE config_key = :k AND scope_ref = '' AND status = 'APPROVED'
                  AND effective_from <= :d AND (effective_to IS NULL OR effective_to >= :d) ORDER BY effective_from DESC""")
                .param("k", Bill.MANDATORY_KEY).param("d", clock.today()).query(String.class).optional().map(v -> Boolean.parseBoolean(v.trim()))
                .orElse(false);
    }
}
