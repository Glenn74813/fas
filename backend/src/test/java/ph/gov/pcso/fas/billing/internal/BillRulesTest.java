package ph.gov.pcso.fas.billing.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Bill taxes, payment priority and the EIS payload checks, with synthetic rates and amounts (not BIR's or PCSO's). */
@Tag("TOR-26.2.4")
@Tag("TOR-26.1.2")
class BillRulesTest {

    static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    static final BillRules.Tax VAT = new BillRules.Tax("VAT", "Synthetic 12%", d("0.12"), false);
    static final BillRules.Tax VAT_INCL = new BillRules.Tax("VAT_INCL", "Synthetic 12% included", d("0.12"), true);

    @Test
    void taxesAreAddedOrTakenOutPerLine() {
        var ex = BillRules.amounts(d("2"), d("5000.00"), d("500.00"), VAT);
        assertThat(ex.net()).isEqualByComparingTo("9500.00");
        assertThat(ex.tax()).isEqualByComparingTo("1140.00");
        assertThat(ex.total()).isEqualByComparingTo("10640.00");
        var in = BillRules.amounts(d("1"), d("250.00"), null, VAT_INCL);
        assertThat(in.total()).isEqualByComparingTo("250.00");
        assertThat(in.tax()).isEqualByComparingTo("26.79");
        assertThat(in.net()).isEqualByComparingTo("223.21");
        var none = BillRules.amounts(d("3"), d("33.333"), null, null);
        assertThat(none.total()).isEqualByComparingTo("100.00");
        assertThat(none.tax()).isEqualByComparingTo("0");
        assertThatThrownBy(() -> BillRules.amounts(d("1"), d("10"), d("11"), null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void paymentsFollowThePriorityThenTheDueDate() {
        var jan = LocalDate.of(2026, 1, 31);
        var feb = LocalDate.of(2026, 2, 28);
        var open = List.of(new BillRules.Open(1, 10, "B-1", "PRINCIPAL", jan, 1, d("1000.00")), new BillRules.Open(2, 10, "B-1", "PENALTY", jan, 2, d("50.00")),
                new BillRules.Open(3, 20, "B-2", "PRINCIPAL", feb, 1, d("800.00")), new BillRules.Open(4, 20, "B-2", "INTEREST", feb, 2, d("20.00")));
        var r = BillRules.apply(d("1100.00"), open, List.of("PENALTY", "INTEREST", "PRINCIPAL"));
        assertThat(r.applied()).extracting(BillRules.Applied::lineId).containsExactly(2L, 4L, 1L, 3L);
        assertThat(r.applied().get(3).amount()).isEqualByComparingTo("30.00");
        assertThat(r.unapplied()).isEqualByComparingTo("0");
        // principal first: penalties and interest wait
        var p = BillRules.apply(d("1900.00"), open, List.of("PRINCIPAL", "INTEREST", "PENALTY"));
        assertThat(p.applied()).extracting(BillRules.Applied::lineId).containsExactly(1L, 3L, 4L, 2L);
        assertThat(p.applied().get(3).amount()).isEqualByComparingTo("50.00");
        assertThat(p.unapplied()).isEqualByComparingTo("30.00");
        assertThatThrownBy(() -> BillRules.apply(d("1"), open, List.of("PRINCIPAL", "PENALTY"))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void settingsAreChecked() {
        var json = new ObjectMapper();
        assertThat(BillRules.parseTaxes("[{\"code\":\"VAT\",\"name\":\"VAT\",\"rate\":0.12,\"inclusive\":false}]", json)).hasSize(1);
        assertThatThrownBy(() -> BillRules.parseTaxes("[{\"code\":\"VAT\",\"name\":\"VAT\",\"rate\":12}]", json)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BillRules.parseTaxes("[{\"code\":\"VAT\",\"name\":\"A\",\"rate\":0.1},{\"code\":\"VAT\",\"name\":\"B\",\"rate\":0.1}]", json))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(BillRules.parsePriority("[\"PENALTY\",\"INTEREST\",\"PRINCIPAL\"]", json)).containsExactly("PENALTY", "INTEREST", "PRINCIPAL");
        assertThatThrownBy(() -> BillRules.parsePriority("[\"PENALTY\"]", json)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void eisPayloadsAreCheckedBeforeTheyGo() {
        var p = new LinkedHashMap<String, Object>();
        p.put("documentType", "E_RECEIPT");
        p.put("documentNumber", "ER-1");
        p.put("documentDate", "2026-10-23");
        p.put("seller", Map.of("tin", "000-000-000-000", "name", "Synthetic seller"));
        p.put("buyer", Map.of("name", "Synthetic buyer"));
        var lines = new ArrayList<Map<String, Object>>();
        lines.add(Map.of("total", "600.00"));
        lines.add(Map.of("total", "400.00"));
        p.put("lines", lines);
        p.put("total", "1000.00");
        assertThat(EisPayload.validate(p)).isEmpty();
        p.put("total", "999.99");
        assertThat(EisPayload.validate(p)).singleElement().asString().contains("come to 1000.00");
        p.put("total", "1000.00");
        p.put("seller", Map.of());
        p.remove("documentNumber");
        assertThat(EisPayload.validate(p)).hasSize(2);
        assertThat(EisPayload.sha256("abc")).hasSize(64);
    }
}
