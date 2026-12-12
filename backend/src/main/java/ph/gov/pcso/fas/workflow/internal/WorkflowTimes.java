package ph.gov.pcso.fas.workflow.internal;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/** Instants as a reader in the Philippines writes them: "12/10/2026 3:05 PM". */
final class WorkflowTimes {

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("MM/dd/yyyy h:mm a", Locale.ENGLISH).withZone(BusinessClock.BUSINESS_ZONE);

    private WorkflowTimes() {
    }

    static String manila(Instant at) {
        return at == null ? "" : WHEN.format(at);
    }
}
