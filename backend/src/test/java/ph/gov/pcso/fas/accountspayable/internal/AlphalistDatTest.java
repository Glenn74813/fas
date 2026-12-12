package ph.gov.pcso.fas.accountspayable.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Increment 150: the alphalist DAT fixed to the BIR Alphalist Data Entry and Validation Module layout (RMC 7-2021 Annex A
 * file structures, Annex B file names): record codes, field order, delimiters, quoting, widths and line endings for the
 * QAP of 1601-EQ and 1601-FQ and for 1604-E.
 */
class AlphalistDatTest {

    private static final List<BirReturnsService.AlphalistRow> ROWS = List.of(
            new BirReturnsService.AlphalistRow(1, "123456789", "0001", "Alpha Trading, Inc. \"ATI\"", false, "WC158", new BigDecimal("0.01"),
                    new BigDecimal("1250.00"), new BigDecimal("12.50")),
            new BirReturnsService.AlphalistRow(2, "111222333", "0000", "Dela Cruz, Juan", true, "WI160", new BigDecimal("0.02"), new BigDecimal("200.50"),
                    new BigDecimal("4.01")));
    private static final BigDecimal BASE = new BigDecimal("1450.50");
    private static final BigDecimal TAX = new BigDecimal("16.51");

    @Test
    void theQuarterlyAlphalistOf1601EqHasTheModulesHeaderDetailAndControlRecords() {
        var dat = BirReturnsService.alphalistDat("1601EQ", "987654321", "0000", "Philippine Charity Sweepstakes Office", "043", 2026, 1, ROWS, BASE, TAX);
        assertThat(dat.split("\r\n", -1)).containsExactly(
                "HQAP,H1601EQ,987654321,0000,\"PHILIPPINE CHARITY SWEEPSTAKES OFFICE\",03/2026,043",
                "D1,1601EQ,1,123456789,0001,\"ALPHA TRADING  INC. ATI\",\"\",\"\",\"\",03/2026,WC158,1.00,1250.00,12.50",
                "D1,1601EQ,2,111222333,0000,\"\",\"DELA CRUZ\",\"JUAN\",\"\",03/2026,WI160,2.00,200.50,4.01",
                "C1,1601EQ,987654321,0000,03/2026,1450.50,16.51",
                "");
        assertThat(BirReturnsService.alphalistDatName("1601EQ", "987654321", "0000", 2026, 1)).isEqualTo("9876543210000032026" + "1601EQ.DAT");
    }

    @Test
    void in1601FqTheSequenceComesAfterTheReturnPeriod() {
        var dat = BirReturnsService.alphalistDat("1601FQ", "987654321", "0000", "PCSO", "043", 2026, 4, ROWS.subList(0, 1), new BigDecimal("1250.00"),
                new BigDecimal("12.50"));
        assertThat(dat.split("\r\n")).containsExactly(
                "HQAP,H1601FQ,987654321,0000,\"PCSO\",12/2026,043",
                "D1,1601FQ,123456789,0001,\"ALPHA TRADING  INC. ATI\",\"\",\"\",\"\",12/2026,1,WC158,1.00,1250.00,12.50",
                "C1,1601FQ,987654321,0000,12/2026,1250.00,12.50");
        assertThat(BirReturnsService.alphalistDatName("1601FQ", "987654321", "0000", 2026, 4)).isEqualTo("9876543210000122026" + "1601FQ.DAT");
    }

    @Test
    void theAnnual1604eUsesD3AndC3WithTheRateAfterTheIncomePayment() {
        var dat = BirReturnsService.alphalistDat("1604E", "987654321", "0000", "PCSO", "043", 2026, null, ROWS, BASE, TAX);
        assertThat(dat.split("\r\n")).containsExactly(
                "H1604E,987654321,0000,12/31/2026",
                "D3,1604E,987654321,0000,12/31/2026,1,123456789,0001,\"ALPHA TRADING  INC. ATI\",\"\",\"\",\"\",WC158,1250.00,1.00,12.50",
                "D3,1604E,987654321,0000,12/31/2026,2,111222333,0000,\"\",\"DELA CRUZ\",\"JUAN\",\"\",WI160,200.50,2.00,4.01",
                "C3,1604E,987654321,0000,12/2026,16.51");
        assertThat(BirReturnsService.alphalistDatName("1604E", "987654321", "0000", 2026, null)).isEqualTo("98765432100001231202616" + "04E.DAT");
    }

    @Test
    void namesAreCutToTheModulesWidthsAndCarryNoCommasOrQuotes() {
        var longName = "A".repeat(45) + ", \"B\" " + "C".repeat(20);
        var row = new BirReturnsService.AlphalistRow(1, "123456789", "0000", longName, false, "WC158", new BigDecimal("0.01"), BigDecimal.ONE, BigDecimal.ONE);
        var line = BirReturnsService.alphalistDat("1601EQ", "987654321", "0000", "PCSO", "043", 2026, 2, List.of(row), BigDecimal.ONE, BigDecimal.ONE)
                .split("\r\n")[1];
        var name = line.split(",")[5];
        assertThat(name).startsWith("\"").endsWith("\"");
        assertThat(name.length() - 2).isLessThanOrEqualTo(50);
        assertThat(line.chars().filter(c -> c == ',').count()).isEqualTo(13); // 14 fields: no comma inside a field
        var person = new BirReturnsService.AlphalistRow(1, "123456789", "0000", "X".repeat(40) + ", Juan", true, "WI160", null, BigDecimal.ONE,
                BigDecimal.ZERO);
        var fields = BirReturnsService.alphalistDat("1601EQ", "987654321", "0000", "PCSO", "043", 2026, 2, List.of(person), BigDecimal.ONE,
                BigDecimal.ZERO).split("\r\n")[1].split(",");
        assertThat(fields[6]).hasSize(32); // "LAST" cut to 30
        assertThat(fields[11]).isEqualTo("0.00"); // no rate: zero, never blank
    }
}
