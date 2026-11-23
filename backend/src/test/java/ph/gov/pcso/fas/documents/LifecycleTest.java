package ph.gov.pcso.fas.documents;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class LifecycleTest {

    @Test
    void moduleStatusesAndAuditedActionsMapOntoTheSharedStages() {
        assertThat(Lifecycle.of("DRAFT")).isEqualTo(Lifecycle.Stage.DRAFT);
        assertThat(Lifecycle.of("PENDING_APPROVAL")).isEqualTo(Lifecycle.Stage.PENDING_APPROVAL);
        assertThat(Lifecycle.of("CANCEL_PENDING")).isEqualTo(Lifecycle.Stage.PENDING_APPROVAL);
        assertThat(Lifecycle.of("PAID")).isEqualTo(Lifecycle.Stage.POSTED);
        assertThat(Lifecycle.of("HAS_ERRORS")).isEqualTo(Lifecycle.Stage.FAILED);
        assertThat(Lifecycle.of("UNMATCHED")).isEqualTo(Lifecycle.Stage.PENDING_RECONCILIATION);
        assertThat(Lifecycle.of("returned")).isEqualTo(Lifecycle.Stage.RETURNED);
        assertThat(Lifecycle.of("SOMETHING_ELSE")).isEqualTo(Lifecycle.Stage.RECORDED);
        assertThat(Lifecycle.ofAction("JOURNAL_DRAFTED")).isEqualTo(Lifecycle.Stage.DRAFT);
        assertThat(Lifecycle.ofAction("DV_CANCEL_REQUESTED")).isEqualTo(Lifecycle.Stage.SUBMITTED);
        assertThat(Lifecycle.ofAction("DV_PAID")).isEqualTo(Lifecycle.Stage.POSTED);
        assertThat(Lifecycle.ofAction("IAR_REJECTED")).isEqualTo(Lifecycle.Stage.REJECTED);
        assertThat(Lifecycle.ofAction("DOCUMENT_PRINTED")).isEqualTo(Lifecycle.Stage.RECORDED);
        assertThat(Lifecycle.Stage.RETURNED.label()).isEqualTo("Returned for correction");
    }
}
