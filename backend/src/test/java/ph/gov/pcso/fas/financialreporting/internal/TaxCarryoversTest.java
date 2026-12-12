package ph.gov.pcso.fas.financialreporting.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

/** NOLCO (NIRC Sec. 34(D)(3), RA 11494) and excess MCIT (Sec. 27(E)(2)) carried forward, and their deferred tax asset (PAS 12 ¶34). */
class TaxCarryoversTest {

    private static final BigDecimal RATE = new BigDecimal("0.25");
    private static final BigDecimal MCIT = new BigDecimal("0.02");

    private static TaxCarryovers with(TaxCarryovers.Carryover... c) {
        return new TaxCarryovers(null, null) {
            @Override
            List<Carryover> available(String fund, int yearNo) {
                return List.of(c).stream().filter(x -> x.yearNo() < yearNo && x.expiresYear() >= yearNo).toList();
            }
        };
    }

    private static TaxCarryovers.Carryover co(long id, String kind, int year, String amount) {
        var a = new BigDecimal(amount);
        return new TaxCarryovers.Carryover(id, kind, year, "OPERATING", a, BigDecimal.ZERO, a, TaxCarryovers.expires(kind, year), "APPROVED");
    }

    @Test
    void lossesOf2020And2021RunFiveYearsOthersThree() {
        assertThat(TaxCarryovers.expires("NOLCO", 2020)).isEqualTo(2025);
        assertThat(TaxCarryovers.expires("NOLCO", 2021)).isEqualTo(2026);
        assertThat(TaxCarryovers.expires("NOLCO", 2023)).isEqualTo(2026);
        assertThat(TaxCarryovers.expires("MCIT", 2021)).isEqualTo(2024);
    }

    @Test
    void nolcoOldestFirstThenExcessMcitAgainstTheRegularTax() {
        var t = with(co(1, "NOLCO", 2023, "100000.00"), co(2, "NOLCO", 2024, "300000.00"), co(3, "MCIT", 2024, "20000.00"), co(4, "NOLCO", 2022, "999.00"));
        var r = t.apply(2026, "OPERATING", new BigDecimal("1000000.00"), new BigDecimal("5000000.00"), RATE, MCIT);
        // the 2022 loss expired in 2025; 400,000 of 2023 and 2024 applied
        assertThat(r.nolcoApplied()).isEqualByComparingTo("400000.00");
        assertThat(r.netTaxable()).isEqualByComparingTo("600000.00");
        assertThat(r.regularTax()).isEqualByComparingTo("150000.00");
        // regular 150,000 above the MCIT of 100,000: the 2024 excess MCIT is credited
        assertThat(r.taxDue()).isEqualByComparingTo("150000.00");
        assertThat(r.mcitCredit()).isEqualByComparingTo("20000.00");
        assertThat(r.currentTax()).isEqualByComparingTo("130000.00");
        assertThat(r.applied()).extracting(TaxCarryovers.Applied::carryoverId).containsExactly(1L, 2L, 3L);
    }

    @Test
    void aLossYearPaysMcitAndCarriesTheLossAndTheExcessForward() {
        var t = with(co(3, "MCIT", 2024, "20000.00"));
        var r = t.apply(2026, "OPERATING", new BigDecimal("-200000.00"), new BigDecimal("3000000.00"), RATE, MCIT);
        assertThat(r.regularTax()).isZero();
        assertThat(r.taxDue()).isEqualByComparingTo("60000.00");
        assertThat(r.mcitCredit()).as("no credit in a year the MCIT is the higher").isZero();
        assertThat(r.newNolco()).isEqualByComparingTo("200000.00");
        assertThat(r.newExcessMcit()).isEqualByComparingTo("60000.00");
        // still usable after 2026: the new NOLCO at 25%, this year's excess MCIT and the 2024 one (to 2027)
        assertThat(r.carryoverAsset()).isEqualByComparingTo("130000.00");
    }
}
