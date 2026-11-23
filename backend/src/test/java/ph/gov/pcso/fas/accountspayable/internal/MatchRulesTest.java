package ph.gov.pcso.fas.accountspayable.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The three-way match rules (TOR 13.3, 22.4.9) with synthetic quantities, prices and tolerances. */
@Tag("TOR-13.3")
class MatchRulesTest {

    static final UUID UNIT = UUID.randomUUID();

    static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    static MatchRules.Open open(long id, String qty, String amount, String cost) {
        return new MatchRules.Open(id, "IAR-" + id, "DR-" + id, UNIT, d(qty), d(amount), d(cost));
    }

    @Test
    void matchesAtThePoPriceTakingReceiptsOldestFirst() {
        var r = MatchRules.line(1, d("70"), d("10.00"), d("10.00"), List.of(open(1, "60", "600.00", "10"), open(2, "40", "400.00", "10")),
                MatchRules.Tolerance.NONE);
        assertThat(r.exceptions()).isEmpty();
        assertThat(r.allocations()).extracting(MatchRules.Allocation::iarLineId).containsExactly(1L, 2L);
        assertThat(r.allocations().get(0).quantity()).isEqualByComparingTo("60");
        assertThat(r.allocations().get(1).quantity()).isEqualByComparingTo("10");
        assertThat(r.allocations().get(1).amount()).isEqualByComparingTo("100.00");
        assertThat(r.amount()).isEqualByComparingTo("700.00");
        assertThat(r.variance()).isEqualByComparingTo("0");
    }

    @Test
    void partialInvoicingLeavesNoCentavoBehind() {
        // 3 units at 0.335 were received for 1.01 (1.005 rounded); invoiced one at a time
        var price = d("0.335");
        var first = MatchRules.line(1, d("1"), price, price, List.of(open(1, "3", "1.01", "0.335")), MatchRules.Tolerance.NONE);
        var second = MatchRules.line(1, d("1"), price, price, List.of(open(1, "2", "0.67", "0.335")), MatchRules.Tolerance.NONE);
        var last = MatchRules.line(1, d("1"), price, price, List.of(open(1, "1", "0.33", "0.335")), MatchRules.Tolerance.NONE);
        assertThat(first.amount()).isEqualByComparingTo("0.34");
        assertThat(second.amount()).isEqualByComparingTo("0.34");
        assertThat(last.amount()).isEqualByComparingTo("0.33"); // what is left of the receipt, not 1 × 0.335 = 0.34
        assertThat(first.amount().add(second.amount()).add(last.amount())).isEqualByComparingTo("1.01");
        assertThat(last.variance()).isEqualByComparingTo("0");
    }

    @Test
    void quantityAboveWhatWasAcceptedIsAnException() {
        var r = MatchRules.line(2, d("31"), d("10.00"), d("10.00"), List.of(open(1, "30", "300.00", "10")), new MatchRules.Tolerance(d("1"), d("5"), d("1")));
        assertThat(r.exceptions()).extracting(MatchRules.Exception::code).containsExactly("QTY_NOT_RECEIVED");
        assertThat(r.exceptions().get(0).message()).contains("31 invoiced but 30 accepted");
        var none = MatchRules.line(3, d("1"), d("10.00"), d("10.00"), List.of(), MatchRules.Tolerance.NONE);
        assertThat(none.exceptions()).extracting(MatchRules.Exception::code).containsExactly("QTY_NOT_RECEIVED");
    }

    @Test
    void priceDifferencesNeedAnApprovedTolerance() {
        var receipts = List.of(open(1, "10", "2000.00", "200"));
        // no setting: the price must equal the PO's
        assertThat(MatchRules.line(1, d("10"), d("200.50"), d("200.00"), receipts, MatchRules.Tolerance.NONE).exceptions())
                .extracting(MatchRules.Exception::code).containsExactly("PRICE_VARIANCE");
        var tolerance = new MatchRules.Tolerance(d("1.00"), d("5"), null);
        var within = MatchRules.line(1, d("10"), d("200.50"), d("200.00"), receipts, tolerance);
        assertThat(within.exceptions()).isEmpty();
        assertThat(within.amount()).isEqualByComparingTo("2005.00");
        assertThat(within.receiptAmount()).isEqualByComparingTo("2000.00");
        assertThat(within.variance()).isEqualByComparingTo("5.00");
        // every limit given applies: 1.50 is within 5% but above 1.00 per unit
        assertThat(MatchRules.line(1, d("10"), d("201.50"), d("200.00"), receipts, tolerance).exceptions()).hasSize(1);
        // a lower price is a variance too
        var lower = MatchRules.line(1, d("10"), d("199.90"), d("200.00"), receipts, new MatchRules.Tolerance(null, d("1"), null));
        assertThat(lower.exceptions()).isEmpty();
        assertThat(lower.variance()).isEqualByComparingTo("-1.00");
    }

    @Test
    void statedTotalMustAgreeWithTheLines() {
        assertThat(MatchRules.total(d("1200.00"), d("1200.00"), MatchRules.Tolerance.NONE)).isEmpty();
        assertThat(MatchRules.total(d("1200.01"), d("1200.00"), MatchRules.Tolerance.NONE)).extracting(MatchRules.Exception::code)
                .containsExactly("TOTAL_MISMATCH");
        assertThat(MatchRules.total(d("1200.30"), d("1200.00"), new MatchRules.Tolerance(null, null, d("0.50")))).isEmpty();
    }

    @Test
    void parsesAndChecksTheSetting() {
        var mapper = new ObjectMapper();
        var t = MatchRules.parse("{\"priceAmount\":1.00,\"pricePercent\":5}", mapper);
        assertThat(t.priceAmount()).isEqualByComparingTo("1.00");
        assertThat(t.totalAmount()).isNull();
        assertThat(MatchRules.parse("{}", mapper)).isEqualTo(MatchRules.Tolerance.NONE);
        assertThatThrownBy(() -> MatchRules.parse("{\"priceAmount\":-1}", mapper)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MatchRules.parse("{\"pricePercent\":150}", mapper)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MatchRules.parse("[1]", mapper)).isInstanceOf(IllegalArgumentException.class);
    }
}
