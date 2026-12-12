package ph.gov.pcso.fas.cashmanagement;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * The approved split of each game's sales among the funds (revenue allocation rules), supplied by the revenue module so
 * the breakdown of fund transfers of collections (TOR 10.1.15) shows the ratios the sales collections were allocated by.
 * Optional: absent, the breakdown shows the legal shares only.
 */
public interface GameFundRatios {

    /** One game: its share per fund (categories of a fund added together) and the authority for them. */
    record GameRatio(String game, String gameName, String productLine, Map<String, BigDecimal> fundShares, String basis) {
    }

    /** Every game's ratios in force on {@code date}. */
    List<GameRatio> ratios(LocalDate date);
}
