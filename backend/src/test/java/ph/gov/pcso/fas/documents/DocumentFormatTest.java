package ph.gov.pcso.fas.documents;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class DocumentFormatTest {

    @Test
    void amountsDatesAndWordsAreWrittenAsOnPcsoForms() {
        assertThat(DocumentFormat.amount(new BigDecimal("1234.5"))).isEqualTo("1,234.50");
        assertThat(DocumentFormat.quantity(new BigDecimal("12.000"))).isEqualTo("12");
        assertThat(DocumentFormat.date(LocalDate.of(2026, 10, 6))).isEqualTo("10/06/2026");
        assertThat(DocumentFormat.longDate(LocalDate.of(2026, 10, 6))).isEqualTo("October 6, 2026");
        assertThat(DocumentFormat.pesosInWords(new BigDecimal("5550.00"))).isEqualTo("Five thousand five hundred fifty pesos only");
        assertThat(DocumentFormat.pesosInWords(new BigDecimal("1"))).isEqualTo("One peso only");
        assertThat(DocumentFormat.pesosInWords(new BigDecimal("1000021.25"))).isEqualTo("One million twenty-one pesos and 25/100 only");
        assertThat(DocumentFormat.pesosInWords(new BigDecimal("0.50"))).isEqualTo("Zero pesos and 50/100 only");
        assertThat(DocumentFormat.pesosInWords(new BigDecimal("180000000"))).isEqualTo("One hundred eighty million pesos only");
    }
}
