package ph.gov.pcso.fas.accountsreceivable;

import java.util.Optional;
import java.util.UUID;

/** Lookups on the agent's master file (TOR 25.2) for revenue allocation. */
public interface AgentDirectory {

    record AgentRef(long id, UUID publicId, String agencyCode, String agencyName, long branchUnitId, boolean active) {
    }

    Optional<AgentRef> findByCode(String agencyCode);

    Optional<AgentRef> findById(long id);
}
