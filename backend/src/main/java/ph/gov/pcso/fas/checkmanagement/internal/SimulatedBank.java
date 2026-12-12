package ph.gov.pcso.fas.checkmanagement.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.cashmanagement.BankAccountDirectory;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.integration.LocalChannel;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * A BANK SIMULATOR for tests and the demo (TOR 15.14, 15.15), standing in for a bank's positive pay API the way the
 * simulated gateway stands in for the payment gateway. It exists only with {@code fas.integrations.allow-simulators}
 * (local portal and tests; never production). A bank interface profile with API delivery on channel
 * {@value #CHANNEL} sends its positive pay files here through the outbox relay. The simulated bank reads each file with
 * the profile's layout and answers like a bank: it acknowledges it (reference SIMBANK-...) or rejects it when it does
 * not follow the layout; then it pays the checks reported. A check presented that does not match what was reported
 * (amount altered, a number never reported, a voided check) comes back as a positive pay exception for the treasurer.
 * It writes the account's statement in the profile's statement layout, to be loaded through the statement upload.
 */
@Component
@ConditionalOnProperty(name = "fas.integrations.allow-simulators", havingValue = "true")
class SimulatedBank implements LocalChannel {

    static final String CHANNEL = "SIMULATED-BANK";
    private static final Logger LOG = LoggerFactory.getLogger(SimulatedBank.class);

    private final JdbcClient jdbc;
    private final PositivePay positivePay;
    private final BankInterfaces interfaces;
    private final BankAccountDirectory banks;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final ObjectMapper json;

    SimulatedBank(JdbcClient jdbc, PositivePay positivePay, BankInterfaces interfaces, BankAccountDirectory banks, AccessGuard access, CurrentUser currentUser,
            BusinessClock clock, ObjectMapper json) {
        this.jdbc = jdbc;
        this.positivePay = positivePay;
        this.interfaces = interfaces;
        this.banks = banks;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.json = json;
    }

    @Override
    public String channel() {
        return CHANNEL;
    }

    private record SentFile(long id, UUID publicId, String fileNo, long bankAccountId, long interfaceId, String status, Long sentBy) {
    }

    /** A positive pay file arrives: read with the profile's layout, acknowledged or rejected, its checks paid. */
    @Override
    public Answer receive(String messageType, String idempotencyKey, String envelopeJson) {
        if (!"POSITIVE_PAY_FILE".equals(messageType)) {
            return new Answer(false, "The simulated bank only takes positive pay files");
        }
        var previous = RequestContext.current();
        RequestContext.set(RequestContext.system("simulated-bank"));
        try {
            var data = json.readTree(envelopeJson).path("data");
            var fileNo = data.path("fileNo").asText();
            var f = file(fileNo);
            if (f == null) {
                return new Answer(false, "Unknown file " + fileNo);
            }
            if (!"SENT".equals(f.status())) {
                return new Answer(true, "File " + fileNo + " was already answered (" + f.status().toLowerCase(Locale.ROOT) + ")");
            }
            var profile = interfaces.byId(f.interfaceId()).orElseThrow();
            List<BankFileLayouts.Item> items;
            try {
                items = BankFileLayouts.parse(BankFileLayouts.positivePay(profile.positivePayLayout(), json), data.path("content").asText());
            } catch (IllegalArgumentException malformed) {
                positivePay.answerFromBank(f.publicId(), false, null, "Simulated bank: the file does not follow the agreed layout: " + malformed.getMessage());
                return new Answer(true, "Received; the file was rejected: " + malformed.getMessage());
            }
            var ref = "SIMBANK-" + clock.today().toString().replace("-", "") + "-" + HexFormat.of().formatHex(UUID.randomUUID().toString().getBytes(), 0, 3)
                    .toUpperCase(Locale.ROOT);
            positivePay.answerFromBank(f.publicId(), true, ref, "Simulated bank (demo): " + items.size() + " records accepted");
            // the checks are paid as reported; nothing differs, so nothing comes back as an exception
            return new Answer(true, "Accepted as " + ref + ": " + items.size() + " records");
        } catch (java.io.IOException e) {
            throw new IllegalStateException("The simulated bank could not read the message", e);
        } finally {
            RequestContext.set(previous);
        }
    }

    private SentFile file(String fileNo) {
        return jdbc.sql("SELECT id, public_id, file_no, bank_account_id, interface_id, status, sent_by FROM chk.positive_pay_file WHERE file_no = :n")
                .param("n", fileNo).query((rs, n) -> new SentFile(rs.getLong(1), rs.getObject(2, UUID.class), rs.getString(3), rs.getLong(4), rs.getLong(5),
                        rs.getString(6), rs.getObject(7, Long.class))).optional().orElse(null);
    }

    /** A check the bank holds as reported: the last live issue reported and acknowledged, and whether it was voided since. */
    private record Reported(String checkNo, BigDecimal amount, LocalDate checkDate, String payee, boolean voided, LocalDateTime ackAt) {
    }

    private List<Reported> reported(long bankAccountId) {
        return jdbc.sql("""
                SELECT i.check_no, i.amount, i.check_date, i.payee_name,
                       CASE WHEN EXISTS (SELECT 1 FROM chk.positive_pay_item v JOIN chk.positive_pay_file vf ON vf.id = v.file_id
                                         WHERE v.check_id = i.check_id AND v.action = 'VOID' AND v.superseded = 0 AND vf.status = 'ACKNOWLEDGED') THEN 1 ELSE 0 END,
                       f.ack_at
                FROM chk.positive_pay_item i JOIN chk.positive_pay_file f ON f.id = i.file_id
                WHERE f.bank_account_id = :b AND f.status = 'ACKNOWLEDGED' AND i.action = 'ISSUE' AND i.superseded = 0
                ORDER BY f.ack_at, i.check_no""").param("b", bankAccountId)
                .query((rs, n) -> new Reported(rs.getString(1), rs.getBigDecimal(2), rs.getObject(3, LocalDate.class), rs.getString(4), rs.getInt(5) == 1,
                        rs.getObject(6, LocalDateTime.class))).list();
    }

    /** How a presented check is made to differ (demo trigger). */
    enum Presentation { ALTERED_AMOUNT, UNKNOWN_NUMBER, VOIDED_CHECK }

    /**
     * Demo trigger: someone presents a check that does not match what PCSO reported. The bank flags it and it is
     * recorded as a positive pay exception on behalf of the person presenting the trigger (who cannot decide it).
     */
    List<PositivePay.ExceptionView> present(UUID bankAccountId, Presentation kind) {
        access.require(PositivePay.MANAGE);
        var bank = banks.find(bankAccountId).orElseThrow(() -> new Errors.NotFound("Bank account"));
        var reported = reported(bank.id());
        var today = clock.today();
        PositivePay.PresentedCheck presented = switch (kind) {
            case ALTERED_AMOUNT -> reported.stream().filter(r -> !r.voided()).reduce((a, b) -> b)
                    .map(r -> new PositivePay.PresentedCheck(r.checkNo(), today, r.amount().add(new BigDecimal("9000.00")), r.payee(),
                            "Simulated bank (demo): amount differs from the issue file"))
                    .orElseThrow(() -> new Errors.Conflict("NOTHING_REPORTED", "No check of " + bank.code() + " has been reported to the simulated bank yet"));
            case UNKNOWN_NUMBER -> new PositivePay.PresentedCheck("9" + String.format("%06d", (int) (Math.random() * 1_000_000)), today,
                    new BigDecimal("25000.00"), "Unknown payee (demo)", "Simulated bank (demo): check number not on any issue file");
            case VOIDED_CHECK -> reported.stream().filter(Reported::voided).reduce((a, b) -> b)
                    .map(r -> new PositivePay.PresentedCheck(r.checkNo(), today, r.amount(), r.payee(), "Simulated bank (demo): check reported void"))
                    .orElseThrow(() -> new Errors.Conflict("NOTHING_VOIDED", "No voided check of " + bank.code() + " has been reported yet"));
        };
        LOG.info("Simulated bank: check {} presented on {} ({})", presented.checkNo(), bank.code(), kind);
        return positivePay.recordFromBank(bank.id(), List.of(presented), currentUser.requireId());
    }

    /**
     * The account's statement as the simulated bank writes it, in the profile's statement layout: each check reported
     * and not voided paid on the day its file was acknowledged, and each flagged check the treasurer said to pay.
     */
    String statement(UUID bankAccountId) {
        access.require(PositivePay.MANAGE);
        var bank = banks.find(bankAccountId).orElseThrow(() -> new Errors.NotFound("Bank account"));
        var profile = interfaces.inForce(bank.id(), clock.today()).filter(p -> CHANNEL.equalsIgnoreCase(p.apiChannel()))
                .orElseThrow(() -> new Errors.RuleViolation("NOT_SIMULATED", "Bank account " + bank.code() + " is not with the simulated bank"));
        if (profile.statementLayout() == null) {
            throw new Errors.RuleViolation("NO_STATEMENT_LAYOUT", "Profile " + profile.code() + " has no statement layout");
        }
        var lines = new ArrayList<BankFileLayouts.StatementLine>();
        var seq = 0;
        for (var r : reported(bank.id())) {
            if (!r.voided()) {
                lines.add(new BankFileLayouts.StatementLine(r.ackAt().toLocalDate(), "SIM" + String.format("%06d", ++seq), "Check encashed (simulated bank)",
                        r.checkNo(), r.amount(), BigDecimal.ZERO));
            }
        }
        var paid = jdbc.sql("""
                SELECT presented_on, check_no, presented_amount FROM chk.positive_pay_exception
                WHERE bank_account_id = :b AND decision = 'PAY' ORDER BY presented_on, id""").param("b", bank.id())
                .query((rs, n) -> new Object[] {rs.getObject(1, LocalDate.class), rs.getString(2), rs.getBigDecimal(3)}).list();
        for (var p : paid) {
            lines.add(new BankFileLayouts.StatementLine((LocalDate) p[0], "SIM" + String.format("%06d", ++seq), "Flagged check paid on PCSO's decision",
                    (String) p[1], (BigDecimal) p[2], BigDecimal.ZERO));
        }
        if (lines.isEmpty()) {
            throw new Errors.Conflict("NO_ENCASHMENTS", "The simulated bank has paid no check of " + bank.code() + " yet");
        }
        lines.sort((a, b) -> a.date().compareTo(b.date()));
        var total = lines.stream().map(BankFileLayouts.StatementLine::debit).reduce(BigDecimal.ZERO, BigDecimal::add);
        // the opening balance is whatever covers the checks paid, in round millions (a simulator has no real balance)
        var opening = total.divide(new BigDecimal("1000000"), 0, java.math.RoundingMode.CEILING).add(BigDecimal.ONE).multiply(new BigDecimal("1000000"));
        return BankFileLayouts.writeStatement(BankFileLayouts.statement(profile.statementLayout(), json), bank.accountNumber(), opening, lines);
    }
}
