package ph.gov.pcso.fas.shared.reporting;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Money expected to come in or go out (MP-6.2-10: cash-flow forecasting): open orders of payment and bills to be
 * collected, approved vouchers to be paid, and so on. Each module offers its open items; the forecast sets them against
 * the funds' bank balances.
 */
public interface CashForecastSource {

    enum Direction { IN, OUT }

    /** {@code expected}: when the money is due; items already overdue keep their due date and fall in the first bucket. */
    record Flow(LocalDate expected, String fundCode, Direction direction, String source, String reference, String counterparty, BigDecimal amount) {
    }

    /** Open items; {@code fundCode} null for all funds. */
    List<Flow> openFlows(String fundCode);
}
