package ph.gov.pcso.fas.shared.reporting;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * The contractual cash flows of a module's financial assets or liabilities, undiscounted, by the date each falls due,
 * for the maturity analysis PFRS 7 ¶39 asks for (liquidity risk). Each module that holds such items contributes one;
 * the notes group them into time bands.
 */
public interface MaturityProfile {

    /** {@code asset}: a financial asset (inflow) rather than a financial liability (outflow). */
    record Flow(boolean asset, String item, LocalDate due, BigDecimal amount) {
    }

    /** The flows still to come after {@code asOf}, each with its due date (on or before {@code asOf} when already due). */
    List<Flow> flows(LocalDate asOf);
}
