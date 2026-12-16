package ph.gov.pcso.fas.accountsreceivable.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import ph.gov.pcso.fas.imports.internal.ImportTestSupport;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Increment 181, TOR 25.1.1 and 25.1.2 on SQL Server: the lottery provider's own files (demo layout) checked as a whole
 * and loaded through the upload pipeline, the sales type and advance horizon checks, and the agent master file applied
 * prospectively with its history. Agencies, files and amounts are synthetic test data.
 */
@Tag("TOR-25.1.1")
@Tag("TOR-25.1.2")
class ProviderFilesIT extends ArItBase {

    private static final DateTimeFormatter YMD = DateTimeFormatter.ofPattern("yyyyMMdd");

    @Autowired
    ProviderFiles files;
    @Autowired
    AgentMasterSchedule schedule;
    @Autowired
    AgentMasterHistoryController historyApi;

    private String provider() {
        return "T" + sfx;
    }

    private String file(String kind, int seq, List<Map<String, String>> details, Long total, String encoding) {
        var layout = ProviderFileLayouts.layout(kind);
        var sum = total != null ? total : details.stream().map(m -> m.getOrDefault(layout.totalField(), "")).filter(s -> !s.isEmpty())
                .mapToLong(Long::parseLong).sum();
        var sb = new StringBuilder(ProviderFileLayouts.record(layout.header(), Map.of("record_type", "H", "file_kind", kind, "provider_code", provider(),
                "business_date", today.format(YMD), "file_seq", Integer.toString(seq), "created_at", today.format(YMD) + "233000"), encoding)).append("\r\n");
        details.forEach(d -> sb.append(ProviderFileLayouts.record(layout.detail(), d, encoding)).append("\r\n"));
        sb.append(ProviderFileLayouts.record(layout.trailer(), Map.of("record_type", "T", "record_count", Integer.toString(details.size()),
                "control_total", Long.toString(sum)), encoding)).append("\r\n");
        return sb.toString();
    }

    private Map<String, String> sale(String agency, LocalDate draw, String type, String gross) {
        return Map.of("record_type", "D", "business_date", today.format(YMD), "draw_date", draw.format(YMD), "sales_type", type, "game_code", GAME,
                "agency_code", agency, "gross_sales", gross, "deductions", "0");
    }

    private ProviderFiles.ProviderFileView load(long user, String name, String content) {
        return Actors.as(user, () -> files.upload(name, content.getBytes(StandardCharsets.UTF_8)));
    }

    private static List<String> problems(Throwable t) {
        return ((DomainException) t).violations().stream().map(DomainException.Violation::message).toList();
    }

    @Test
    void aFixedWidthSalesFileIsCheckedAsAWholeAndBecomesAnUploadForApproval() {
        var agency = "AG" + sfx;
        agent(agency);
        var content = file("SALES", 1, List.of(sale(agency, today, "D", "1250000"), sale(agency, today.plusDays(2), "A", "180000")), null, "FIXED");
        var loaded = load(revAcct, "sales-" + sfx + ".txt", content);
        assertThat(loaded.kind()).isEqualTo("SALES");
        assertThat(loaded.encoding()).isEqualTo("FIXED");
        assertThat(loaded.recordCount()).isEqualTo(2);
        assertThat(loaded.controlTotal()).isEqualByComparingTo("14300.00");
        assertThat(loaded.importStatus()).isEqualTo("VALIDATED");
        assertThat(loaded.validRows()).isEqualTo(2);
        assertThat(loaded.warnings()).isEmpty();
        var rows = Actors.as(revAcct, () -> ImportTestSupport.rows(ctx, loaded.importJobId()));
        assertThat(rows).extracting(r -> r.values().get("sales_type")).containsExactly("DRAWN", "ADVANCE");
        assertThat(rows.getFirst().values()).containsEntry("gross_sales", "12500.00");

        // approved by another person, committed and read back like any sales upload
        Actors.as(revAcct, () -> ImportTestSupport.submit(ctx, loaded.importJobId()));
        new WorkflowFixtures(ctx).approve("IMPORT_SALES", loaded.importJobId(), arSup);
        var controls = Actors.as(revAcct, () -> ImportTestSupport.controls(ctx, loaded.importJobId()));
        assertThat(controls.reconciliation()).isEqualTo("MATCHED");
        assertThat(controls.reconciledTotal()).isEqualByComparingTo("14300.00");

        // the same file number again, even with other content: refused, nothing loaded
        var again = file("SALES", 1, List.of(sale(agency, today, "D", "990000")), null, "FIXED");
        assertThatThrownBy(() -> load(revAcct, "sales-again-" + sfx + ".txt", again)).isInstanceOf(Errors.RuleViolation.class)
                .satisfies(t -> assertThat(problems(t)).anyMatch(p -> p.contains("already loaded")));
        // a trailer that does not agree with the records: refused
        var badTotal = file("SALES", 2, List.of(sale(agency, today, "D", "990000")), 990001L, "FIXED");
        assertThatThrownBy(() -> load(revAcct, "sales-bad-" + sfx + ".txt", badTotal)).isInstanceOf(Errors.RuleViolation.class)
                .satisfies(t -> assertThat(problems(t)).anyMatch(p -> p.contains("control total")));
        // a record of the wrong length: refused with its line
        var cut = content.replace(content.lines().toList().get(1), content.lines().toList().get(1) + "X");
        assertThatThrownBy(() -> load(revAcct, "sales-cut-" + sfx + ".txt", cut.replace("000001", "000003"))).isInstanceOf(Errors.RuleViolation.class)
                .satisfies(t -> assertThat(problems(t)).anyMatch(p -> p.startsWith("Line 2")));
        // a gap in the provider's numbering is loaded with a warning; the CSV encoding of the same records is read alike
        var gap = load(revAcct, "sales-gap-" + sfx + ".csv", file("SALES", 4, List.of(sale(agency, today.plusDays(1), "A", "990000")), null, "CSV"));
        assertThat(gap.encoding()).isEqualTo("CSV");
        assertThat(gap.warnings()).singleElement().asString().contains("2 to 3");
        assertThat(gap.importStatus()).isEqualTo("VALIDATED");
    }

    @Test
    void theSalesTypeMustAgreeWithTheDatesAndAdvanceSalesHaveAHorizon() {
        var agency = "AS" + sfx;
        agent(agency);
        var job = upload(revAcct, "SALES", SALES + ",sales_type", String.join("\n",
                today + "," + today.plusDays(1) + "," + GAME + "," + agency + ",100.00,0,,DRAWN",
                today + "," + today + "," + GAME + "," + agency + ",101.00,0,,ADVANCE",
                today + "," + today.plusDays(35) /* demo limit 30 days */ + "," + GAME + "," + agency + ",102.00,0,,ADVANCE",
                today + "," + today.plusDays(3) + "," + GAME + "," + agency + ",103.00,0,,ADVANCE") + "\n");
        var rows = Actors.as(revAcct, () -> ImportTestSupport.rows(ctx, job.id()));
        assertThat(rows.get(0).errors()).anyMatch(e -> e.contains("Reported as drawn"));
        assertThat(rows.get(1).errors()).anyMatch(e -> e.contains("Reported as advance"));
        assertThat(rows.get(2).errors()).anyMatch(e -> e.contains("at most"));
        assertThat(rows.get(3).status()).isEqualTo("VALID");
    }

    @Test
    void theAgentMasterFileAppliesChangesProspectivelyWithHistory() {
        var known = "AK" + sfx;
        var knownId = agent(known);
        var added = "AN" + sfx;
        var details = List.<Map<String, String>>of(master("A", added, "Agency Added (synthetic)", ""),
                master("D", known, "Synthetic Agency " + known, today.plusDays(3).format(YMD)));
        var loaded = load(arAcct, "agents-" + sfx + ".txt", file("AGENT_MASTER", 1, details, null, "FIXED"));
        assertThat(loaded.importStatus()).isEqualTo("VALIDATED");
        var rows = Actors.as(arAcct, () -> ImportTestSupport.rows(ctx, loaded.importJobId()));
        assertThat(rows.get(0).change()).isEqualTo("NEW");
        assertThat(rows.get(1).change()).isEqualTo("UPDATE");
        assertThat(rows.get(1).values()).containsEntry("status", "INACTIVE");
        assertThat(rows.get(1).before()).containsEntry("status", "ACTIVE");

        Actors.as(arAcct, () -> ImportTestSupport.submit(ctx, loaded.importJobId()));
        new WorkflowFixtures(ctx).approve("IMPORT_AGENT_MASTER", loaded.importJobId(), arSup);
        var controls = Actors.as(arAcct, () -> ImportTestSupport.controls(ctx, loaded.importJobId()));
        assertThat(controls.reconciliation()).isEqualTo("MATCHED");
        assertThat(controls.reconciledRows()).isEqualTo(2);
        // the new agency is in at once; the deactivation waits for its date
        assertThat(status(added)).isEqualTo(true);
        assertThat(status(known)).isEqualTo(true);
        var scheduled = Actors.as(arAcct, () -> historyApi.history(knownId));
        assertThat(scheduled.getFirst().status()).isEqualTo("SCHEDULED");
        assertThat(scheduled.getFirst().kind()).isEqualTo("DEACTIVATE");
        assertThat(scheduled.getFirst().effectiveDate()).isEqualTo(today.plusDays(3));
        assertThat(scheduled).anyMatch(c -> c.source().equals("SCREEN") && c.kind().equals("NEW"));
        assertThat(Actors.as(arAcct, () -> historyApi.scheduled())).anyMatch(c -> c.agencyCode().equals(known));

        // the date comes (simulated by moving the change's date): the nightly run applies it
        jdbc.sql("UPDATE ar.agent_master_change SET effective_date = :d WHERE agency_code = :c AND status = 'SCHEDULED'").param("d", today)
                .param("c", known).update();
        var run = Actors.as(arAcct, () -> schedule.applyDue());
        assertThat(run.applied()).isGreaterThanOrEqualTo(1);
        assertThat(status(known)).isEqualTo(false);
        var after = Actors.as(arAcct, () -> historyApi.history(knownId));
        assertThat(after.getFirst().status()).isEqualTo("APPLIED");
        assertThat(after.getFirst().changes()).anySatisfy(c -> {
            assertThat(c.label()).isEqualTo("Status");
            assertThat(c.before()).isEqualTo("Active");
            assertThat(c.after()).isEqualTo("Inactive");
        });

        // actions that contradict the master file are refused with the record, and a past effective date is a row error
        var wrong = List.<Map<String, String>>of(master("A", known, "Duplicate add (synthetic)", ""), master("C", "ZZ" + sfx, "Unknown (synthetic)", ""));
        assertThatThrownBy(() -> load(arAcct, "agents-wrong-" + sfx + ".txt", file("AGENT_MASTER", 2, wrong, null, "FIXED")))
                .isInstanceOf(Errors.RuleViolation.class).satisfies(t -> assertThat(problems(t)).hasSize(2));
        var past = load(arAcct, "agents-past-" + sfx + ".txt", file("AGENT_MASTER", 2,
                List.of(master("C", added, "Agency Added Renamed (synthetic)", today.minusDays(1).format(YMD))), null, "FIXED"));
        assertThat(Actors.as(arAcct, () -> ImportTestSupport.rows(ctx, past.importJobId())).getFirst().errors())
                .anyMatch(e -> e.contains("in the past"));
    }

    private Map<String, String> master(String action, String code, String name, String effective) {
        var m = new LinkedHashMap<String, String>();
        m.put("record_type", "D");
        m.put("action", action);
        m.put("agency_code", code);
        m.put("agency_name", name);
        m.put("branch_code", branchCode);
        m.put("agent_type", "INDIVIDUAL");
        m.put("effective_date", effective);
        m.put("address", "Test address");
        return m;
    }

    private boolean status(String code) {
        return "ACTIVE".equals(jdbc.sql("SELECT status FROM ar.agent WHERE agency_code = :c").param("c", code).query(String.class).single());
    }
}
