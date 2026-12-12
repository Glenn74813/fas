package ph.gov.pcso.fas.accounting;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Foreign-currency translation for subledger documents (TOR 1.14, 2.1.14; PAS 21.21-22 and 21.28). A document in a
 * foreign currency is booked in pesos at the approved rate in effect on its date (the latest approved rate dated on or
 * before it); a different rate is accepted only with a reason. Monetary items (bank balances, payables, receivables) are
 * posted with their foreign amount kept on the journal line, so period-end revaluation finds them; settling one at a
 * rate other than its carrying rate posts the realized exchange difference to the accounts the posting rules name for
 * {@value #REALIZED_EVENT} (roles {@value #GAIN} and {@value #LOSS}; the currency is the subtype).
 */
public interface ForeignExchangeApi {

    String FUNCTIONAL = "PHP";
    String REALIZED_EVENT = "FX_REALIZED";
    String GAIN = "GAIN";
    String LOSS = "LOSS";

    /**
     * @param rate       pesos per one unit of the currency
     * @param rateDate   the date of the approved rate used (the document date when overridden)
     * @param overridden true when the document gave its own rate (with {@code overrideReason})
     */
    record Translation(String currency, BigDecimal foreignAmount, BigDecimal rate, LocalDate rateDate, BigDecimal php, boolean overridden,
            String overrideReason) {
    }

    /** The currency code to keep on a document: null for pesos (blank or PHP), else an active currency (or a RuleViolation). */
    String foreignCurrency(String currency);

    /** Decimal places of the currency (ISO 4217 minor units). */
    int minorUnits(String currency);

    /**
     * Translates a foreign amount at the approved rate in effect on {@code date}, or at {@code overrideRate} when given
     * (then {@code overrideReason} is required). RuleViolation {@code NO_EXCHANGE_RATE} when no approved rate exists.
     */
    Translation translate(String currency, BigDecimal foreignAmount, LocalDate date, BigDecimal overrideRate, String overrideReason);

    /** What is carried in the ledger for one monetary item: foreign balance and peso carrying amount (debit-positive). */
    record Carrying(BigDecimal foreign, BigDecimal php) {
    }

    /**
     * Posted balance of {@code accountCode} in {@code currency} for one fund, from the lines that carry the currency
     * (revaluations included); {@code subledgerType} null for all subledgers (e.g. a bank account's GL account).
     */
    Carrying carrying(String accountCode, String fundCode, String subledgerType, String subledgerRef, String currency);

    /** Foreign balance of an account (e.g. a foreign-currency bank account) from journals posted on or before {@code asOf}. */
    BigDecimal foreignBalanceAsOf(String accountCode, String fundCode, String currency, LocalDate asOf);

    /**
     * Settling {@code foreignAmount} of a monetary item: a payable ({@code liability}) paid or a receivable collected.
     *
     * @param overrideRate the settlement rate when the document gives its own (with a reason); null for the approved rate
     */
    record SettleRequest(String controlAccount, String fundCode, UUID orgUnitId, String subledgerType, String subledgerRef, String currency,
            BigDecimal foreignAmount, boolean liability, LocalDate date, BigDecimal overrideRate, String overrideReason, String text) {
    }

    /**
     * @param carryingPhp the share of the carrying amount cleared (pro rata to the foreign amount; all of it when settled in full)
     * @param settled     the foreign amount at the settlement rate: the peso cash side the caller posts itself
     * @param realized    realized exchange gain (positive) or loss (negative)
     * @param lines       the control-account line clearing {@code carryingPhp} (with the foreign amount) and, when not nil,
     *                    the realized gain or loss line
     */
    record Settlement(BigDecimal carryingPhp, Translation settled, BigDecimal realized, List<PostingApi.Line> lines) {
    }

    Settlement settle(SettleRequest request);
}
