package localportal;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.YearMonth;
import java.util.Map;
import ph.gov.pcso.fas.imports.internal.ImportTestSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Data integration (TOR 9.1–9.3; increment 84): a remittance upload stated with its transmittal reference, period and
 * remarks, committed after a second person's approval, and one whose row falls outside the stated period, left with
 * its row error in the upload history. Loaded once: skipped when the reference is already on file.
 */
class DataIntegrationDemo implements DemoArea {

    private static final String WES = "Wes AR Accountant";
    private static final String XIA = "Xia AR Supervisor";
    private static final String REMIT = "bank_account_code,remittance_date,bank_ref,agency_code,agency_name,branch_code,payment_mode,amount,sales_date_to\n";
    static final String REFERENCE = "DEMO-TR-84-0001";

    @Override
    public void load(DemoContext d) {
        int done = d.jdbc().sql("SELECT COUNT(*) FROM imp.import_job WHERE upload_reference = :r").param("r", REFERENCE).query(Integer.class).single();
        if (done > 0) {
            return;
        }
        var period = YearMonth.from(d.today());
        var csv = REMIT + "NCR-COL-01," + d.today() + ",DEMO-R84-0098,AG-0098,Demo Lotto Outlet (transmittal 84),NCR-01,ONCOLL,1250.00,\n";
        var job = d.as(WES, () -> ImportTestSupport.uploadWithDetails(d.ctx(), "REMITTANCE", "demo-transmittal-84.csv",
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)), 1, new BigDecimal("1250.00"), REFERENCE, period.toString(), null, null,
                "Remittances received with the bank's transmittal of the day (demo)"));
        d.as(WES, () -> ImportTestSupport.submit(d.ctx(), job.id()));
        new WorkflowFixtures(d.ctx()).approve("IMPORT_REMITTANCE", job.id(), d.user(XIA));

        // the stated period is checked on every row: a remittance dated last month is a row error naming the column
        var stale = REMIT + "NCR-COL-01," + d.today().withDayOfMonth(1).minusDays(1) + ",DEMO-R84-0097,AG-0097,Demo Lotto Outlet (late),NCR-01,ONCOLL,300.00,\n";
        d.as(WES, () -> ImportTestSupport.uploadWithDetails(d.ctx(), "REMITTANCE", "demo-transmittal-84b.csv",
                new ByteArrayInputStream(stale.getBytes(StandardCharsets.UTF_8)), 1, new BigDecimal("300.00"), "DEMO-TR-84-0002", period.toString(), null, null,
                "Second transmittal of the day (demo)"));
    }

    @Override
    public Map<String, Integer> expected() {
        return Map.of("imp.import_format", 17,
                "imp.import_job WHERE upload_reference IS NOT NULL AND status = 'COMMITTED'", 1,
                "imp.import_job WHERE upload_reference IS NOT NULL AND status = 'HAS_ERRORS'", 1,
                "imp.import_job WHERE format_version IS NOT NULL", 2);
    }
}
