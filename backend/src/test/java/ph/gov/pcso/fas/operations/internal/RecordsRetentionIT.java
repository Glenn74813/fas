package ph.gov.pcso.fas.operations.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.documents.internal.DocumentFixtures;
import ph.gov.pcso.fas.documents.internal.DocumentPrinting;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.integrity.RetainedRecords;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;

/**
 * Records retention (TOR 1.13; RA 9470; NAP General Records Disposition Schedule, General Circular No. 5, s. 2023) on
 * SQL Server: every kind of record is on the schedule and its table refuses deletes; a series rule is at least ten
 * years and approved by a second person, effective-dated; settled records past their active period are archived with
 * checksums, searched, checked and restored; a disposal request names NAP's authority, is refused for held, unsettled
 * or not post-audited records, is approved by someone else, leaves tombstones, tells the COA auditor and prints a
 * certificate of disposal in three copies. The records are synthetic COA notices of 2009, settled in 2010.
 */
@Tag("TOR-1.13")
class RecordsRetentionIT extends SqlServerIntegrationTest {

    static final List<String> EVERY_FAMILY = List.of("JOURNALS", "GENERAL_LEDGER", "VOUCHERS", "PAYMENT_REQUESTS", "SUPPLIER_INVOICES", "BILLS",
            "CUSTOMER_PAYMENTS", "RECEIPTS", "ORDERS_OF_PAYMENT", "DEPOSITS", "FUND_TRANSFERS", "PETTY_CASH", "DISHONORED_CHECKS", "CHECKS", "RECEIVABLES",
            "REMITTANCES", "CASH_ADVANCES", "LIQUIDATIONS", "WRITE_OFFS", "ASSETS", "ASSET_EVENTS", "PROPERTY_DISPOSALS", "PROPERTY_TRANSFERS", "RECEIVING",
            "STOCK_DOCUMENTS", "REQUISITIONS", "PURCHASE_REQUESTS", "PURCHASE_ORDERS", "BUDGET", "BUDGET_AMENDMENTS", "LEAVE_VALUATIONS", "INCOME_TAX",
            "STATEMENTS", "ATTACHMENTS", "PRINTED_REPORTS", "IMPORTS", "AUDIT", "BANK_RECONCILIATIONS", "SALES_REPORTS", "REALLOCATIONS", "COA_NOTICES");

    @Autowired
    ApplicationContext ctx;
    @Autowired
    RetentionService retention;
    @Autowired
    RetentionSchedules schedules;
    @Autowired
    RecordsArchive archive;
    @Autowired
    RecordsDisposal disposal;
    @Autowired
    List<RetainedRecords> families;
    @Autowired
    JdbcClient jdbc;

    @Test
    void everyKindOfRecordIsOnTheScheduleAndItsTableRefusesDeletes() {
        var fx = new IdentityFixtures(ctx);
        var auditor = fx.user("Retention Auditor");
        fx.activeGrant(auditor, "AUDITOR");
        var s = Actors.as(auditor, () -> retention.schedule());
        assertThat(s.families()).extracting(RetentionService.FamilyView::family).containsAll(EVERY_FAMILY);
        assertThat(s.families()).allSatisfy(f -> {
            assertThat(f.records()).isEqualTo(f.years().stream().mapToLong(RetentionService.YearRow::records).sum());
            assertThat(f.rule().permanent() || f.rule().retentionYears() >= 10).as(f.family() + " kept at least ten years").isTrue();
        });
        for (var f : families) {
            assertThat(f.itemised()).as(f.family() + " lists its records one by one").isTrue();
            // each family's queries run (a typo in a module's expression would fail here, not in production)
            f.items(RetainedRecords.Query.page(LocalDate.now(), false, 0, 3));
            f.items(new RetainedRecords.Query(null, "X", LocalDate.of(2000, 1, 1), LocalDate.now(), "Y", true, 0, 3));
            f.items(RetainedRecords.Query.page(null, false, 0, 1)).forEach(i -> {
                assertThat(f.item(i.ref())).isPresent();
                assertThat(f.content(i.ref())).hasValueSatisfying(c -> assertThat(c).startsWith("{"));
            });
            var guarded = f.table().equals("aud.audit_event") || f.table().equals("doc.attachment") ? 1 : 0;
            var triggers = jdbc.sql("""
                    SELECT COUNT(*) FROM sys.triggers tr JOIN sys.trigger_events te ON te.object_id = tr.object_id
                    WHERE te.type_desc = 'DELETE' AND tr.parent_id = OBJECT_ID(:t)""").param("t", f.table()).query(Integer.class).single();
            assertThat(triggers + guarded).as(f.table() + " refuses deletes in the database").isPositive();
        }
    }

    @Test
    void recordsAreArchivedWithChecksumsAndDisposedOfOnlyWithNapAuthorityAndASecondPerson() throws Exception {
        var fx = new IdentityFixtures(ctx);
        var officer = fx.user("Records Officer");
        fx.activeGrant(officer, "RECORDS_OFFICER");
        var approver = fx.user("Records Approver");
        fx.activeGrant(approver, "RECORDS_APPROVER");
        var auditor = fx.user("COA Auditor");
        fx.activeGrant(auditor, "AUDITOR");
        var today = LocalDate.now(java.time.ZoneId.of("Asia/Manila"));

        // the series rule: under ten years refused; the proposer cannot approve; a later version takes over from its date
        assertThatThrownBy(() -> Actors.as(officer, () -> schedules.propose(rule(7, 1, LocalDate.of(2000, 1, 1))))).isInstanceOf(Errors.RuleViolation.class)
                .hasMessageContaining("10 years");
        var v1 = Actors.as(officer, () -> schedules.propose(rule(10, 1, LocalDate.of(2000, 1, 1))));
        assertThatThrownBy(() -> Actors.as(officer, () -> schedules.approve(v1.id(), "ok"))).isInstanceOf(Errors.Forbidden.class);
        var both = fx.user("Records Lead");
        fx.activeGrant(both, "RECORDS_OFFICER");
        fx.activeGrant(both, "RECORDS_APPROVER");
        var own = Actors.as(both, () -> schedules.propose(rule(10, 1, LocalDate.of(1999, 1, 1))));
        assertThatThrownBy(() -> Actors.as(both, () -> schedules.approve(own.id(), "ok"))).isInstanceOf(Errors.SodViolation.class);
        Actors.as(both, () -> schedules.withdraw(own.id()));
        var approved = Actors.as(approver, () -> schedules.approve(v1.id(), "GRDS 2023 (synthetic)"));
        assertThat(approved.status()).isEqualTo("APPROVED");
        assertThat(approved.decidedBy()).isEqualTo("Records Approver");
        var v2 = Actors.as(officer, () -> schedules.propose(rule(12, 1, today.plusDays(1))));
        Actors.as(approver, () -> schedules.approve(v2.id(), "revised schedule (synthetic)"));
        assertThat(schedules.rule("COA_NOTICES", today).retentionYears()).isEqualTo(10);
        assertThat(schedules.rule("COA_NOTICES", today.plusDays(1)).retentionYears()).isEqualTo(12);
        var stale = Actors.as(officer, () -> schedules.propose(rule(15, 1, LocalDate.of(2001, 1, 1))));
        assertThatThrownBy(() -> Actors.as(approver, () -> schedules.approve(stale.id(), "x"))).isInstanceOf(Errors.Conflict.class);
        assertThatThrownBy(() -> jdbc.sql("UPDATE ops.retention_series SET retention_years = 5 WHERE public_id = :id").param("id", v1.id()).update())
                .hasMessageContaining("ck_rs_years");

        // four settled notices of 2009, and an open one naming the third
        var sfx = Long.toString(System.nanoTime() % 1_000_000);
        var no = new String[4];
        for (int i = 0; i < 4; i++) {
            no[i] = "RT" + sfx + "-" + i;
            notice(no[i], LocalDate.of(2009, 3, 1 + i), "SETTLED", LocalDate.of(2010, 2, 1), "DV-2009-" + sfx + i, officer);
        }
        notice("RT" + sfx + "-OPEN", today.minusDays(10), "OPEN", null, no[2], officer);
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM coa.audit_notice WHERE notice_no = :n").param("n", no[0]).update())
                .hasMessageContaining("cannot be deleted");

        // the archive: settled records past their active year, each with its checksum and the batch's
        assertThatThrownBy(() -> Actors.as(auditor, () -> archive.archive("COA_NOTICES"))).isInstanceOf(Errors.Forbidden.class);
        var batch = Actors.as(officer, () -> archive.archive("COA_NOTICES"));
        assertThat(batch.batchNo()).startsWith("ARC-" + today.getYear() + "-");
        assertThat(batch.checksum()).hasSize(64);
        var mine = Actors.as(auditor, () -> archive.search("COA_NOTICES", "RT" + sfx, null, null, null, null));
        assertThat(mine).extracting(RecordsArchive.ArchivedRow::number).containsExactlyInAnyOrder(no);
        assertThat(Actors.as(auditor, () -> archive.search(null, null, LocalDate.of(2009, 3, 2), LocalDate.of(2009, 3, 2), null, "ARCHIVED")))
                .extracting(RecordsArchive.ArchivedRow::number).contains(no[1]).doesNotContain(no[0]);
        assertThat(Actors.as(auditor, () -> archive.search("COA_NOTICES", null, null, null, "DV-2009-" + sfx + "3", null))).singleElement()
                .extracting(RecordsArchive.ArchivedRow::number).isEqualTo(no[3]);
        assertThat(Actors.as(auditor, () -> archive.verify(batch.id())).intact()).isTrue();
        var a0 = byNumber(mine, no[0]);
        var detail = Actors.as(auditor, () -> archive.view(a0.id()));
        assertThat(detail.copyIntact()).isTrue();
        assertThat(detail.liveMatches()).isTrue();
        assertThat(detail.content()).contains(no[0]).contains("\"status\":\"SETTLED\"");
        assertThatThrownBy(() -> jdbc.sql("UPDATE ops.archive_record SET content = N'{}' WHERE public_id = :id").param("id", a0.id()).update())
                .hasMessageContaining("cannot be changed");
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM ops.archive_record WHERE public_id = :id").param("id", a0.id()).update())
                .hasMessageContaining("cannot be deleted");
        assertThatThrownBy(() -> Actors.as(officer, () -> archive.archive("COA_NOTICES"))).isInstanceOf(Errors.RuleViolation.class);

        // restore: back in active use with a reason, once
        var a3 = byNumber(mine, no[3]);
        var restored = Actors.as(officer, () -> archive.restore(a3.id(), "Needed for a case (synthetic)"));
        assertThat(restored.record().status()).isEqualTo("RESTORED");
        assertThat(restored.restoredBy()).isEqualTo("Records Officer");
        assertThatThrownBy(() -> Actors.as(officer, () -> archive.restore(a3.id(), "again"))).isInstanceOf(Errors.Conflict.class);

        // what may be disposed of: not before COA has post-audited 2009; not the held one; not the one on an open notice
        var hold = Actors.as(officer, () -> retention.place("COA_NOTICES", no[1], "Pending case (synthetic)", "Legal memorandum no. 0 (synthetic)"));
        java.util.function.Function<String, RecordsDisposal.Candidate> cand = n -> Actors.as(auditor, () -> disposal.candidates("COA_NOTICES")).stream()
                .filter(c -> n.equals(c.number())).findFirst().orElseThrow();
        if (!schedules.postAudited(2009)) {
            assertThat(cand.apply(no[0]).keptBecause()).contains("not yet post-audited");
            Actors.as(officer, () -> schedules.recordPostAudit(2009, "COA Annual Audit Report CY 2009 (synthetic)", LocalDate.of(2010, 6, 30), null));
        }
        assertThat(cand.apply(no[0]).eligible()).isTrue();
        assertThat(cand.apply(no[1]).keptBecause()).contains("Legal hold");
        assertThat(cand.apply(no[2]).keptBecause()).contains("COA notice");

        var nap = "NAP-RDA-2026-" + sfx + " (synthetic)";
        assertThatThrownBy(() -> Actors.as(officer, () -> disposal.request(new RecordsDisposal.NewRequest("COA_NOTICES", List.of(byNumber(mine, no[1]).id()), nap,
                today.minusDays(5), "SHREDDING", "Past retention (synthetic)")))).isInstanceOf(Errors.RuleViolation.class).hasMessageContaining("Legal hold");
        assertThatThrownBy(() -> Actors.as(officer, () -> disposal.request(new RecordsDisposal.NewRequest("COA_NOTICES", List.of(a0.id()), " ",
                today.minusDays(5), "SHREDDING", "Past retention (synthetic)")))).isInstanceOf(Errors.RuleViolation.class);
        var req = Actors.as(officer, () -> disposal.request(new RecordsDisposal.NewRequest("COA_NOTICES", List.of(a0.id()), nap, today.minusDays(5),
                "SHREDDING", "Past retention (synthetic)")));
        assertThat(req.request().status()).isEqualTo("PENDING_APPROVAL");
        assertThat(req.items()).singleElement().satisfies(i -> assertThat(i.checksum()).isEqualTo(a0.checksum()));
        assertThatThrownBy(() -> Actors.as(officer, () -> disposal.approve(req.request().id(), "ok"))).isInstanceOf(Errors.Forbidden.class);

        // a hold placed on the record after the request stops its approval until released (by someone else)
        var late = Actors.as(officer, () -> retention.place("COA_NOTICES", no[0], "New case (synthetic)", "Court order no. 0 (synthetic)"));
        assertThatThrownBy(() -> Actors.as(approver, () -> disposal.approve(req.request().id(), "ok"))).isInstanceOf(Errors.RuleViolation.class)
                .hasMessageContaining("Legal hold");
        Actors.as(approver, () -> retention.release(late.id(), "Case closed (synthetic)"));
        var done = Actors.as(approver, () -> disposal.approve(req.request().id(), "Witnessed by NAP and COA (synthetic)"));
        assertThat(done.request().status()).isEqualTo("APPROVED");
        assertThat(done.request().coaNotifiedAt()).isNotNull();
        assertThat(done.items()).allSatisfy(i -> assertThat(i.disposedAt()).isNotNull());

        // the tombstone stays: number, date, amount, checksum and authority; the copy is cleared; it cannot come back
        var tomb = Actors.as(auditor, () -> archive.view(a0.id()));
        assertThat(tomb.record().status()).isEqualTo("DISPOSED");
        assertThat(tomb.content()).isNull();
        assertThat(tomb.record().checksum()).isEqualTo(a0.checksum());
        assertThat(tomb.record().amount()).isEqualByComparingTo("1000.00");
        assertThat(tomb.napAuthority()).contains(nap);
        assertThatThrownBy(() -> Actors.as(officer, () -> archive.restore(a0.id(), "x"))).isInstanceOf(Errors.Conflict.class);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM coa.audit_notice WHERE notice_no = :n").param("n", no[0]).query(Integer.class).single())
                .as("the source record is never deleted").isEqualTo(1);
        assertThat(Actors.as(auditor, () -> archive.verify(batch.id())).intact()).as("the batch checksum still holds").isTrue();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM ntf.notification WHERE recipient_user_id = :u AND channel = 'IN_APP' AND subject LIKE :s").param("u", auditor)
                .param("s", "%" + done.request().requestNo() + "%").query(Integer.class).single()).as("the COA auditor is told").isEqualTo(1);
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM ops.disposal_item WHERE archive_record_id = (SELECT id FROM ops.archive_record WHERE public_id = :id)")
                .param("id", a0.id()).update()).hasMessageContaining("tombstone");
        Actors.as(approver, () -> retention.release(hold.id(), "Case closed (synthetic)"));

        // the certificate of disposal, in three copies (NAP, COA, records officer)
        var maker = fx.user("Config Maker");
        fx.activeGrant(maker, "CONFIG_MAKER");
        var checker = fx.user("Config Approver");
        fx.activeGrant(checker, "CONFIG_APPROVER");
        new DocumentFixtures(ctx).approved(maker, checker, "RECORDS_DISPOSAL_CERTIFICATE", "Certificate of disposal (test)",
                Files.readString(DocumentFixtures.SAMPLES.resolve("RECORDS_DISPOSAL_CERTIFICATE.html")), "test");
        var html = Actors.as(auditor, () -> DocumentPrinting.print(ctx, "RECORDS_DISPOSAL_CERTIFICATE", done.request().id().toString(), Map.of()));
        assertThat(html).contains("CERTIFICATE OF DISPOSAL OF RECORDS").contains(nap).contains(no[0]).contains(a0.checksum())
                .contains("National Archives of the Philippines copy").contains("Commission on Audit copy").contains("Records officer copy");
    }

    private static RetentionSchedules.Proposal rule(int years, int active, LocalDate from) {
        return new RetentionSchedules.Proposal("COA_NOTICES", "Notices of suspension, disallowance and charge (synthetic)", "GRDS item (synthetic)", years, false,
                active, true, "NAP GRDS 2023 (synthetic)", "after the notice is settled", from, "Test schedule (synthetic)");
    }

    private void notice(String no, LocalDate date, String status, LocalDate closed, String ref, long by) {
        jdbc.sql("""
                INSERT INTO coa.audit_notice (public_id, notice_type, notice_no, notice_date, received_on, transaction_ref, amount, reason, status, settled_amount,
                    closing_reference, closed_on, created_by, created_at, row_version)
                VALUES (NEWID(), 'SUSPENSION', :no, :d, :d, :ref, 1000.00, N'Synthetic notice', :s, :settled, :closing, :closed, :by, SYSUTCDATETIME(), 0)""")
                .param("no", no).param("d", date).param("ref", ref).param("s", status).param("settled", closed == null ? BigDecimal.ZERO : new BigDecimal("1000.00"))
                .param("closing", closed == null ? null : "NSSDC " + no).param("closed", closed).param("by", by).update();
    }

    private static RecordsArchive.ArchivedRow byNumber(List<RecordsArchive.ArchivedRow> rows, String number) {
        return rows.stream().filter(r -> number.equals(r.number())).findFirst().orElseThrow();
    }
}
