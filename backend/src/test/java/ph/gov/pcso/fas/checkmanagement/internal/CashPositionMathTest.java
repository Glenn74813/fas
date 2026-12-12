package ph.gov.pcso.fas.checkmanagement.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The arithmetic of the cash requirement's due buckets (TOR 15.1) and the consolidation of checks per fund (TOR 15.4). */
@Tag("TOR-15.1")
@Tag("TOR-15.4")
class CashPositionMathTest {

    static final LocalDate TODAY = LocalDate.of(2026, 12, 11);
    static final List<CashRequirementSettings.BucketDef> BUCKETS = CashRequirementSettings.parseBuckets(CashRequirementPlaceholders.BUCKETS,
            new com.fasterxml.jackson.databind.ObjectMapper());

    private static String bucket(long days) {
        return CashRequirementSettings.bucket(days, BUCKETS);
    }

    @Test
    void vouchersFallInDueBucketsByDaysToTheirDueDate() {
        assertThat(bucket(-45)).isEqualTo("OVERDUE_31");
        assertThat(bucket(-31)).isEqualTo("OVERDUE_31");
        assertThat(bucket(-30)).isEqualTo("OVERDUE_1_30");
        assertThat(bucket(-1)).isEqualTo("OVERDUE_1_30");
        assertThat(bucket(0)).isEqualTo("DUE_0_7");
        assertThat(bucket(7)).isEqualTo("DUE_0_7");
        assertThat(bucket(8)).isEqualTo("DUE_8_30");
        assertThat(bucket(60)).isEqualTo("DUE_31_60");
        assertThat(bucket(90)).isEqualTo("DUE_61_90");
        assertThat(bucket(400)).isEqualTo("DUE_LATER");
    }

    private static CashRequirementReport.Item item(long days, String amount, boolean inProcess) {
        return new CashRequirementReport.Item(UUID.randomUUID(), "DV-" + days, TODAY, "Payee", "Particulars", "Office", null, TODAY.plusDays(days), days,
                bucket(days), new BigDecimal(amount), inProcess, inProcess ? "BK:000001" : null);
    }

    @Test
    void theCumulativeRequirementIsSetAgainstTheCashBucketByBucket() {
        var items = new ArrayList<>(List.of(item(-40, "30000", false), item(3, "50000", false), item(20, "40000", false), item(100, "10000", false),
                item(2, "99999", true)));
        var f = CashRequirementReport.fund("OPERATING", new BigDecimal("100000"), List.of("HO-OPR-01"), items, List.of(), BUCKETS, TODAY.plusDays(30));
        assertThat(f.required()).isEqualByComparingTo("130000");
        assertThat(f.requiredThrough()).isEqualByComparingTo("120000");
        assertThat(f.shortfallThrough()).isEqualByComparingTo("20000");
        assertThat(f.inProcess()).isEqualByComparingTo("99999");
        assertThat(f.firstShortBucket()).isEqualTo("DUE_8_30");
        assertThat(f.buckets()).extracting(CashRequirementReport.Bucket::code).containsExactly("OVERDUE_31", "OVERDUE_1_30", "DUE_0_7", "DUE_8_30",
                "DUE_31_60", "DUE_61_90", "DUE_LATER");
        var due7 = f.buckets().get(2);
        assertThat(due7.vouchers()).isEqualTo(1); // the voucher being paid is not counted
        assertThat(due7.cumulative()).isEqualByComparingTo("80000");
        assertThat(due7.cashAfter()).isEqualByComparingTo("20000");
        assertThat(f.buckets().getLast().cashAfter()).isEqualByComparingTo("-30000");
    }

    @Test
    void obligationsNotYetVoucheredAddToTheirBucketAndTheCumulativeRequirement() {
        var items = new ArrayList<>(List.of(item(3, "50000", false)));
        var po = new CashRequirementReport.Obligation(UUID.randomUUID(), "PO-1", TODAY, "Supplier", "Office", TODAY.plusDays(10), TODAY.plusDays(10), 10,
                bucket(10), new BigDecimal("80000"), new BigDecimal("20000"), new BigDecimal("60000"));
        var f = CashRequirementReport.fund("OPERATING", new BigDecimal("100000"), List.of(), items, List.of(po), BUCKETS, TODAY.plusDays(30));
        assertThat(f.obligationsTotal()).isEqualByComparingTo("60000");
        assertThat(f.required()).isEqualByComparingTo("110000");
        assertThat(f.requiredThrough()).isEqualByComparingTo("110000");
        assertThat(f.firstShortBucket()).isEqualTo("DUE_8_30");
        var due30 = f.buckets().get(3);
        assertThat(due30.vouchers()).isZero();
        assertThat(due30.obligations()).isEqualTo(1);
        assertThat(due30.obligationAmount()).isEqualByComparingTo("60000");
        assertThat(due30.cumulative()).isEqualByComparingTo("110000");
        // the same vouchers without obligations: covered
        var without = CashRequirementReport.fund("OPERATING", new BigDecimal("100000"), List.of(), items, List.of(), BUCKETS, TODAY.plusDays(30));
        assertThat(without.firstShortBucket()).isNull();
        assertThat(without.obligationsTotal()).isZero();
    }

    @Test
    void issuedAndReleasedChecksAreSummedWithThoseTakenBackApart() {
        var to = TODAY;
        var lines = List.of(
                new CheckFundConsolidation.CheckLine(UUID.randomUUID(), "PRIZE", "B1", "1", TODAY, TODAY, "DV1", "P", "O", new BigDecimal("100"), true, true,
                        false, "Released, outstanding"),
                new CheckFundConsolidation.CheckLine(UUID.randomUUID(), "PRIZE", "B1", "2", TODAY, null, "DV2", "P", "O", new BigDecimal("50"), true, false,
                        true, "Cancelled"),
                new CheckFundConsolidation.CheckLine(UUID.randomUUID(), "PRIZE", "B1", "3", TODAY.minusDays(40), TODAY, "DV3", "P", "O",
                        new BigDecimal("25"), false, true, false, "Paid by the bank"));
        var s = CheckFundConsolidation.sums(lines, to);
        assertThat(s.issued()).isEqualTo(2);
        assertThat(s.issuedAmount()).isEqualByComparingTo("150");
        assertThat(s.takenBack()).isEqualTo(1);
        assertThat(s.issuedNet()).isEqualByComparingTo("100");
        assertThat(s.released()).isEqualTo(2);
        assertThat(s.releasedAmount()).isEqualByComparingTo("125");
        assertThat(s.outstanding()).isEqualTo(1);
        assertThat(s.outstandingAmount()).isEqualByComparingTo("100");
    }

    @Test
    void fundsAreInTheOrderOperatingCharityPrize() {
        var funds = new ArrayList<>(List.of("PRIZE", "ZETA", "OPERATING", "CHARITY", "ALPHA"));
        funds.sort(CashBalanceReport::fundOrder);
        assertThat(funds).containsExactly("OPERATING", "CHARITY", "PRIZE", "ALPHA", "ZETA");
    }
}
