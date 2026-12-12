package ph.gov.pcso.fas.cashmanagement.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/** Increment 102 (CL-022): the setting naming an office's receipt series and its cashiers' codes. */
class ReceiptNumberingTest {

    static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void readsTheSeriesAndCashierCodes() {
        var s = ReceiptNumbering.parse("{\"series\":\"ar_cashier\",\"cashierCodes\":{\"Leo.Cashier@pcso.gov.ph\":\"c01\"}}", JSON);
        assertThat(s.series()).isEqualTo("AR_CASHIER");
        assertThat(s.cashierCodes()).containsEntry("leo.cashier@pcso.gov.ph", "C01");
        assertThat(ReceiptNumbering.defaultCode(7)).isEqualTo("C007");
    }

    @Test
    void eachCashierHasACodeOfTheirOwn() {
        assertThatThrownBy(() -> ReceiptNumbering.parse("{\"series\":\"AR_CASHIER\",\"cashierCodes\":{\"a@x\":\"C01\",\"b@x\":\"c01\"}}", JSON))
                .hasMessageContaining("Two cashiers");
        assertThatThrownBy(() -> ReceiptNumbering.parse("{\"series\":\"AR_CASHIER\",\"cashierCodes\":{\"a@x\":\"C 01\"}}", JSON))
                .hasMessageContaining("code");
        assertThatThrownBy(() -> ReceiptNumbering.parse("{\"cashierCodes\":{}}", JSON)).hasMessageContaining("series");
    }
}
