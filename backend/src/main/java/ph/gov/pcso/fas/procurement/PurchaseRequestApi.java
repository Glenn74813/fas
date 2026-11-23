package ph.gov.pcso.fas.procurement;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Purchase requests other modules start (published API of procurement), e.g. inventory replenishment (MP 11-08). */
public interface PurchaseRequestApi {

    /** @param accountCode the account the line charges (for stock items, the inventory account) */
    record DraftLine(String itemCode, String description, String unit, BigDecimal quantity, BigDecimal unitCost, String accountCode) {
    }

    /** @param category one of PCSO's PR categories, when PCSO has defined them */
    record Draft(String fundCode, UUID orgUnitId, String category, String purpose, LocalDate requiredBy, List<DraftLine> lines) {
    }

    record Drafted(UUID id, String status) {
    }

    /** Saves a draft PR as the current user (who needs {@code proc:pr:create}); it is reviewed and submitted in procurement. */
    Drafted draft(Draft draft);
}
