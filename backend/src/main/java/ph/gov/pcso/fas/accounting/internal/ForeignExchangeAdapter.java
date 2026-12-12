package ph.gov.pcso.fas.accounting.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Types;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Map;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.ForeignExchangeApi;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.shared.error.Errors;

/**
 * {@link ForeignExchangeApi} over the approved exchange rates and the posted foreign-currency journal lines (TOR 1.14,
 * 2.1.14; PAS 21). An overridden rate is written to the audit trail with its reason.
 */
@Component
class ForeignExchangeAdapter implements ForeignExchangeApi {

    private final ExchangeRateService rates;
    private final AccountDetermination rules;
    private final JdbcClient jdbc;
    private final AuditTrail audit;

    ForeignExchangeAdapter(ExchangeRateService rates, AccountDetermination rules, JdbcClient jdbc, AuditTrail audit) {
        this.rates = rates;
        this.rules = rules;
        this.jdbc = jdbc;
        this.audit = audit;
    }

    @Override
    public String foreignCurrency(String currency) {
        if (currency == null || currency.isBlank()) {
            return null;
        }
        var code = currency.trim().toUpperCase(Locale.ROOT);
        if (FUNCTIONAL.equals(code)) {
            return null;
        }
        return rates.currency(code).filter(ExchangeRateService.Currency::active).map(ExchangeRateService.Currency::code)
                .orElseThrow(() -> new Errors.RuleViolation("UNKNOWN_CURRENCY", "Currency " + code + " is not an active currency; choose one maintained under Foreign currency"));
    }

    @Override
    public int minorUnits(String currency) {
        var code = currency == null ? FUNCTIONAL : currency.trim().toUpperCase(Locale.ROOT);
        return rates.currency(code).map(ExchangeRateService.Currency::minorUnits).orElse(2);
    }

    @Override
    public Translation translate(String currency, BigDecimal foreignAmount, LocalDate date, BigDecimal overrideRate, String overrideReason) {
        var code = foreignCurrency(currency);
        if (code == null) {
            throw new Errors.RuleViolation("FUNCTIONAL_CURRENCY", "Pesos need no translation");
        }
        if (foreignAmount == null || foreignAmount.signum() < 0) {
            throw new Errors.RuleViolation("INVALID_FOREIGN_AMOUNT", "Give the amount in " + code);
        }
        var minor = minorUnits(code);
        if (foreignAmount.stripTrailingZeros().scale() > minor) {
            throw new Errors.RuleViolation("INVALID_FOREIGN_AMOUNT", code + " amounts have at most " + minor + " decimal places");
        }
        if (overrideRate != null) {
            if (overrideRate.signum() <= 0 || overrideRate.stripTrailingZeros().scale() > 8 || overrideRate.compareTo(new BigDecimal("1000000")) >= 0) {
                throw new Errors.RuleViolation("INVALID_RATE", "Give the peso amount of one " + code + ", positive, up to 8 decimal places");
            }
            if (overrideReason == null || overrideReason.isBlank() || overrideReason.length() > 500) {
                throw new Errors.RuleViolation("RATE_OVERRIDE_REASON", "A rate other than the approved " + code + " rate of " + date
                        + " needs a reason (up to 500 characters), e.g. the bank's actual conversion rate");
            }
            var approved = rates.effective(code, date);
            audit.record(AuditEntry.of(JournalService.MODULE, "fx", "RATE_OVERRIDDEN").object("Currency", code).transactionRef(code + " " + date)
                    .reason(overrideReason.trim()).after(Map.of("rate", overrideRate.toPlainString(),
                            "approvedRate", approved.map(r -> r.rate().toPlainString()).orElse("none"))).build());
            return new Translation(code, foreignAmount, CostAllocationService.plain(overrideRate), date, php(foreignAmount, overrideRate), true,
                    overrideReason.trim());
        }
        var rate = rates.effective(code, date).orElseThrow(() -> new Errors.RuleViolation("NO_EXCHANGE_RATE",
                "No approved " + code + " rate on or before " + date + "; enter or upload the reference rate and have it approved"));
        return new Translation(code, foreignAmount, rate.rate(), rate.rateDate(), php(foreignAmount, rate.rate()), false, null);
    }

    static BigDecimal php(BigDecimal foreign, BigDecimal rate) {
        return foreign.multiply(rate).setScale(2, RoundingMode.HALF_UP);
    }

    @Override
    public Carrying carrying(String accountCode, String fundCode, String subledgerType, String subledgerRef, String currency) {
        return jdbc.sql("""
                SELECT COALESCE(SUM(l.fc_debit - l.fc_credit), 0), COALESCE(SUM(l.debit - l.credit), 0)
                FROM acct.journal_line l
                JOIN acct.journal j ON j.id = l.journal_id
                JOIN acct.account a ON a.id = l.account_id
                WHERE a.code = :a AND l.fund_code = :f AND l.fc_currency = :c AND j.status IN ('POSTED', 'REVERSED')
                  AND (:st IS NULL OR (l.subledger_type = :st AND l.subledger_ref = :sr))""")
                .param("a", accountCode).param("f", fundCode).param("c", currency)
                .param("st", new SqlParameterValue(Types.NVARCHAR, subledgerType)).param("sr", new SqlParameterValue(Types.NVARCHAR, subledgerRef))
                .query((rs, n) -> new Carrying(rs.getBigDecimal(1).setScale(4, RoundingMode.HALF_UP), rs.getBigDecimal(2).setScale(2, RoundingMode.HALF_UP)))
                .single();
    }

    @Override
    public BigDecimal foreignBalanceAsOf(String accountCode, String fundCode, String currency, LocalDate asOf) {
        return jdbc.sql("""
                SELECT COALESCE(SUM(l.fc_debit - l.fc_credit), 0)
                FROM acct.journal_line l
                JOIN acct.journal j ON j.id = l.journal_id
                JOIN acct.account a ON a.id = l.account_id
                WHERE a.code = :a AND l.fund_code = :f AND l.fc_currency = :c AND j.status IN ('POSTED', 'REVERSED') AND j.posting_date <= :d""")
                .param("a", accountCode).param("f", fundCode).param("c", currency).param("d", asOf).query(BigDecimal.class).single()
                .setScale(2, RoundingMode.HALF_UP);
    }

    @Override
    public Settlement settle(SettleRequest r) {
        var code = foreignCurrency(r.currency());
        if (code == null) {
            throw new Errors.RuleViolation("FUNCTIONAL_CURRENCY", "Pesos need no settlement translation");
        }
        if (r.foreignAmount() == null || r.foreignAmount().signum() <= 0) {
            throw new Errors.RuleViolation("INVALID_FOREIGN_AMOUNT", "Give the " + code + " amount settled");
        }
        var c = carrying(r.controlAccount(), r.fundCode(), r.subledgerType(), r.subledgerRef(), code);
        var sign = r.liability() ? BigDecimal.ONE.negate() : BigDecimal.ONE;
        var outstanding = c.foreign().multiply(sign);
        var outstandingPhp = c.php().multiply(sign);
        if (outstanding.compareTo(r.foreignAmount()) < 0) {
            throw new Errors.RuleViolation("FX_NOT_OUTSTANDING", "Only " + code + " " + outstanding.stripTrailingZeros().toPlainString() + " is outstanding on "
                    + r.controlAccount() + (r.subledgerRef() == null ? "" : " for " + r.subledgerRef()) + "; cannot settle "
                    + r.foreignAmount().toPlainString());
        }
        var portion = outstanding.compareTo(r.foreignAmount()) == 0 ? outstandingPhp
                : outstandingPhp.multiply(r.foreignAmount()).divide(outstanding, 2, RoundingMode.HALF_UP);
        var settled = translate(code, r.foreignAmount(), r.date(), r.overrideRate(), r.overrideReason());
        var carryingRate = portion.signum() > 0 ? portion.divide(r.foreignAmount(), 8, RoundingMode.HALF_UP) : settled.rate();
        var lines = new ArrayList<PostingApi.Line>();
        var text = r.text() == null ? "Settlement in " + code : r.text();
        if (r.liability()) {
            lines.add(new PostingApi.Line(r.controlAccount(), r.fundCode(), r.orgUnitId(), portion, null, text, r.subledgerType(), r.subledgerRef(),
                    new PostingApi.Foreign(code, r.foreignAmount(), BigDecimal.ZERO, carryingRate)));
        } else {
            lines.add(new PostingApi.Line(r.controlAccount(), r.fundCode(), r.orgUnitId(), null, portion, text, r.subledgerType(), r.subledgerRef(),
                    new PostingApi.Foreign(code, BigDecimal.ZERO, r.foreignAmount(), carryingRate)));
        }
        // paying more pesos for a liability, or receiving fewer for an asset, is a loss (PAS 21.28)
        var realized = r.liability() ? portion.subtract(settled.php()) : settled.php().subtract(portion);
        if (realized.signum() != 0) {
            var memo = "Realized exchange " + (realized.signum() > 0 ? "gain" : "loss") + " · " + code + " " + r.foreignAmount().toPlainString() + " carried at "
                    + carryingRate.stripTrailingZeros().toPlainString() + ", settled at " + settled.rate().stripTrailingZeros().toPlainString();
            if (realized.signum() > 0) {
                lines.add(new PostingApi.Line(rules.account(REALIZED_EVENT, GAIN, r.fundCode(), code, r.date()), r.fundCode(), r.orgUnitId(), null,
                        realized, memo, null, null));
            } else {
                lines.add(new PostingApi.Line(rules.account(REALIZED_EVENT, LOSS, r.fundCode(), code, r.date()), r.fundCode(), r.orgUnitId(), realized.negate(),
                        null, memo, null, null));
            }
        }
        return new Settlement(portion, settled, realized, lines);
    }
}
