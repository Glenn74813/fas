package localportal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;

/**
 * Increments 64-65, reporting dimensions and structure changes (TOR 1.2, 1.3, 1.4, 1.6): sectors of the head office
 * (illustrative, not PCSO's own table of organization). The head office and its departments are reported under the
 * Corporate Services Sector and the Luzon area's branches under the Branch Operations Sector, by placement across the
 * structure, from when each unit exists. Then the changes a reorganisation brings, effective-dated:
 * <ul>
 * <li>the Internal Audit Office moved to a Governance and Audit Sector from the start of this month (its earlier
 * placement ended, kept in its history), so reports "as the structure stood" and "as it stands now" differ;</li>
 * <li>the Legal Department to move to that sector from the start of next year (a placement still to come);</li>
 * <li>a Records Management Office closed at the end of last month, succeeded by the Administrative Services
 * Department;</li>
 * <li>a Project Management Office closing at the end of this month: its successor is named and the journal moving its
 * balances to the successor is prepared, waiting to be submitted for approval, so it cannot close yet.</li>
 * </ul>
 */
final class DimensionsDemo implements DemoArea {

    @Override
    public void load(DemoContext d) {
        long admin = d.user("Ana Administrator");
        var org = new OrgFixtures(d.ctx());
        var dir = d.ctx().getBean(OrgDirectory.class);
        var from = AccountingFixtures.EPOCH;
        var corporate = org.named(admin, "SEC-CS", "Corporate Services Sector (demo)", "SECTOR", d.ho(), from);
        var branches = org.named(admin, "SEC-BO", "Branch Operations Sector (demo)", "SECTOR", d.ho(), from);
        var governance = org.named(admin, "SEC-GA", "Governance and Audit Sector (demo)", "SECTOR", d.ho(), from);
        var reason = "Table of organization, office order 2026-07 (demo)";
        // the head office's own records (most vouchers and journals) are corporate services; the branches below are placed in their own sector
        org.place(d.ctx(), admin, d.ho(), "SECTOR", corporate, reason, from);
        for (var code : List.of("HO-FIN", "HO-OPS", "HO-ADM", "HO-ITD", "HO-LGL", "HO-IAD")) {
            dir.unitByCodeOn(code, d.today()).ifPresent(u -> org.place(d.ctx(), admin, u.publicId(), "SECTOR", corporate, reason, firstDay(d, u.id())));
        }
        dir.unitByCodeOn("LUZON", d.today()).ifPresent(u -> org.place(d.ctx(), admin, u.publicId(), "SECTOR", branches, reason, firstDay(d, u.id())));

        // a re-categorisation in force since the start of this month, and one still to come at the start of next year
        dir.unitByCodeOn("HO-IAD", d.today()).ifPresent(u -> {
            var since = d.today().withDayOfMonth(1);
            org.place(d.ctx(), admin, u.publicId(), "SECTOR", governance, "Office order 2026-21: internal audit reports to the Governance and Audit Sector (demo)",
                    since.isAfter(firstDay(d, u.id())) ? since : firstDay(d, u.id()).plusDays(1));
        });
        dir.unitByCodeOn("HO-LGL", d.today()).ifPresent(u -> org.place(d.ctx(), admin, u.publicId(), "SECTOR", governance,
                "Office order 2026-22: legal services move to the Governance and Audit Sector next year (demo)", d.today().withDayOfYear(1).plusYears(1)));

        // a unit that closed at the end of last month, its records taken over by the Administrative Services Department
        var adm = dir.unitByCodeOn("HO-ADM", d.today()).orElseThrow();
        var admin2 = adm.publicId();
        var thisMonth = d.today().withDayOfMonth(1);
        // in January the department (created at the start of the year) was not yet there last month: the head office takes over then
        var takesOver = firstDay(d, adm.id()).isBefore(thisMonth) ? admin2 : d.ho();
        var records = org.named(admin, "HO-RMO", "Records Management Office (demo)", "UNIT", d.ho(), from);
        org.successor(d.ctx(), admin, records, takesOver, thisMonth, "Board resolution no. 2026-040: records management merged into administrative services (demo)");
        org.close(admin, records, thisMonth.minusDays(1), "Board resolution no. 2026-040: merged into the Administrative Services Department (demo)");

        // a unit closing at the end of this month: it still holds a balance, so its successor is named and the transfer journal prepared
        var pmo = org.named(admin, "HO-PMO", "Project Management Office (demo)", "UNIT", d.ho(), from);
        var text = "Supplies charged to the project management office (demo)";
        var amount = new BigDecimal("18500.00");
        d.as("Ben Accountant", () -> d.tx().execute(s -> d.bean(PostingApi.class).post(new PostingApi.PostingRequest("demo", "DEMO", "DEMO-PMO-1", "POSTED",
                "demo:DEMO-PMO-1", thisMonth, thisMonth, false, text, List.of(new PostingApi.Line("50299990", "OPERATING", pmo, amount, null, text, null, null),
                        new PostingApi.Line("10102020", "OPERATING", pmo, null, amount, text, null, null))))));
        org.successor(d.ctx(), admin, pmo, admin2, thisMonth.plusMonths(1), "Board resolution no. 2026-041: projects office folded into administrative services (demo)");
        new AccountingFixtures(d.ctx()).unitTransfer(d.user("Ben Accountant"), pmo);
    }

    /** The day a unit came into the structure: a placement applies from then at the earliest. */
    private static LocalDate firstDay(DemoContext d, long unitId) {
        var first = d.jdbc().sql("SELECT MIN(valid_from) FROM org.org_unit_version WHERE org_unit_id = :u").param("u", unitId).query(LocalDate.class).single();
        return first.isAfter(AccountingFixtures.EPOCH) ? first : AccountingFixtures.EPOCH;
    }

    @Override
    public Map<String, Integer> expected() {
        return Map.of("org.unit_dimension", 6, "org.unit_succession", 2);
    }
}
