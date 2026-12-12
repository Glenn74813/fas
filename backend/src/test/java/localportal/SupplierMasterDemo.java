package localportal;

import java.util.List;
import java.util.Map;
import ph.gov.pcso.fas.accounting.ChartApi;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.suppliers.internal.SupplierDemoSupport;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;

/**
 * Supplier and claimant master (TOR 12, increment 88): PCSO's account groups (regular, one-time, government agencies
 * and claimants) with their mandatory fields, code series and control accounts; two regular suppliers and a one-time
 * caterer numbered from their series; a prize winner and a charity beneficiary as confidential claimants, the winner
 * with a verified bank account; a change of contact person in force today, an office move from next month, a
 * deactivation from a later date, and a change awaiting the approver. Synthetic names, TINs and accounts.
 */
final class SupplierMasterDemo implements DemoArea {

    private static final String GIO = "Gio Supplier Admin";
    private static final String HANA = "Hana Supplier Approver";

    @Override
    public void load(DemoContext d) {
        long maker = d.user("Ivan Config Maker");
        long checker = d.user("Joy Config Approver");
        var cfg = new ConfigTestSupport(d.ctx());
        var chart = d.bean(ChartApi.class);
        var claimantAccount = chart.account("20101120", d.today()).filter(a -> a.controlAccount() && a.active() && a.postable())
                .map(a -> "\"" + a.code() + "\"").orElse("null");
        if (d.bean(ConfigLookup.class).effective("sup.account-groups", d.today()).isEmpty()) {
            cfg.approved(maker, checker, "sup.account-groups", """
                    [{"code":"REGULAR","name":"Regular suppliers","kind":"SUPPLIER","oneTime":false,"series":"SUPPLIER_REGULAR",
                      "reconciliationAccount":"20101010","requiredFields":["address","tin","contactPerson","phoneOrFax","email","paymentTermsDays"],
                      "confidential":false,"manualCode":true,"active":true},
                     {"code":"ONE_TIME","name":"One-time suppliers","kind":"SUPPLIER","oneTime":true,"series":"SUPPLIER_ONE_TIME",
                      "reconciliationAccount":"20101010","requiredFields":["address","tin"],"maxVouchers":1,"confidential":false,"manualCode":true,"active":true},
                     {"code":"GOVERNMENT","name":"Government agencies","kind":"SUPPLIER","oneTime":false,"series":"SUPPLIER_REGULAR",
                      "reconciliationAccount":"20101010","requiredFields":["address","tin","email"],"confidential":false,"manualCode":true,"active":true},
                     {"code":"CLAIMANT","name":"Claimants (prize winners, beneficiaries)","kind":"CLAIMANT","oneTime":false,"series":"CLAIMANT",
                      "reconciliationAccount":%s,"requiredFields":["address"],"confidential":true,"manualCode":true,"active":true}]"""
                    .formatted(claimantAccount).replace("\n", " "), AccountingFixtures.EPOCH);
        }
        var jdbc = d.jdbc();
        for (var s : List.of(new String[] {"SUPPLIER_REGULAR", "Regular supplier codes", "VND-{SEQ:5}"},
                new String[] {"SUPPLIER_ONE_TIME", "One-time supplier codes", "OTS-{SEQ:5}"}, new String[] {"CLAIMANT", "Claimant codes", "CLM-{SEQ:5}"})) {
            if (jdbc.sql("SELECT COUNT(*) FROM cfg.number_series WHERE code = :c").param("c", s[0]).query(Long.class).single() == 0) {
                cfg.series(maker, checker, s[0], s[1], "SUPPLIER", List.of(), s[2], AccountingFixtures.EPOCH, "NEVER");
            }
        }

        var sup = new SupplierDemoSupport(d.ctx());
        long gio = d.user(GIO);
        long hana = d.user(HANA);
        var luzon = sup.create(gio, hana, null, "REGULAR", "Luzon Medical Supplies Corp. (demo)", "CORPORATION", "320000001-00000", "VAT",
                "Rizal Ave., Sta. Cruz, Manila", "orders@luzonmedical.example", "02-8711-0001", "Rhea Domingo", 30, "DEMO_GOODS", null,
                "Accredited for medicines and medical supplies (demo)");
        var visayas = sup.create(gio, hana, null, "REGULAR", "Visayas Ambulance Outfitters Inc. (demo)", "CORPORATION", "320000002-00000", "VAT",
                "Osmeña Blvd., Cebu City", "sales@visayasambulance.example", "032-255-0002", "Carlo Abellana", 45, "DEMO_GOODS", null,
                "Accredited for ambulance fit-outs (demo)");
        sup.create(gio, hana, null, "ONE_TIME", "Juan Dela Cruz Catering (demo)", "SOLE_PROPRIETOR", "320000003-00000", "NON_VAT",
                "Brgy. San Roque, Antipolo City", null, null, null, null, null, null, "Catering for one outreach event; one voucher only (demo)");
        sup.create(gio, hana, "GOV-DOH-01", "GOVERNMENT", "Department of Health – Central Office (demo)", "GOVERNMENT", "320000005-00000", "NON_VAT",
                "San Lazaro Compound, Sta. Cruz, Manila", "accounting@doh.example", null, null, null, null, null,
                "Fund transfers for medical assistance (demo)");
        var winner = sup.create(gio, hana, null, "CLAIMANT", "Maria Santos (prize winner, demo)", "INDIVIDUAL", null, "NON_VAT",
                "Brgy. Ibabang Dupay, Lucena City", null, "0917-000-8801", null, null, null, null, "Jackpot winner, Lotto 6/42 draw (demo)");
        sup.create(gio, hana, null, "CLAIMANT", "Bukas Palad Charity Clinic (beneficiary, demo)", "OTHER", "320000004-00000", "EXEMPT",
                "Malate, Manila", "admin@bukaspalad.example", "02-8523-0004", "Sr. Teresa Lim", null, null, null,
                "Medical assistance beneficiary institution (demo)");
        sup.verifiedBankAccount(gio, hana, winner, "Demo Savings Bank", "Lucena", "Maria Santos", "2000008801",
                "Bank certificate presented with the claim; confirmed by call-back to the mobile number on the claim form (demo)");
        // a change in force today (new contact person), an office move from next month, a deactivation from a later date
        sup.moveOffice(gio, hana, luzon, "Rizal Ave., Sta. Cruz, Manila", "Paolo Reyes", d.today(), "New account officer per supplier's letter (demo)");
        sup.moveOffice(gio, hana, "SUP-0006", "2/F Hidalgo Bldg., Quiapo, Manila", null, d.today().plusMonths(1).withDayOfMonth(1),
                "Moving to a new office next month per its letter; earlier vouchers keep the old address (demo)");
        sup.statusFrom(gio, hana, visayas, "INACTIVE", "Accreditation expires; deactivate from that date (demo)", d.today().plusDays(45));
        // waiting for the approver
        sup.moveOffice(gio, null, luzon, "3/F Medical Plaza, Ortigas Center, Pasig City", null, d.today().plusDays(14),
                "Head office transfer announced by the supplier (demo)");
    }

    @Override
    public Map<String, Integer> expected() {
        return Map.of("sup.supplier_version", 15, "cfg.number_series", 3);
    }
}
