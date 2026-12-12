package ph.gov.pcso.fas.cashmanagement;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Collections from sales in the collecting bank accounts and their transfers to the funds' own accounts (TOR 10.1.15),
 * supplied by the module that receives the agents' remittances (receivables). Cash management reads it for the
 * breakdown of fund transfers of collections; it is optional (absent, the breakdown shows other collections only).
 */
public interface SalesCollectionTransfers {

    /** Remittances applied in the period, distributed to a fund, held in a collecting account. */
    record Allocation(long collectingAccountId, String fundCode, long remittances, BigDecimal amount) {
    }

    /** A transfer of a fund's collections from a collecting account to the fund's account; {@code status} PENDING or POSTED. */
    record Transfer(UUID id, long collectingAccountId, long fundAccountId, String fundCode, LocalDate date, String reference, BigDecimal amount,
            String status, UUID journalId) {
    }

    /** Sales collections allocated to the funds, by remittance date from {@code from} to {@code to}. */
    List<Allocation> allocated(LocalDate from, LocalDate to);

    /** Transfers of sales collections dated from {@code from} to {@code to}, pending approval or posted. */
    List<Transfer> transfers(LocalDate from, LocalDate to);
}
