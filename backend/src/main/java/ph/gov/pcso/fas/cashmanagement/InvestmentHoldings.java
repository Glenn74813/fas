package ph.gov.pcso.fas.cashmanagement;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Investments on file per bank account, for comparing with the bank's investment statement (TOR 18.2). */
public interface InvestmentHoldings {

    /** A placement: face value and rate as approved; {@code status} ACTIVE or MATURED. */
    record Holding(UUID id, String kind, String issuer, String reference, String fundCode, BigDecimal faceValue, BigDecimal cost,
            BigDecimal annualRate, LocalDate placedOn, LocalDate maturesOn, String status, LocalDate maturedOn) {
    }

    /** The account's approved placements held on {@code asOf}: placed on or before it and not matured before it. */
    List<Holding> heldOn(long bankAccountId, LocalDate asOf);
}
