package ph.gov.pcso.fas.accountspayable.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.documents.SupportingDocumentsApi;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.OfficeFilter;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Transmittal slips (TOR 13.15): a numbered record (TS-yyyy-nnnnn) of the vouchers one office sends another, as
 * government offices keep them: the slip's number and date, from and to which office, the purpose, each voucher with its
 * payee, particulars, amount and the number of documents attached, the total, who transmitted it, and who received it
 * and when. Printed through its approved template (document type TRANSMITTAL_SLIP), which PCSO may replace.
 */
@Service
class TransmittalService {

    record ItemInput(UUID dvId, Integer attachments, String remarks) {
    }

    record TransmittalInput(LocalDate slipDate, String fromOffice, String toOffice, String purpose, String remarks, List<ItemInput> items) {
    }

    record Item(int no, UUID dvId, String dvNo, LocalDate dvDate, String fundCode, String payee, String particulars, BigDecimal amount, int attachments,
            String remarks) {
    }

    record Transmittal(UUID id, String transmittalNo, LocalDate slipDate, String fromOffice, String toOffice, String purpose, String remarks, String status,
            String preparedBy, java.time.Instant preparedAt, String receivedBy, java.time.Instant receivedAt, List<Item> items, int count, int attachments,
            BigDecimal total) {
    }

    private final JdbcClient jdbc;
    private final SupportingDocumentsApi supporting;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    TransmittalService(JdbcClient jdbc, SupportingDocumentsApi supporting, AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit) {
        this.jdbc = jdbc;
        this.supporting = supporting;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    /** The slip a reference names, if it is a recorded transmittal slip's ID. */
    java.util.Optional<UUID> find(String ref) {
        UUID id;
        try {
            id = UUID.fromString(ref);
        } catch (IllegalArgumentException e) {
            return java.util.Optional.empty();
        }
        return jdbc.sql("SELECT public_id FROM ap.transmittal WHERE public_id = :id").param("id", id).query(UUID.class).optional();
    }

    /** How many supporting documents go with the voucher: its own and those of the request it was prepared from. */
    @Transactional(readOnly = true)
    public int documentsOf(UUID dvId) {
        access.requireAny(VoucherService.READ);
        var at = jdbc.sql("SELECT id, org_unit_id, fund_code FROM ap.disbursement_voucher WHERE public_id = :id").param("id", dvId)
                .query((rs, i) -> new Object[] {rs.getLong(1), rs.getLong(2), rs.getString(3)}).optional()
                .orElseThrow(() -> new Errors.NotFound("Voucher"));
        access.requireRecord(VoucherService.READ, (Long) at[1], (String) at[2], "Voucher");
        var dv = (Long) at[0];
        var n = supporting.count(VoucherSupportingDocuments.OWNER, dvId.toString());
        for (var r : jdbc.sql("SELECT id, public_id FROM ap.payment_request WHERE dv_id = :dv").param("dv", dv)
                .query((rs, i) -> new Object[] {rs.getLong(1), rs.getString(2)}).list()) {
            n += supporting.count(RequestDocuments.OWNER, (String) r[1]);
            n += jdbc.sql("SELECT COUNT(*) FROM ap.payment_request_attachment WHERE request_id = :r").param("r", r[0]).query(Integer.class).single();
        }
        return n;
    }

    @Transactional
    public Transmittal create(TransmittalInput in) {
        access.requireAny(VoucherService.CREATE); // and each voucher's office below (Inc 165)
        if (in == null || in.items() == null || in.items().isEmpty() || in.items().size() > 200) {
            throw new Errors.RuleViolation("INVALID_SELECTION", "Choose 1 to 200 vouchers to transmit");
        }
        var from = text(in.fromOffice(), 200, "the sending office");
        var to = text(in.toOffice(), 200, "the receiving office");
        var purpose = text(in.purpose(), 500, "the purpose (e.g. for payment)");
        var remarks = in.remarks() == null || in.remarks().isBlank() ? null : in.remarks().trim();
        if (remarks != null && remarks.length() > 1000) {
            throw new Errors.RuleViolation("TOO_LONG", "The remarks are up to 1,000 characters");
        }
        var date = in.slipDate() == null ? clock.today() : in.slipDate();
        if (date.isAfter(clock.today())) {
            throw new Errors.RuleViolation("FUTURE_DATE", "A transmittal slip is not dated in the future");
        }
        var seen = new HashSet<UUID>();
        var resolved = new ArrayList<Object[]>();
        for (var it : in.items()) {
            if (it.dvId() == null || !seen.add(it.dvId())) {
                throw new Errors.RuleViolation("INVALID_SELECTION", "Each voucher is listed once");
            }
            var dv = jdbc.sql("SELECT id, dv_no, status, org_unit_id, fund_code FROM ap.disbursement_voucher WHERE public_id = :id").param("id", it.dvId())
                    .query((rs, n) -> new Object[] {rs.getLong(1), rs.getString(2), rs.getString(3), rs.getLong(4), rs.getString(5)}).optional()
                    .orElseThrow(() -> new Errors.NotFound("Voucher"));
            access.requireRecord(VoucherService.CREATE, (Long) dv[3], (String) dv[4], "Voucher");
            if (dv[1] == null || "CANCELLED".equals(dv[2]) || "REJECTED".equals(dv[2])) {
                throw new Errors.RuleViolation("DV_NOT_TRANSMITTABLE", "Only numbered vouchers that are not cancelled or rejected are transmitted"
                        + (dv[1] == null ? "" : " (" + dv[1] + " is " + ((String) dv[2]).toLowerCase() + ")"));
            }
            var count = it.attachments() == null ? documentsOf(it.dvId()) : it.attachments();
            if (count < 0 || count > 9999) {
                throw new Errors.RuleViolation("INVALID_ATTACHMENTS", "The number of attachments is from 0 to 9,999");
            }
            var note = it.remarks() == null || it.remarks().isBlank() ? null : it.remarks().trim();
            if (note != null && note.length() > 500) {
                throw new Errors.RuleViolation("TOO_LONG", "A voucher's remark is up to 500 characters");
            }
            resolved.add(new Object[] {dv[0], count, note});
        }
        var year = date.getYear();
        var prefix = "TS-" + year + "-";
        var last = jdbc.sql("SELECT MAX(transmittal_no) FROM ap.transmittal WITH (UPDLOCK, HOLDLOCK) WHERE transmittal_no LIKE :p")
                .param("p", prefix + "%").query(String.class).optional().orElse(null);
        var next = last == null ? 1 : Integer.parseInt(last.substring(prefix.length())) + 1;
        var number = prefix + String.format("%05d", next);
        var id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO ap.transmittal (public_id, transmittal_no, slip_date, from_office, to_office, purpose, remarks, status, prepared_by, prepared_at,
                    row_version)
                VALUES (:id, :no, :d, :from, :to, :purpose, :remarks, 'TRANSMITTED', :by, :at, 0)""").param("id", id).param("no", number)
                .param("d", date).param("from", from).param("to", to).param("purpose", purpose).param("remarks", remarks)
                .param("by", currentUser.requireId()).param("at", LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC)).update();
        var tid = jdbc.sql("SELECT id FROM ap.transmittal WHERE public_id = :id").param("id", id).query(Long.class).single();
        var line = 0;
        for (var r : resolved) {
            jdbc.sql("INSERT INTO ap.transmittal_item (transmittal_id, line_no, dv_id, attachments, remarks) VALUES (:t, :n, :dv, :a, :r)")
                    .param("t", tid).param("n", ++line).param("dv", r[0]).param("a", r[1]).param("r", r[2]).update();
        }
        audit.record(AuditEntry.of(VoucherService.MODULE, "transmittal", "TRANSMITTAL_SENT").object("Transmittal", number)
                .after(Map.of("to", to, "purpose", purpose, "vouchers", resolved.size())).build());
        return get(id);
    }

    /** The receiving office's acknowledgment: who received the slip and when. */
    @Transactional
    public Transmittal receive(UUID id, String receivedBy, java.time.Instant receivedAt) {
        var t = get(id); // 404 for another office's slip
        if (!t.status().equals("TRANSMITTED")) {
            throw new Errors.Conflict("ALREADY_RECEIVED", "Transmittal " + t.transmittalNo() + " was already received");
        }
        var name = text(receivedBy, 200, "who received it");
        var at = receivedAt == null ? java.time.Instant.from(clock.now()) : receivedAt;
        if (at.atZone(BusinessClock.BUSINESS_ZONE).toLocalDate().isBefore(t.slipDate()) || at.isAfter(java.time.Instant.from(clock.now()).plusSeconds(300))) {
            throw new Errors.RuleViolation("INVALID_RECEIVED_AT", "It is received on or after the slip's date and not in the future");
        }
        jdbc.sql("""
                UPDATE ap.transmittal SET status = 'RECEIVED', received_by_name = :n, received_at = :at, receipt_recorded_by = :by, row_version = row_version + 1
                WHERE public_id = :id AND status = 'TRANSMITTED'""").param("n", name).param("at", LocalDateTime.ofInstant(at, ZoneOffset.UTC)).param("by", currentUser.requireId())
                .param("id", id).update();
        audit.record(AuditEntry.of(VoucherService.MODULE, "transmittal", "TRANSMITTAL_RECEIVED").object("Transmittal", t.transmittalNo())
                .after(Map.of("receivedBy", name, "receivedAt", at.toString())).build());
        return get(id);
    }

    private static final String HEAD = """
            SELECT t.id, t.public_id, t.transmittal_no, t.slip_date, t.from_office, t.to_office, t.purpose, t.remarks, t.status, u.display_name, t.prepared_at,
                   t.received_by_name, t.received_at
            FROM ap.transmittal t LEFT JOIN iam.fas_user u ON u.id = t.prepared_by
            """;

    /**
     * A slip has no office of its own: it is visible when every voucher on it is in the user's scope (Inc 165), so a
     * branch never sees another office's vouchers through a slip.
     */
    private static String allVouchersIn(OfficeFilter f) {
        return " NOT EXISTS (SELECT 1 FROM ap.transmittal_item si JOIN ap.disbursement_voucher sd ON sd.id = si.dv_id WHERE si.transmittal_id = t.id"
                + " AND NOT " + f.sql() + ")";
    }

    @Transactional(readOnly = true)
    public Transmittal get(UUID id) {
        var visible = access.requireAny(VoucherService.READ);
        var f = OfficeFilter.of(visible, "sd.org_unit_id", "sd.fund_code", "sc");
        var head = jdbc.sql(HEAD + " WHERE t.public_id = :id").param("id", id).query(TransmittalService::head).optional()
                .orElseThrow(() -> new Errors.NotFound("Transmittal slip"));
        if (!visible.everything() && jdbc.sql("SELECT COUNT(*) FROM ap.transmittal t WHERE t.id = :t AND" + allVouchersIn(f)).params(f.params())
                .param("t", head.tid()).query(Integer.class).single() == 0) {
            throw access.outOfScope(VoucherService.READ, "Transmittal slip");
        }
        return withItems(head);
    }

    @Transactional(readOnly = true)
    public List<Transmittal> list(LocalDate from, LocalDate to) {
        var visible = access.requireAny(VoucherService.READ);
        var of = OfficeFilter.of(visible, "sd.org_unit_id", "sd.fund_code", "sc");
        var t = to == null ? clock.today() : to;
        var f = from == null ? t.minusMonths(3) : from;
        return jdbc.sql(HEAD + " WHERE t.slip_date BETWEEN :f AND :t AND" + allVouchersIn(of) + " ORDER BY t.slip_date DESC, t.transmittal_no DESC")
                .params(of.params()).param("f", f).param("t", t)
                .query(TransmittalService::head).list().stream().map(this::withItems).toList();
    }

    private record Head(long tid, Transmittal t) {
    }

    private static Head head(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        return new Head(rs.getLong(1), new Transmittal(UUID.fromString(rs.getString(2)), rs.getString(3), rs.getObject(4, LocalDate.class), rs.getString(5),
                rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(9), rs.getString(10), utc(rs.getObject(11, LocalDateTime.class)), rs.getString(12),
                utc(rs.getObject(13, LocalDateTime.class)), List.of(), 0, 0, BigDecimal.ZERO));
    }

    private Transmittal withItems(Head h) {
        var tid = h.tid();
        var t = h.t();
        var items = jdbc.sql("""
                SELECT i.line_no, d.public_id, d.dv_no, d.dv_date, d.fund_code, d.payee_name, d.particulars, d.net_amount, i.attachments, i.remarks
                FROM ap.transmittal_item i JOIN ap.disbursement_voucher d ON d.id = i.dv_id WHERE i.transmittal_id = :t ORDER BY i.line_no""")
                .param("t", tid).query((r, k) -> new Item(r.getInt(1), UUID.fromString(r.getString(2)), r.getString(3), r.getObject(4, LocalDate.class),
                        r.getString(5), r.getString(6), r.getString(7), PaymentProcessing.money(r.getBigDecimal(8)), r.getInt(9), r.getString(10)))
                .list();
        return new Transmittal(t.id(), t.transmittalNo(), t.slipDate(), t.fromOffice(), t.toOffice(), t.purpose(), t.remarks(), t.status(), t.preparedBy(),
                t.preparedAt(), t.receivedBy(), t.receivedAt(), items, items.size(), items.stream().mapToInt(Item::attachments).sum(),
                PaymentProcessing.sum(items, Item::amount));
    }

    private static java.time.Instant utc(LocalDateTime t) {
        return t == null ? null : t.toInstant(ZoneOffset.UTC);
    }

    private static String text(String s, int max, String what) {
        if (s == null || s.isBlank() || s.trim().length() > max) {
            throw new Errors.RuleViolation("REQUIRED", "Give " + what + " (up to " + max + " characters)");
        }
        return s.trim();
    }
}
