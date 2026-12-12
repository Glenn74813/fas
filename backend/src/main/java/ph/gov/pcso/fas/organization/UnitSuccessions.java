package ph.gov.pcso.fas.organization;

import java.util.UUID;

/** Records against a unit's succession what other modules prepared for it (TOR 1.3): the balance-transfer journal. */
public interface UnitSuccessions {

    /** Notes the balance-transfer journal prepared for the standing succession of {@code fromUnitId}. */
    void recordTransferJournal(long fromUnitId, UUID journalId, String journalRef, long preparedBy);
}
