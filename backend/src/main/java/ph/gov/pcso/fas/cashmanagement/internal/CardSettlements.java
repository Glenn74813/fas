package ph.gov.pcso.fas.cashmanagement.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Card payments taken at the counter and their settlement by the acquiring bank (CL-021 demo). A card payment posts to
 * the card clearing account (posting rule COLLECTION / CARD_CLEARING) when the receipt is issued; when the bank credits
 * a PCSO account with a batch of card payments, less its merchant discount fee, the treasury records the settlement:
 * Dr the bank account (net), Dr bank charges (COLLECTION / CARD_FEES, the fee), Cr card clearing (gross). Each card
 * payment is settled once, into an active peso account of its own fund; a settlement is kept as recorded.
 */
@Service
class CardSettlements {

    private final JdbcClient jdbc;
    private final BankAccountRepository banks;
    private final PostingApi posting;
    private final AccountDetermination rules;
    private final OrgDirectory org;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    CardSettlements(JdbcClient jdbc, BankAccountRepository banks, PostingApi posting, AccountDetermination rules, OrgDirectory org, AccessGuard access,
            CurrentUser currentUser, BusinessClock clock, AuditTrail audit) {
        this.jdbc = jdbc;
        this.banks = banks;
        this.posting = posting;
        this.rules = rules;
        this.org = org;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    /** A card payment on a receipt: brand and last four digits only; {@code settlementRef} once the bank settled it. */
    record CardPayment(UUID receiptId, String receiptNo, LocalDate receiptDate, String fundCode, String payorName, String receiptStatus, String cardBrand,
            String cardLast4, String terminalId, String approvalCode, BigDecimal amount, String settlementRef, LocalDate settledOn, String bankAccountCode) {
    }

    record SettleInput(UUID bankAccountId, LocalDate settlementDate, String acquirerRef, BigDecimal fee, List<UUID> receiptIds) {
    }

    record SettlementView(UUID id, String acquirerRef, LocalDate settlementDate, String bankAccountCode, String bankName, String fundCode,
            BigDecimal grossAmount, BigDecimal feeAmount, BigDecimal netAmount, int payments, String journalNo, String recordedBy) {
    }

    /**
     * Card payments on receipts dated in the period (all funds, or one); {@code unsettledOnly}: only those the bank has
     * not settled, on receipts not cancelled.
     */
    @Transactional(readOnly = true)
    public List<CardPayment> payments(LocalDate from, LocalDate to, String fund, boolean unsettledOnly) {
        var visible = access.requireAny(CollectionService.REPORT);
        var office = ph.gov.pcso.fas.shared.security.OfficeFilter.of(visible, "r.org_unit_id", "r.fund_code", "cpv");
        var f = from == null ? clock.today().minusDays(30) : from;
        var t = to == null ? clock.today() : to;
        if (t.isBefore(f)) {
            throw new Errors.RuleViolation("INVALID_RANGE", "The from date is after the to date");
        }
        return jdbc.sql("""
                SELECT r.public_id, r.receipt_no, r.receipt_date, r.fund_code, r.payor_name, r.status, p.card_brand, p.card_last4, p.terminal_id,
                  p.approval_code, p.amount, s.acquirer_ref, s.settlement_date, b.code
                FROM cash.receipt_payment p JOIN cash.receipt r ON r.id = p.receipt_id
                  LEFT JOIN cash.card_settlement s ON s.id = p.card_settlement_id LEFT JOIN cash.bank_account b ON b.id = s.bank_account_id
                WHERE p.method = 'CARD' AND r.receipt_date BETWEEN :f AND :t AND (:fund IS NULL OR r.fund_code = :fund)
                  AND (:open = 0 OR (p.card_settlement_id IS NULL AND r.status = 'ISSUED')) AND\s""" + office.sql() + """
                ORDER BY r.receipt_date, r.receipt_no, p.id""").params(office.params()).param("f", f).param("t", t)
                .param("fund", fund == null || fund.isBlank() ? null : fund.trim().toUpperCase(), Types.NVARCHAR).param("open", unsettledOnly ? 1 : 0)
                .query((rs, n) -> new CardPayment(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, LocalDate.class), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(9), rs.getString(10), rs.getBigDecimal(11),
                        rs.getString(12), rs.getObject(13, LocalDate.class), rs.getString(14))).list();
    }

    /** Settlements recorded for the period, latest first. */
    @Transactional(readOnly = true)
    public List<SettlementView> settlements(LocalDate from, LocalDate to) {
        var visible = access.requireAny(CollectionService.REPORT);
        var office = ph.gov.pcso.fas.shared.security.OfficeFilter.of(visible, "b.org_unit_id", "b.fund_code", "csv");
        var f = from == null ? clock.today().minusDays(30) : from;
        var t = to == null ? clock.today() : to;
        var rows = jdbc.sql("""
                SELECT s.public_id, s.acquirer_ref, s.settlement_date, b.code, b.bank_name, s.fund_code, s.gross_amount, s.fee_amount, s.net_amount,
                  (SELECT COUNT(*) FROM cash.receipt_payment p WHERE p.card_settlement_id = s.id), s.journal_id, u.display_name
                FROM cash.card_settlement s JOIN cash.bank_account b ON b.id = s.bank_account_id JOIN iam.fas_user u ON u.id = s.created_by
                WHERE s.settlement_date BETWEEN :f AND :t AND\s""" + office.sql() + " ORDER BY s.settlement_date DESC, s.id DESC").params(office.params()).param("f", f).param("t", t)
                .query((rs, n) -> new Object[] {rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, LocalDate.class), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getBigDecimal(7), rs.getBigDecimal(8), rs.getBigDecimal(9), rs.getInt(10),
                        rs.getObject(11, UUID.class), rs.getString(12)}).list();
        var posted = posting.posted(rows.stream().map(r -> (UUID) r[10]).toList());
        return rows.stream().map(r -> new SettlementView((UUID) r[0], (String) r[1], (LocalDate) r[2], (String) r[3], (String) r[4], (String) r[5],
                (BigDecimal) r[6], (BigDecimal) r[7], (BigDecimal) r[8], (int) r[9],
                posted.get((UUID) r[10]) == null ? null : posted.get((UUID) r[10]).journalNo(), (String) r[11])).toList();
    }

    /** The acquiring bank's reference of a settlement, for showing on a receipt's card payment. */
    String reference(long settlementId) {
        return jdbc.sql("SELECT acquirer_ref FROM cash.card_settlement WHERE id = :id").param("id", settlementId).query(String.class).optional().orElse(null);
    }

    /** Records the bank's settlement of the unsettled card payments on the receipts given, and posts it. */
    @Transactional
    public SettlementView settle(SettleInput in) {
        access.requireAny(CollectionService.DEPOSIT);
        if (in == null || in.bankAccountId() == null || in.receiptIds() == null || in.receiptIds().isEmpty()) {
            throw new Errors.RuleViolation("REQUIRED", "Choose the account the bank credited and the receipts it settled");
        }
        var bank = banks.findByPublicId(in.bankAccountId()).orElseThrow(() -> new Errors.NotFound("Bank account"));
        access.requireRecord(CollectionService.DEPOSIT, bank.getOrgUnitId(), bank.getFundCode(), "Bank account");
        if (!bank.active() || !"PHP".equals(bank.getCurrencyCode())) {
            throw new Errors.RuleViolation("BANK_ACCOUNT", "Card payments settle into an active peso account; " + bank.getCode() + " is not one");
        }
        var ref = in.acquirerRef() == null ? "" : in.acquirerRef().trim().toUpperCase();
        if (ref.isEmpty() || ref.length() > 60) {
            throw new Errors.RuleViolation("REFERENCE_REQUIRED", "Give the acquiring bank's settlement reference (up to 60 characters)");
        }
        var date = in.settlementDate() == null ? clock.today() : in.settlementDate();
        if (date.isAfter(clock.today())) {
            throw new Errors.RuleViolation("FUTURE_DATE", "A settlement cannot be dated in the future");
        }
        var fee = in.fee() == null ? BigDecimal.ZERO : in.fee();
        if (fee.signum() < 0 || fee.stripTrailingZeros().scale() > 2) {
            throw new Errors.RuleViolation("INVALID_FEE", "The bank's fee is zero or a positive amount in centavos");
        }
        if (jdbc.sql("SELECT COUNT(*) FROM cash.card_settlement WHERE bank_account_id = :b AND acquirer_ref = :r").param("b", bank.getId()).param("r", ref)
                .query(Integer.class).single() > 0) {
            throw new Errors.Conflict("SETTLEMENT_EXISTS", "Settlement " + ref + " to " + bank.getCode() + " is already recorded");
        }
        var ids = new ArrayList<Long>();
        var receipts = new ArrayList<String>();
        var gross = BigDecimal.ZERO;
        for (var rid : new LinkedHashSet<>(in.receiptIds())) {
            var rows = jdbc.sql("""
                    SELECT p.id, p.amount, r.receipt_no, r.fund_code, r.status, r.receipt_date, p.card_settlement_id, r.org_unit_id
                    FROM cash.receipt r WITH (UPDLOCK, ROWLOCK) JOIN cash.receipt_payment p WITH (UPDLOCK, ROWLOCK) ON p.receipt_id = r.id
                    WHERE r.public_id = :p AND p.method = 'CARD'""").param("p", rid)
                    .query((rs, n) -> new Object[] {rs.getLong(1), rs.getBigDecimal(2), rs.getString(3), rs.getString(4), rs.getString(5),
                            rs.getObject(6, LocalDate.class), rs.getObject(7), rs.getLong(8)}).list();
            if (rows.isEmpty()) {
                throw new Errors.RuleViolation("NO_CARD_PAYMENT", "A receipt chosen has no card payment");
            }
            access.requireRecord(CollectionService.DEPOSIT, (Long) rows.get(0)[7], (String) rows.get(0)[3], "Receipt");
            for (var r : rows) {
                var no = (String) r[2];
                if (!"ISSUED".equals(r[4])) {
                    throw new Errors.RuleViolation("RECEIPT_STATUS", "Receipt " + no + " is " + r[4] + "; only card payments of issued receipts settle");
                }
                if (r[6] != null) {
                    throw new Errors.Conflict("ALREADY_SETTLED", "The card payment on receipt " + no + " is already settled");
                }
                if (!bank.getFundCode().equals(r[3])) {
                    throw new Errors.RuleViolation("FUND_MISMATCH", "Receipt " + no + " is " + r[3] + " money; account " + bank.getCode() + " is for "
                            + bank.getFundCode());
                }
                if (((LocalDate) r[5]).isAfter(date)) {
                    throw new Errors.RuleViolation("SETTLED_BEFORE_RECEIPT", "Receipt " + no + " is dated after the settlement");
                }
                ids.add((Long) r[0]);
                gross = gross.add((BigDecimal) r[1]);
                if (!receipts.contains(no)) {
                    receipts.add(no);
                }
            }
        }
        if (fee.compareTo(gross) >= 0) {
            throw new Errors.RuleViolation("INVALID_FEE", "The bank's fee must be less than the card payments settled (" + gross.toPlainString() + ")");
        }
        var net = gross.subtract(fee);
        var fund = bank.getFundCode();
        var unit = org.unit(bank.getOrgUnitId()).orElseThrow();
        var id = UUID.randomUUID();
        var text = "Card settlement " + ref + " to " + bank.getCode();
        var lines = new ArrayList<PostingApi.Line>();
        lines.add(new PostingApi.Line(bank.getGlAccountCode(), fund, unit.publicId(), net, null, text, null, null));
        if (fee.signum() > 0) {
            lines.add(new PostingApi.Line(rules.account(CollectionService.EVENT, CollectionService.CARD_FEES, fund, null, date), fund, unit.publicId(), fee, null,
                    "Merchant discount fee, " + text, null, null));
        }
        lines.add(new PostingApi.Line(rules.account(CollectionService.EVENT, CollectionService.CARD_CLEARING, fund, null, date), fund, unit.publicId(), null,
                gross, text + " (" + String.join(", ", receipts) + ")", null, null));
        var posted = posting.post(new PostingApi.PostingRequest(CollectionService.MODULE, "CARD_SETTLEMENT", ref, "SETTLED", "card-settlement:" + id, date, date,
                false, text, lines));
        jdbc.sql("""
                INSERT INTO cash.card_settlement (public_id, bank_account_id, fund_code, settlement_date, acquirer_ref, gross_amount, fee_amount, net_amount,
                  journal_id, created_by, created_at, row_version)
                VALUES (:id, :b, :fund, :d, :ref, :gross, :fee, :net, :j, :by, :at, 0)""").param("id", id.toString()).param("b", bank.getId())
                .param("fund", fund).param("d", date).param("ref", ref).param("gross", dec(gross)).param("fee", dec(fee)).param("net", dec(net))
                .param("j", posted.journalId().toString()).param("by", currentUser.requireId())
                .param("at", LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC)).update();
        var sid = jdbc.sql("SELECT id FROM cash.card_settlement WHERE public_id = :id").param("id", id.toString()).query(Long.class).single();
        jdbc.sql("UPDATE cash.receipt_payment SET card_settlement_id = :s WHERE id IN (:ids) AND card_settlement_id IS NULL").param("s", sid).param("ids", ids)
                .update();
        audit.record(AuditEntry.of(CollectionService.MODULE, "collections", "CARD_SETTLEMENT_RECORDED").object("CardSettlement", ref)
                .after(Map.of("bank", bank.getCode(), "gross", gross.toPlainString(), "fee", fee.toPlainString(), "net", net.toPlainString(),
                        "receipts", String.join(", ", receipts))).build());
        return settlements(date, date).stream().filter(s -> s.id().equals(id)).findFirst().orElseThrow();
    }

    private static SqlParameterValue dec(BigDecimal v) {
        return new SqlParameterValue(Types.DECIMAL, 4, v.setScale(4, RoundingMode.HALF_UP));
    }
}
