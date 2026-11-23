package ph.gov.pcso.fas.inventory.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("TOR-23.13")
class CostingTest {

    // 10 at 100.00 then 10 at 130.00: 20 in stock worth 2,300.00
    private final List<Costing.Layer> layers = List.of(new Costing.Layer(1, new BigDecimal("10"), new BigDecimal("1000.00"), new BigDecimal("100")),
            new Costing.Layer(2, new BigDecimal("10"), new BigDecimal("1300.00"), new BigDecimal("130")));

    @Test
    void fifoTakesTheOldestLayersAtTheirCost() {
        var i = Costing.issue(Costing.FIFO, layers, new BigDecimal("20"), new BigDecimal("2300.00"), new BigDecimal("12"));
        assertThat(i.totalCost()).isEqualByComparingTo("1260.00");
        assertThat(i.takes()).extracting(Costing.Take::layerId).containsExactly(1L, 2L);
        assertThat(i.takes().get(0).cost()).isEqualByComparingTo("1000.00");
    }

    @Test
    void weightedAveragePricesAtTheAverageButTakesQuantitiesOldestFirst() {
        var i = Costing.issue(Costing.WEIGHTED_AVERAGE, layers, new BigDecimal("20"), new BigDecimal("2300.00"), new BigDecimal("12"));
        assertThat(i.totalCost()).isEqualByComparingTo("1380.00"); // 12 x 115.00
        assertThat(i.takes()).extracting(Costing.Take::layerId).containsExactly(1L, 2L);
        assertThat(i.unitCost(new BigDecimal("12"))).isEqualByComparingTo("115.0000");
    }

    @Test
    void emptyingStockGivesUpExactlyWhatIsLeft() {
        var odd = List.of(new Costing.Layer(1, new BigDecimal("3"), new BigDecimal("100.00"), new BigDecimal("33.3333")));
        assertThat(Costing.issue(Costing.WEIGHTED_AVERAGE, odd, new BigDecimal("3"), new BigDecimal("100.00"), new BigDecimal("3")).totalCost())
                .isEqualByComparingTo("100.00");
        assertThat(Costing.issue(Costing.FIFO, odd, new BigDecimal("3"), new BigDecimal("100.00"), new BigDecimal("1")).totalCost())
                .isEqualByComparingTo("33.33");
        assertThat(Costing.issue(Costing.FIFO, odd, new BigDecimal("3"), new BigDecimal("100.00"), new BigDecimal("3")).totalCost())
                .isEqualByComparingTo("100.00");
    }

    @Test
    void cannotIssueMoreThanInStock() {
        assertThatThrownBy(() -> Costing.issue(Costing.FIFO, layers, new BigDecimal("20"), new BigDecimal("2300.00"), new BigDecimal("21")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Only 20");
    }
}
