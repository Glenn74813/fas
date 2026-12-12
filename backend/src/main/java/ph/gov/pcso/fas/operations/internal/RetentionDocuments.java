package ph.gov.pcso.fas.operations.internal;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.documents.ReportDocuments;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The printed records of records retention (TOR 1.13; NAP GRDS): the certificate of disposal, printed in three copies,
 * for the National Archives, COA's auditor and the records officer; the retention schedule as approved; and the list of
 * records an archive batch holds, with their checksums.
 */
@Component
class RetentionDocuments extends ReportDocuments {

    static final List<String> COPIES = List.of("National Archives of the Philippines copy", "Commission on Audit copy", "Records officer copy");

    private final RetentionService retention;
    private final RecordsDisposal disposal;
    private final RecordsArchive archive;
    private final BusinessClock clock;

    RetentionDocuments(RetentionService retention, RecordsDisposal disposal, RecordsArchive archive, BusinessClock clock) {
        this.retention = retention;
        this.disposal = disposal;
        this.archive = archive;
        this.clock = clock;
    }

    @Override
    protected LocalDate today() {
        return clock.today();
    }

    @Override
    protected List<Report> reports() {
        return List.of(
                new Report("RECORDS_DISPOSAL_CERTIFICATE", "Certificate of disposal of records", "an approved disposal request's ID",
                        List.of("requestNo", "familyName", "seriesTitle", "grdsItem", "retention", "legalBasis", "napAuthorityNo", "napAuthorityDate", "method",
                                "records", "totalAmount", "reason", "requestedBy", "requestedOn", "decidedBy", "decidedOn", "disposedOn",
                                "rows[no, number, date, party, amount, checksum]", "copies[copy]", "copyLabel", "printedBy", "printedAt"),
                        this::certificate),
                new Report("RECORDS_RETENTION_SCHEDULE", "Records retention schedule", "an as-of date (e.g. 2026-12-10)",
                        List.of("asOf", "count", "rows[name, module, series, grdsItem, retention, activeYears, trigger, legalBasis, effectiveFrom, records, archived, disposed, holds]",
                                "copyLabel", "printedBy", "printedAt"),
                        this::schedule),
                new Report("RECORDS_ARCHIVE_BATCH", "Records archive transfer list", "an archive batch's ID",
                        List.of("batchNo", "familyName", "cutoff", "records", "checksum", "intact", "createdBy", "createdOn",
                                "rows[no, number, date, party, amount, checksum, status]", "copyLabel", "printedBy", "printedAt"),
                        this::batch));
    }

    private Map<String, Object> certificate(Request r) {
        var d = disposal.detail(r.id("Disposal request"));
        var q = d.request();
        if (!"APPROVED".equals(q.status())) {
            throw new Errors.RuleViolation("NOT_APPROVED", "The certificate of disposal is printed once the request is approved");
        }
        var family = retention.schedule().families().stream().filter(f -> f.family().equals(q.family())).findFirst().orElseThrow();
        var rule = family.rule();
        var rows = new ArrayList<Map<String, Object>>();
        int n = 1;
        for (var i : d.items()) {
            rows.add(row("no", n++, "number", text(i.number()), "date", i.date() == null ? "" : date(i.date()), "party", text(i.party()),
                    "amount", i.amount() == null ? "" : amount(i.amount()), "checksum", i.checksum()));
        }
        var zone = ZoneId.of("Asia/Manila");
        var m = new HashMap<String, Object>();
        m.put("requestNo", q.requestNo());
        m.put("familyName", q.familyName());
        m.put("seriesTitle", rule.seriesTitle() == null ? q.familyName() : rule.seriesTitle());
        m.put("grdsItem", rule.grdsItem() == null ? "General retention period" : rule.grdsItem());
        m.put("retention", rule.permanent() ? "Permanent" : rule.retentionYears() + " years, " + rule.trigger());
        m.put("legalBasis", rule.legalBasis());
        m.put("napAuthorityNo", q.napAuthorityNo());
        m.put("napAuthorityDate", date(q.napAuthorityDate()));
        m.put("method", RecordsDisposal.words(q.method()));
        m.put("records", String.valueOf(q.records()));
        m.put("totalAmount", q.totalAmount() == null ? "" : amount(q.totalAmount()));
        m.put("reason", q.reason());
        m.put("requestedBy", q.requestedBy());
        m.put("requestedOn", date(LocalDate.ofInstant(q.requestedAt(), zone)));
        m.put("decidedBy", text(q.decidedBy()));
        m.put("decidedOn", q.decidedAt() == null ? "" : date(LocalDate.ofInstant(q.decidedAt(), zone)));
        m.put("disposedOn", q.decidedAt() == null ? "" : date(LocalDate.ofInstant(q.decidedAt(), zone)));
        m.put("rows", rows);
        m.put("copies", COPIES.stream().map(c -> (Map<String, Object>) row("copy", c)).toList());
        return m;
    }

    private Map<String, Object> schedule(Request r) {
        var s = retention.schedule();
        var rows = new ArrayList<Map<String, Object>>();
        for (var f : s.families()) {
            var rule = f.rule();
            rows.add(row("name", f.name(), "module", f.module(), "series", rule.seriesTitle() == null ? "(general period)" : rule.seriesTitle(),
                    "grdsItem", text(rule.grdsItem()), "retention", rule.permanent() ? "Permanent" : rule.retentionYears() + " years",
                    "activeYears", String.valueOf(rule.activeYears()), "trigger", rule.trigger(), "legalBasis", rule.legalBasis(),
                    "effectiveFrom", rule.effectiveFrom() == null ? "" : date(rule.effectiveFrom()), "records", String.valueOf(f.records()),
                    "archived", String.valueOf(f.archived()), "disposed", String.valueOf(f.disposed()), "holds", String.valueOf(f.holds())));
        }
        var m = new HashMap<String, Object>();
        m.put("asOf", date(r.asOf()));
        m.put("count", String.valueOf(rows.size()));
        m.put("rows", rows);
        return m;
    }

    private Map<String, Object> batch(Request r) {
        var id = r.id("Archive batch");
        var b = archive.batches().stream().filter(x -> x.id().equals(id)).findFirst().orElseThrow(() -> new Errors.NotFound("Archive batch"));
        var check = archive.verify(id);
        var rows = new ArrayList<Map<String, Object>>();
        int n = 1;
        for (var a : archive.inBatch(id)) {
            rows.add(row("no", n++, "number", text(a.number()), "date", a.date() == null ? "" : date(a.date()), "party", text(a.party()),
                    "amount", a.amount() == null ? "" : amount(a.amount()), "checksum", a.checksum(), "status", words(a.status())));
        }
        var m = new HashMap<String, Object>();
        m.put("batchNo", b.batchNo());
        m.put("familyName", b.familyName());
        m.put("cutoff", date(b.cutoff()));
        m.put("records", String.valueOf(b.records()));
        m.put("checksum", b.checksum());
        m.put("intact", check.intact() ? "Every copy matches its checksum, and the batch checksum matches" : "ALTERED: " + String.join(", ", check.altered()));
        m.put("createdBy", b.createdBy());
        m.put("createdOn", date(LocalDate.ofInstant(b.createdAt(), ZoneId.of("Asia/Manila"))));
        m.put("rows", rows);
        return m;
    }
}
