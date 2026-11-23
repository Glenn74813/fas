package ph.gov.pcso.fas.inventory.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.shared.error.Errors;

/** Inventory aging (MP-11.2-11): stock on hand is the newest arrivals; buckets are the user's limits. */
@Tag("MP-11.2-11")
class InventoryAgingTest {

    static InventoryAging.Arrival a(String date, String qty) {
        return new InventoryAging.Arrival(LocalDate.parse(date), new BigDecimal(qty));
    }

    @Test
    void stockOnHandIsTheNewestArrivals() {
        var newestFirst = List.of(a("2031-06-01", "5"), a("2031-03-01", "10"), a("2030-01-01", "20"));
        assertThat(InventoryAging.portions(new BigDecimal("12"), newestFirst)).containsExactly(
                new InventoryAging.Portion(LocalDate.parse("2031-06-01"), new BigDecimal("5")),
                new InventoryAging.Portion(LocalDate.parse("2031-03-01"), new BigDecimal("7")));
        // more on hand than recorded arrivals (e.g. an opening balance): the rest is older than all of them
        assertThat(InventoryAging.portions(new BigDecimal("40"), newestFirst)).last()
                .isEqualTo(new InventoryAging.Portion(null, new BigDecimal("5")));
    }

    @Test
    void bucketsFollowTheLimits() {
        var limits = InventoryAging.limits(List.of(90, 30, 30));
        assertThat(limits).containsExactly(30, 90);
        assertThat(InventoryAging.labels(limits)).containsExactly("0–30 days", "31–90 days", "Over 90 days");
        assertThat(List.of(0L, 30L, 31L, 90L, 91L)).extracting(d -> InventoryAging.bucket(d, limits)).containsExactly(0, 0, 1, 1, 2);
        assertThat(InventoryAging.bucket(null, limits)).isEqualTo(2);
        assertThat(InventoryAging.limits(null)).isEqualTo(InventoryAging.DEFAULT_BUCKETS);
        assertThatThrownBy(() -> InventoryAging.limits(List.of(0, 30))).isInstanceOf(Errors.RuleViolation.class);
    }
}
