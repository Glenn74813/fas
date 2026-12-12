package ph.gov.pcso.fas.accounting.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.imports.ImportType;

/**
 * Exchange-rate upload (TOR 2.1.14): the Bangko Sentral ng Pilipinas reference rates (or any other source PCSO adopts)
 * as CSV or Excel, one row per currency and date, through the standard import pipeline: format and column checks,
 * duplicates within the file and against approved rates, the control total of the rates, preview, then approval by
 * someone other than the uploader ({@code IMPORT_EXCHANGE_RATES}, step permission {@code acct:fx:approve}). Only on that
 * approval do the rates take effect; a row for a date that already has a different approved rate is its correction and
 * supersedes it. Each row's source must be an approved rate source and its change from the previous approved rate
 * within the approved hard limit (TOR 2.1.14); with no limit set, a rate that moves more than {@value #JUMP_PERCENT}%
 * is refused as a likely typing or file error (enter it singly with its source if it is real). A change above the
 * approved tolerance is kept on the rate as a warning.
 */
@Component
class ExchangeRateImport implements ImportType {

    static final int JUMP_PERCENT = 20;
    static final String DEFAULT_SOURCE = "BSP reference rate";

    private final ExchangeRateService rates;
    private final org.springframework.jdbc.core.simple.JdbcClient jdbc;

    ExchangeRateImport(ExchangeRateService rates, org.springframework.jdbc.core.simple.JdbcClient jdbc) {
        this.rates = rates;
        this.jdbc = jdbc;
    }

    /** What the upload wrote, read back after commit (TOR 1.19). */
    @Override
    public java.util.Optional<Reconciliation> reconcile(String jobId) {
        return java.util.Optional.of(jdbc.sql("SELECT COUNT(*), COALESCE(SUM(rate), 0) FROM acct.exchange_rate WHERE import_job_id = :j AND status = 'APPROVED'").param("j", java.util.UUID.fromString(jobId)).query((rs, n) -> new Reconciliation(rs.getLong(1), rs.getBigDecimal(2))).single());
    }

    @Override
    public String code() {
        return "EXCHANGE_RATES";
    }

    @Override
    public String name() {
        return "Exchange rates (BSP reference rates)";
    }

    @Override
    public String requiredPermission() {
        return ExchangeRateService.MAINTAIN;
    }

    @Override
    public List<Column> columns() {
        return List.of(
                new Column("rate_date", true, ColumnType.DATE, 10, "Date the rate applies to (yyyy-mm-dd)"),
                new Column("currency", true, ColumnType.CODE, 3, "ISO 4217 code of an active currency, e.g. USD"),
                new Column("rate", true, ColumnType.DECIMAL, 20, "Pesos per one unit of the currency, up to 8 decimal places"),
                new Column("source", false, ColumnType.TEXT, 200, "Source of the rate; defaults to \"" + DEFAULT_SOURCE + "\""),
                new Column("rate_type", false, ColumnType.CODE, 12, "CLOSING, AVERAGE or TRANSACTION (the default)"));
    }

    private static String currency(Map<String, String> row) {
        return row.get("currency").trim().toUpperCase(Locale.ROOT);
    }

    private static String type(Map<String, String> row) {
        var t = row.get("rate_type");
        return t == null || t.isBlank() ? ExchangeRateService.DEFAULT_TYPE : t.trim().toUpperCase(Locale.ROOT);
    }

    private static String source(Map<String, String> row) {
        return row.get("source") == null || row.get("source").isBlank() ? DEFAULT_SOURCE : row.get("source").trim();
    }

    @Override
    public List<String> validate(Map<String, String> row, ValidationContext ctx) {
        var errors = new ArrayList<String>();
        var code = currency(row);
        var date = LocalDate.parse(row.get("rate_date"));
        var c = rates.currency(code);
        if (ExchangeRateService.FUNCTIONAL.equals(code)) {
            errors.add("PHP is the functional currency; its rate is always 1");
        } else if (c.isEmpty() || !c.get().active()) {
            errors.add("Currency " + code + " is not an active currency; add it under Foreign currency first");
        }
        if (date.isAfter(ctx.today())) {
            errors.add("A rate cannot be dated in the future");
        }
        var rate = new BigDecimal(row.get("rate"));
        if (rate.signum() <= 0 || rate.stripTrailingZeros().scale() > 8 || rate.compareTo(new BigDecimal("1000000")) >= 0) {
            errors.add("The rate must be positive, below 1,000,000, with up to 8 decimal places");
        }
        if (!FxSettings.RATE_TYPES.contains(type(row))) {
            errors.add("rate_type must be CLOSING, AVERAGE or TRANSACTION");
        }
        if (errors.isEmpty()) {
            try {
                rates.checkedSource(source(row), date);
            } catch (ph.gov.pcso.fas.shared.error.DomainException e) {
                errors.add(e.getMessage());
            }
            if (rates.pendingExists(code, date, type(row))) {
                errors.add("A " + code + " rate for " + date + " is already waiting for approval");
            }
            try {
                var v = rates.variance(code, type(row), date, rate); // refused above the approved hard limit
                if (v.percent() != null && v.percent().abs().compareTo(BigDecimal.valueOf(JUMP_PERCENT)) > 0) {
                    errors.add("The rate differs by " + v.percent().abs().setScale(2, RoundingMode.HALF_UP).toPlainString() + "% from the approved "
                            + code + " rate of " + v.previousDate() + " (" + v.previousRate().stripTrailingZeros().toPlainString() + "); check the file");
                }
            } catch (ph.gov.pcso.fas.shared.error.DomainException e) {
                errors.add(e.getMessage());
            }
        }
        return errors;
    }

    @Override
    public List<String> validateFile(List<Map<String, String>> rows) {
        var seen = new HashSet<String>();
        var errors = new ArrayList<String>();
        for (var r : rows) {
            if (!seen.add(currency(r) + "#" + type(r) + "#" + r.get("rate_date"))) {
                errors.add("Two rates for " + currency(r) + " on " + r.get("rate_date"));
            }
        }
        return errors;
    }

    @Override
    public String duplicateKey(Map<String, String> row) {
        return currency(row) + "#" + row.get("rate_date") + "#" + new BigDecimal(row.get("rate")).stripTrailingZeros().toPlainString() + "#" + type(row);
    }

    /** The same rate is already approved for that currency and date. */
    @Override
    public boolean alreadyCommitted(String key) {
        var p = key.split("#");
        var type = p.length > 3 ? p[3] : ExchangeRateService.DEFAULT_TYPE;
        return rates.approvedOn(p[0], LocalDate.parse(p[1]), type).filter(r -> r.compareTo(new BigDecimal(p[2])) == 0).isPresent();
    }

    @Override
    public Optional<String> controlTotalColumn() {
        return Optional.of("rate");
    }

    @Override
    public void commit(List<Map<String, String>> rows, CommitContext ctx) {
        for (var r : rows) {
            var date = LocalDate.parse(r.get("rate_date"));
            rates.importApproved(currency(r), date, new BigDecimal(r.get("rate")), rates.checkedSource(source(r), date), type(r),
                    ctx.uploaderUserId(), ctx.approverUserId(), ctx.jobId());
        }
    }
}
