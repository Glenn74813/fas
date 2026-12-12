package localportal;

import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.accountspayable.internal.TaxDemoSupport;
import ph.gov.pcso.fas.suppliers.internal.SupplierFixtures;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;

/**
 * Increment 87, accounts payable tax compliance (TOR 11.3-11.5). The Bureau of Internal Revenue and the LGUs where the
 * demo outlets sell (the NCR cities, and Taytay with its province Rizal for the outlets with no address) are payees;
 * every outlet is assigned to its city or municipality. The demo game DEMO_LOTTO is priced at P20 a ticket for the
 * documentary stamp tax and earns the lotto LGU shares of EO 357 (the approved settings otherwise keep the legal
 * defaults). For the month of the oldest unpaid sales, Olga prepares the DST and LGU share computations and Carla
 * approves them; the DST computation has its voucher to the BIR, the LGU computation waits for its vouchers. A
 * cooperative's exemption from withholding is recorded and approved. Codes and TINs are synthetic, marked (demo).
 */
final class TaxComplianceDemo implements DemoArea {

    /** LGU code, name, type, and the city named in the outlets' addresses. PSGC-style codes, for the demo only. */
    private static final String[][] CITIES = {
        {"DEMO-137401000", "Mandaluyong City (demo)", "Mandaluyong"}, {"DEMO-137403000", "Pasig City (demo)", "Pasig"},
        {"DEMO-137404000", "Quezon City (demo)", "Quezon City"}, {"DEMO-133900000", "City of Manila (demo)", "Manila"},
        {"DEMO-137602000", "Makati City (demo)", "Makati"}, {"DEMO-137607000", "Taguig City (demo)", "Taguig"},
        {"DEMO-137402000", "Marikina City (demo)", "Marikina"}, {"DEMO-137405000", "San Juan City (demo)", "San Juan"},
        {"DEMO-137605000", "Pasay City (demo)", "Pasay"}, {"DEMO-137501000", "Caloocan City (demo)", "Caloocan"}};

    @Override
    public void load(DemoContext d) {
        long gio = d.user("Gio Supplier Admin");
        long hana = d.user("Hana Supplier Approver");
        long olga = d.user("Olga AP Clerk");
        long carla = d.user("Carla Chief Accountant");
        var sup = new SupplierFixtures(d.ctx());
        var tax = new TaxDemoSupport(d.ctx());
        var cfg = new ConfigTestSupport(d.ctx());
        long maker = d.user("Ivan Config Maker");
        long checker = d.user("Joy Config Approver");
        cfg.approved(maker, checker, "ap.dst", """
                {"rate":0.20,"perPeso":1.00,"ticketPrices":{"LOTTO":20,"DIGIT":12,"KENO":12,"STL":10,"DEMO_LOTTO":20},"dueDays":5,"fund":"OPERATING",
                 "expenseAccount":"50215010","payeeSupplierCode":"BIR"}""", AccountingFixtures.EPOCH);
        cfg.approved(maker, checker, "ap.lgu-shares", """
                {"base":"NET_SHARE","fund":"CHARITY","expenseAccount":"50214030","rules":[
                 {"productLines":["LOTTO","DEMO_LOTTO"],"city":0.05,"municipality":0.03,"provinceOfMunicipality":0.02,"provinceOfCity":0,"source":"EO 357 s. 1996"},
                 {"productLines":["STL"],"city":0.10,"municipality":0.10,"provinceOfMunicipality":0.05,"provinceOfCity":0.05,"source":"2020 STL Revised IRR Sec. 39"}]}""",
                AccountingFixtures.EPOCH);

        sup.supplier(gio, hana, "BIR", "Bureau of Internal Revenue (demo)", "000000001-00000", null, "20101010");
        int n = 0;
        var byCity = new LinkedHashMap<String, UUID>();
        for (var c : CITIES) {
            n++;
            var payee = sup.supplier(gio, hana, "LGU-" + c[0].substring(5), c[1].replace(" (demo)", " Treasurer (demo)"), String.format("0009%05d-00000", n),
                    null, "20101010");
            byCity.put(c[2], tax.lgu(olga, c[0], c[1], "CITY", null, "NCR", payee));
        }
        var rizal = tax.lgu(olga, "DEMO-045800000", "Province of Rizal (demo)", "PROVINCE", null, "Region IV-A",
                sup.supplier(gio, hana, "LGU-045800000", "Province of Rizal Treasurer (demo)", "000900011-00000", null, "20101010"));
        var taytay = tax.lgu(olga, "DEMO-045813000", "Municipality of Taytay (demo)", "MUNICIPALITY", rizal, "Region IV-A",
                sup.supplier(gio, hana, "LGU-045813000", "Municipality of Taytay Treasurer (demo)", "000900012-00000", null, "20101010"));

        // every outlet to the city in its address; outlets with none to Taytay
        var assign = new LinkedHashMap<UUID, List<String>>();
        d.jdbc().sql("SELECT agency_code, address FROM ar.agent ORDER BY agency_code").query((rs, i) -> new String[] {rs.getString(1), rs.getString(2)})
                .list().forEach(a -> {
                    var lgu = byCity.entrySet().stream().filter(e -> a[1] != null && a[1].contains(e.getKey())).map(Map.Entry::getValue).findFirst().orElse(taytay);
                    assign.computeIfAbsent(lgu, k -> new ArrayList<>()).add(a[0]);
                });
        assign.forEach((lgu, codes) -> tax.assign(olga, lgu, codes));

        var coop = sup.supplier(gio, hana, "SUP-COOP87", "Demo Employees Multi-Purpose Cooperative (demo)", "000900087-00000", null, "20101010");
        tax.exemption(olga, carla, coop, "CTE-DEMO-2026-0087", "Bureau of Internal Revenue, RDO 39 (demo)",
                "RA 9520 (Philippine Cooperative Code), Art. 60: duly registered cooperatives are exempt (demo)", d.today().withDayOfYear(1),
                d.today().withDayOfYear(1).plusYears(3).minusDays(1));

        // the month of the oldest unpaid sales (35 days or more ago) is over in any month the portal starts
        var month = YearMonth.from(d.today().minusDays(35));
        tax.computation(olga, carla, "DST", month, d.ho(), true);
        tax.computation(olga, carla, "LGU", month, d.ho(), false);
    }

    @Override
    public Map<String, Integer> expected() {
        return Map.of("ap.lgu", 12, "ap.lgu_agent", 12, "ap.tax_exemption", 1, "ap.tax_computation", 2, "ap.tax_computation_line", 2);
    }
}
