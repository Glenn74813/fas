package ph.gov.pcso.fas.procurement.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.shared.error.Errors;

@Tag("TOR-24.1.7")
@Tag("TOR-24.2.5")
@Tag("TOR-24.2.6")
class ProcurementRulesTest {

    private static PrLine line(String qty, String cost) {
        return new PrLine(1, 1, "5-01", null, "Ballpen", "box", new BigDecimal(qty), new BigDecimal(cost));
    }

    @Test
    void preCommitmentIsReleasedByShareAndInFullWhenTheLineCloses() {
        var l = line("3", "33.33");
        assertThat(l.getAmount()).isEqualByComparingTo("99.99");
        l.preCommitted(UUID.randomUUID(), l.getAmount());
        l.ordered(new BigDecimal("1"));
        var first = l.preCommitmentFor(new BigDecimal("1"), false);
        assertThat(first).isEqualByComparingTo("33.33");
        l.released(first);
        l.ordered(new BigDecimal("2"));
        assertThat(l.remaining()).isZero();
        assertThat(l.preCommitmentFor(new BigDecimal("2"), true)).isEqualByComparingTo("66.66"); // everything left, never a stray centavo
    }

    @Test
    void cannotOrderMoreThanRemains() {
        var l = line("10", "5");
        l.ordered(new BigDecimal("6"));
        l.cancelled(new BigDecimal("3"));
        assertThat(l.remaining()).isEqualByComparingTo("1");
        assertThatThrownBy(() -> l.ordered(new BigDecimal("2"))).isInstanceOf(Errors.RuleViolation.class)
                .hasFieldOrPropertyWithValue("code", "QUANTITY_EXCEEDS_PR");
    }

    @Test
    void awardIsFixedOnceOrdered() {
        var l = line("10", "5");
        l.awarded(7, new BigDecimal("4.50"), null, 1, Instant.now());
        l.ordered(new BigDecimal("1"));
        assertThatThrownBy(() -> l.awarded(8, new BigDecimal("4.00"), "cheaper", 1, Instant.now())).isInstanceOf(Errors.Conflict.class);
    }

    @Test
    void prCompletesWhenEverythingIsOrderedOrCancelled() {
        var pr = new PurchaseRequest(1, LocalDate.of(2026, 10, 1), Instant.now());
        var a = line("2", "10");
        pr.edit("OPERATING", 1, null, "Supplies", null, List.of(a));
        pr.submitted("PR-1", UUID.randomUUID(), null, UUID.randomUUID(), Instant.now());
        pr.decided(PurchaseRequest.Status.APPROVED, 2L, Instant.now(), null);
        a.ordered(new BigDecimal("1"));
        pr.refreshCompletion(false);
        assertThat(pr.getStatus()).isEqualTo(PurchaseRequest.Status.APPROVED);
        a.ordered(new BigDecimal("1"));
        pr.refreshCompletion(true); // a PO for the last unit is still awaiting approval
        assertThat(pr.getStatus()).isEqualTo(PurchaseRequest.Status.APPROVED);
        pr.refreshCompletion(false);
        assertThat(pr.getStatus()).isEqualTo(PurchaseRequest.Status.COMPLETED);
    }
}
