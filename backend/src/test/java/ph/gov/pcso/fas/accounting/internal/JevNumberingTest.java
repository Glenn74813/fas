package ph.gov.pcso.fas.accounting.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Increment 102 (CL-057): the JEV numbering setting, and the book a journal is numbered in. */
class JevNumberingTest {

    static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void readsPrefixesAndBookCodes() {
        var s = JevNumbering.parse("{\"series\":\"jev_fund_book\",\"fundPrefixes\":{\"charity\":\"cf\"},\"multiFundPrefix\":\"mf\",\"bookCodes\":{\"GENERAL\":\"GJ\"}}", JSON);
        assertThat(s.series()).isEqualTo("JEV_FUND_BOOK");
        assertThat(s.prefix("CHARITY")).isEqualTo("CF");
        assertThat(s.prefix("PRIZE")).isEqualTo("PRIZE"); // a fund without a prefix shows its code
        assertThat(s.prefix(PostingService.MULTI_FUND)).isEqualTo("MF");
        assertThat(s.book(CashJournals.Book.CASH_RECEIPTS)).isEqualTo("CRJ");
        assertThat(JevNumbering.Settings.DEFAULT.series()).isEqualTo(PostingService.SERIES);
    }

    @Test
    void refusesAmbiguousCodes() {
        assertThatThrownBy(() -> JevNumbering.parse("{\"series\":\"J\"}", JSON)).hasMessageContaining("series");
        assertThatThrownBy(() -> JevNumbering.parse("{\"series\":\"JEV2\",\"fundPrefixes\":{\"CHARITY\":\"F\",\"PRIZE\":\"F\"}}", JSON))
                .hasMessageContaining("same prefix");
        assertThatThrownBy(() -> JevNumbering.parse("{\"series\":\"JEV2\",\"bookCodes\":{\"GENERAL\":\"CRJ\"}}", JSON)).hasMessageContaining("same code");
        assertThatThrownBy(() -> JevNumbering.parse("{\"series\":\"JEV2\",\"bookCodes\":{\"SALES\":\"SJ\"}}", JSON)).hasMessageContaining("Unknown book");
    }

    @Test
    void cashLinesDecideTheBook() {
        var receipt = List.of(new CashJournals.Line("10102020", new BigDecimal("100"), null), new CashJournals.Line("40202300", null, new BigDecimal("100")));
        var accrual = List.of(new CashJournals.Line("50214990", new BigDecimal("100"), null), new CashJournals.Line("20201060", null, new BigDecimal("100")));
        assertThat(CashJournals.classify("SYSTEM", "cashmanagement", List.of("RECEIPT"), receipt)).isEqualTo(CashJournals.Book.CASH_RECEIPTS);
        assertThat(CashJournals.classify("MANUAL", "accounting", List.of(), accrual)).isEqualTo(CashJournals.Book.GENERAL);
    }
}
