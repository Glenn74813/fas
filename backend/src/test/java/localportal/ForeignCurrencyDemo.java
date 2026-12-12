package localportal;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.accountspayable.internal.ApDemoSupport;
import ph.gov.pcso.fas.accountspayable.internal.ForeignVoucherSupport;
import ph.gov.pcso.fas.billing.internal.BillingDemoSupport;
import ph.gov.pcso.fas.billing.internal.ForeignBillingSupport;
import ph.gov.pcso.fas.cashmanagement.internal.CashFixtures;
import ph.gov.pcso.fas.checkmanagement.internal.CheckTestSupport;
import ph.gov.pcso.fas.checkmanagement.internal.ForeignCheckSupport;
import ph.gov.pcso.fas.suppliers.SupplierDirectory;

/**
 * Increment 70, foreign currency on documents (TOR 1.14, 2.1.14; PAS 21):
 * <ul>
 * <li>the BSP reference rates of the last two days of last month uploaded by Ben and approved by Carla (demo rates, not
 * the BSP's published figures);</li>
 * <li>the US dollar deposit account HO-USD-01 (COA 10103020 Cash in Bank-Foreign Currency, Current Account), which
 * holds the USD 10,000 the foundation put there, with a check booklet;</li>
 * <li>a USD voucher of Kalinga IT for a software subscription, booked at last month-end's rate and paid by a USD check
 * today at today's rate: the difference is posted as a realized exchange loss (or gain) through FX_REALIZED;</li>
 * <li>a second USD voucher approved and still unpaid, an open foreign-currency payable for the revaluation;</li>
 * <li>a USD bill to a foreign customer, booked at last month-end's rate and partly paid in dollars today (a realized
 * gain or loss on the part paid; the rest stays open in dollars).</li>
 * </ul>
 * The posting rules for realized differences and for dollars received name the GOCC chart's 40501010 Gain on Foreign
 * Exchange (FOREX), 50504010 Loss on Foreign Exchange (FOREX) and 10103020.
 */
final class ForeignCurrencyDemo implements DemoArea {

    @Override
    public void load(DemoContext d) {
        long ben = d.user("Ben Accountant");
        long carla = d.user("Carla Chief Accountant");
        long dante = d.user("Dante Controller");
        var today = d.today();
        var monthEnd = today.withDayOfMonth(1).minusDays(1);
        // in January last month is last year, outside this year's budget: the documents are then dated today
        var booked = monthEnd.getYear() == today.getYear() ? monthEnd : today;

        // posting rules: realized differences and dollars received (PCSO approves its own; demo values on the GOCC chart)
        var acct = new AccountingFixtures(d.ctx());
        acct.rule(carla, dante, "FX_REALIZED", "GAIN", null, null, "40501010");
        acct.rule(carla, dante, "FX_REALIZED", "LOSS", null, null, "50504010");
        acct.rule(carla, dante, "BILLING", "CASH_FOREIGN", null, "USD", "10103020");

        // the BSP reference rates of last month's last two days, uploaded and approved by another person
        d.upload("Ben Accountant", "Carla Chief Accountant", "EXCHANGE_RATES", "IMPORT_EXCHANGE_RATES", "bsp-reference-rates-demo.csv",
                "rate_date,currency,rate,source\n"
                        + monthEnd.minusDays(1) + ",USD,56.25,BSP reference rate (demo)\n"
                        + monthEnd + ",USD,56.30,BSP reference rate (demo)\n"
                        + monthEnd + ",EUR,61.40,BSP reference rate (demo)\n"
                        + monthEnd + ",GBP,72.60,BSP reference rate (demo)\n");

        // the dollar account: the foundation's USD 10,000 on 10103020 is its balance
        new CashFixtures(d.ctx()).bankAccount(d.user("Mia Treasury Officer"), d.user("Noel Treasurer"), "HO-USD-01", "Demo Bank", "000900100200",
                "OPERATING", d.ho(), "10103020", "USD");
        var usd = d.jdbc().sql("SELECT public_id FROM cash.bank_account WHERE code = 'HO-USD-01'").query(UUID.class).single();
        new CheckTestSupport(d.ctx()).booklet(d.user("Pia Check Preparer"), usd, 9001, 9050, 7);

        // a dollar voucher paid by a dollar check today, and one approved and still unpaid
        long olga = d.user("Olga AP Clerk");
        var kalinga = d.bean(SupplierDirectory.class).findByCode("SUP-0010").orElseThrow().publicId();
        var vouchers = new ForeignVoucherSupport(d.ctx());
        var decide = new ApDemoSupport(d.ctx());
        var paid = vouchers.draft(olga, "OPERATING", d.ho(), kalinga, booked, "Cloud backup subscription, billed in US dollars (demo)", "KS-USD-0101",
                "50205030", "USD", "240.00", null, null);
        decide.submitVoucher(olga, paid);
        decide.approveVoucher(carla, paid);
        // dated the same day as the voucher (January), the bank's actual rate stands in for a later reference rate
        var sameDay = booked.equals(today);
        var check = new ForeignCheckSupport(d.ctx()).prepare(d.user("Pia Check Preparer"), paid, usd, today, sameDay ? "57.25" : null,
                sameDay ? "Bank's actual rate on the check date (demo)" : null);
        var checks = new CheckTestSupport(d.ctx());
        checks.sign(d.user("Quin Countersignatory"), check.id(), 1);
        checks.sign(d.user("Rosa Principal Signatory"), check.id(), 2);
        checks.release(d.user("Sam Disbursing Officer"), check.id(), "Supplier's authorized representative (demo)");
        var open = vouchers.draft(olga, "OPERATING", d.ho(), kalinga, booked, "Software licence renewal, billed in US dollars (demo)", "KS-USD-0102",
                "50205030", "USD", "150.00", null, null);
        decide.submitVoucher(olga, open);
        decide.approveVoucher(carla, open);

        // a dollar bill to a foreign customer, partly paid in dollars today
        long bea = d.user("Bea Billing Officer");
        var customer = new BillingDemoSupport(d.ctx()).customer(bea, "CUST-0101", "Asia Pacific Lottery Association (demo)", null,
                "1 Demo Road, Singapore 000001 (demo)", "accounts@aplottery-demo.invalid", "+65 0000 0101", "CORPORATION");
        var billing = new ForeignBillingSupport(d.ctx());
        var bill = billing.finalizedBill(bea, customer, "OPERATING", d.ho(), booked, 30, "Rental of the draw studio for a regional broadcast (demo)", "RENT",
                "VAT", "USD", "2500.00", null, null);
        billing.pay(bea, customer, today, "OPERATING", d.ho(), List.of(bill.id()), "USD", "1000.00", "SWIFT-DEMO-0101", sameDay ? "57.40" : null,
                sameDay ? "Bank's actual buying rate on the day received (demo)" : null);
    }

    @Override
    public Map<String, Integer> expected() {
        return Map.of("cash.bank_account WHERE currency_code <> 'PHP'", 1,
                "ap.disbursement_voucher WHERE currency_code IS NOT NULL", 2,
                "chk.[check] WHERE currency_code IS NOT NULL", 1,
                "bill.billing_statement WHERE currency_code IS NOT NULL", 1,
                "bill.payment WHERE currency_code IS NOT NULL", 1,
                "acct.exchange_rate WHERE import_job_id IS NOT NULL", 4,
                "acct.journal_line l JOIN acct.account a ON a.id = l.account_id WHERE a.code IN ('40501010', '50504010') AND l.fc_currency IS NULL", 2);
    }
}
