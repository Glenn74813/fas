package ph.gov.pcso.fas.accountspayable.internal;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import ph.gov.pcso.fas.shared.error.Errors;

/**
 * Withholding taxes for a voucher (TOR 11.3), computed from the approved {@code ap.withholding-taxes} table and the
 * supplier's tax category. Pure. Every rate, base and rounding rule comes from the table; none is assumed here.
 *
 * <p>Table entry: {@code {"code":"WC158","name":"...","rate":0.01,"base":"NET_OF_VAT","vatRate":0.12,
 * "rounding":"HALF_UP","categories":["GOODS_VAT"]}}. Base GROSS = the voucher's gross amount; NET_OF_VAT = gross /
 * (1 + vatRate).
 */
final class WithholdingTaxes {

    /**
     * {@code atc}: the BIR alphanumeric tax code printed on BIR Form 2307 (defaults to {@code code}); {@code section}:
     * the part of the form it belongs to, EXPANDED (income payments subject to expanded withholding, the default) or
     * BUSINESS (money payments subject to withholding of business tax).
     */
    record Entry(String code, String name, BigDecimal rate, String base, BigDecimal vatRate, String rounding,
            List<String> categories, String atc, String section) {

        String atcOrCode() {
            return atc == null || atc.isBlank() ? code : atc.trim();
        }

        String sectionOrDefault() {
            return section == null || section.isBlank() ? "EXPANDED" : section.trim();
        }
    }

    static final Set<String> SECTIONS = Set.of("EXPANDED", "BUSINESS", "FINAL");

    record Tax(String code, String name, BigDecimal base, BigDecimal rate, BigDecimal amount) {
    }

    private static final Set<String> BASES = Set.of("GROSS", "NET_OF_VAT");
    private static final Set<String> ROUNDINGS = Set.of("HALF_UP", "HALF_EVEN");

    private WithholdingTaxes() {
    }

    static List<Entry> parse(String json, ObjectMapper mapper) {
        List<Entry> entries;
        try {
            entries = mapper.readValue(json, new TypeReference<List<Entry>>() {
            });
        } catch (Exception e) {
            throw new Errors.RuleViolation("TAX_TABLE_INVALID", "The approved ap.withholding-taxes setting is not a valid tax table");
        }
        for (var e : entries) {
            if (e.code() == null || e.rate() == null || e.rate().signum() < 0 || e.rate().compareTo(BigDecimal.ONE) >= 0
                    || e.base() == null || !BASES.contains(e.base()) || e.rounding() == null || !ROUNDINGS.contains(e.rounding()) || e.categories() == null
                    || ("NET_OF_VAT".equals(e.base()) && (e.vatRate() == null || e.vatRate().signum() <= 0))) {
                throw new Errors.RuleViolation("TAX_TABLE_INVALID", "Tax table entry " + e.code() + " is incomplete: it needs a rate "
                        + "below 1, a base (GROSS or NET_OF_VAT, with vatRate), a rounding (HALF_UP or HALF_EVEN) and categories");
            }
            if (e.section() != null && !e.section().isBlank() && !SECTIONS.contains(e.section().trim())) {
                throw new Errors.RuleViolation("TAX_TABLE_INVALID", "Tax table entry " + e.code() + ": section is EXPANDED, BUSINESS or FINAL");
            }
        }
        return entries;
    }

    /** Taxes for {@code gross} paid to a supplier in {@code category}; empty if the category has none. */
    static List<Tax> compute(List<Entry> table, String category, BigDecimal gross) {
        var out = new ArrayList<Tax>();
        if (category == null) {
            return out;
        }
        for (var e : table) {
            if (!e.categories().contains(category)) {
                continue;
            }
            var mode = RoundingMode.valueOf(e.rounding());
            var base = "GROSS".equals(e.base()) ? gross
                    : gross.divide(BigDecimal.ONE.add(e.vatRate()), MathContext.DECIMAL128).setScale(2, mode);
            var amount = base.multiply(e.rate()).setScale(2, mode);
            out.add(new Tax(e.code(), e.name() == null ? e.code() : e.name(), base, e.rate(), amount));
        }
        return out;
    }
}
