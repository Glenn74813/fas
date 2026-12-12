package localportal;

import java.math.BigDecimal;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.organization.OrgDirectory;

/**
 * Increment 78, GL inquiry and trail (TOR 2.1.2-2.1.8, 2.1.10): journals posted from a module in the head office and in
 * the Luzon branch, each carrying its source document's preparer and approver with their times and a document date
 * earlier than the posting date, so the journal inquiry's filters (office, Report by, fund, source module, preparer,
 * approver, document dates) and the general ledger report's trail columns have something to show. Synthetic amounts.
 */
final class GlInquiryDemo implements DemoArea {

    @Override
    public void load(DemoContext d) {
        var dir = d.bean(OrgDirectory.class);
        var luzon = dir.unitByCodeOn("LUZON", d.today()).map(OrgDirectory.UnitRef::publicId).orElse(d.ho());
        long preparer = d.user("Olga AP Clerk");
        long approver = d.user("Dina Department Manager");
        var posting = d.bean(PostingApi.class);
        var thisMonth = d.today().withDayOfMonth(1);
        var manila = ZoneId.of("Asia/Manila");
        var n = 0;
        for (var office : List.of(d.ho(), luzon)) {
            n++;
            var ref = "DEMO-GLQ-" + n;
            var docDate = thisMonth;
            var postDate = thisMonth.plusDays(2).isAfter(d.today()) ? d.today() : thisMonth.plusDays(2);
            var prepared = docDate.atTime(9, 15).atZone(manila).toInstant();
            var approved = docDate.plusDays(1).isAfter(postDate) ? postDate.atTime(10, 0).atZone(manila).toInstant()
                    : docDate.plusDays(1).atTime(14, 30).atZone(manila).toInstant();
            var amount = new BigDecimal(n == 1 ? "12450.00" : "8730.50");
            var text = (n == 1 ? "Office supplies, head office" : "Office supplies, Luzon branch") + " (demo)";
            d.as("Ben Accountant", () -> d.tx().execute(s -> posting.post(new PostingApi.PostingRequest("accountspayable", "DEMO_VOUCHER", ref, "APPROVED",
                    "demo:" + ref, docDate, postDate, false, text, List.of(
                            new PostingApi.Line("50299990", "OPERATING", office, amount, null, text, null, null),
                            new PostingApi.Line("10102020", "OPERATING", office, null, amount, text, null, null)))
                    .approvedBy(preparer, prepared, approver, approved))));
        }
    }

    @Override
    public Map<String, Integer> expected() {
        return Map.of("acct.posting_link", 2);
    }
}
