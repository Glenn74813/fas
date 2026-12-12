package ph.gov.pcso.fas.integration.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.accounting.LedgerApi;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.reporting.SubsidiaryLedger;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The integration map (TOR 9.1, 27.3.1, 27.3.2): how each module hands its data to the others and which other systems
 * the FAS exchanges data with. Modules never write each other's tables: they call the published APIs (the posting
 * service, the budget checks, the receivables, disbursement and receipt APIs), react to approval events, or receive data
 * through the upload pipeline and API batches. For each flow the map shows how it works, when it last ran, how often in
 * the last 30 days, the errors (the error log, rejected uploads, failed deliveries) and, where a module keeps a
 * subsidiary ledger, whether its records still agree with the general ledger.
 */
@Service
class IntegrationMapService {

    private static final Logger log = LoggerFactory.getLogger(IntegrationMapService.class);
    static final int WINDOW_DAYS = 30;

    /** One measurement of a flow over the window: how many times it ran, the last time, and its errors. */
    record Measure(long runs, Instant lastRun, String lastRef, long errors, String lastError) {
        static final Measure NONE = new Measure(0, null, null, 0, null);

        Measure plus(Measure o) {
            var later = lastRun == null || o.lastRun != null && o.lastRun.isAfter(lastRun);
            return new Measure(runs + o.runs, later ? o.lastRun : lastRun, later ? o.lastRef : lastRef, errors + o.errors,
                    lastError != null ? lastError : o.lastError);
        }
    }

    /**
     * A flow between modules: where the data comes from and goes to, how it is handed over, what it carries, which
     * journals (by source module), budget entries, uploads and errors (API paths, error codes) measure it, and which
     * subsidiary ledgers check it against the general ledger.
     */
    record Flow(String code, String from, String to, String mechanism, String data, String screen, List<String> journalModules,
            List<String> budgetModules, List<String> uploadTypes, List<String> apiPaths, List<String> errorCodes, List<String> subledgers) {
    }

    record FlowView(String code, String from, String to, String mechanism, String data, String screen, Instant lastRun, String lastRef,
            long runs, long errors, String lastError, String consistency, BigDecimal difference, String consistencyNote, String status) {
    }

    /** Another system: how it is connected, its state (in use, simulated, or awaiting PCSO's specification) and its activity. */
    record ExternalView(String code, String system, String direction, String method, String data, String state, String stateNote,
            Instant lastActivity, long runs, long errors, String lastError, long pending, String screen) {
    }

    record MapView(Instant asOf, LocalDate consistencyAsOf, int windowDays, List<FlowView> flows, List<ExternalView> external, int attention) {
    }

    static final List<Flow> FLOWS = List.of(
            new Flow("PAYABLES_GL", "Payables", "General ledger", "Posting service (published API), on approval of the document",
                    "Disbursement vouchers, expense schedules, liquidations and their withholding taxes", "/payables",
                    List.of("accountspayable"), List.of(), List.of(), List.of("/api/v1/ap/"), List.of(), List.of("SUPPLIER_PAYABLES")),
            new Flow("PAYABLES_BUDGET", "Payables", "Budget", "Budget checks and charges (published API)",
                    "Obligations and disbursements charged against the approved budget", "/budget",
                    List.of(), List.of("accountspayable"), List.of(), List.of(), List.of(), List.of()),
            new Flow("PROCUREMENT_BUDGET", "Procurement", "Budget", "Budget checks and charges (published API)",
                    "Purchase requests (pre-commitment) and purchase orders (commitment)", "/procurement",
                    List.of(), List.of("procurement"), List.of(), List.of("/api/v1/procurement/"), List.of(), List.of()),
            new Flow("INVENTORY_GL", "Procurement and inventory", "General ledger", "Receipt and posting services (published APIs)",
                    "Deliveries accepted against purchase orders (IAR), issues (RIS), write-downs", "/inventory",
                    List.of("inventory", "procurement"), List.of(), List.of(), List.of("/api/v1/inventory/"), List.of(), List.of("INVENTORY_STOCK")),
            new Flow("PROPERTY_GL", "Property", "General ledger", "Posting service (published API)",
                    "Acquisitions, depreciation, transfers, ICS, impairment, leases, losses and disposals", "/property",
                    List.of("fixedassets"), List.of(), List.of(), List.of("/api/v1/property/"), List.of(), List.of("PROPERTY_REGISTER", "LEASE_LIABILITIES")),
            new Flow("CASH_GL", "Cash management", "General ledger", "Posting service (published API)",
                    "Receipts, deposits, payments, fund transfers, petty cash, investments", "/cash",
                    List.of("cashmanagement"), List.of(), List.of(), List.of("/api/v1/cash/"), List.of(),
                    List.of("PETTY_CASH_FUNDS", "INVESTMENTS", "UNDEPOSITED_COLLECTIONS")),
            new Flow("CHECKS_GL", "Check management", "Payables and general ledger", "Disbursement API and posting service",
                    "Checks issued, released, cancelled and dishonored", "/checks",
                    List.of("checkmanagement"), List.of(), List.of(), List.of("/api/v1/checks/"), List.of(), List.of()),
            new Flow("REVENUE_AR", "Revenue allocation", "Receivables and general ledger", "Upload pipeline and receivables API",
                    "Draw and advance sales by game, agent and branch; prizes and claims; allocation to the funds", "/revenue",
                    List.of("revenueallocation"), List.of(), List.of("SALES", "PRIZES", "PRIZE_CLAIMS"), List.of("/api/v1/revenue/"), List.of(),
                    List.of("AGENT_RECEIVABLES")),
            new Flow("RECEIVABLES_GL", "Receivables", "Cash management and general ledger", "Upload pipeline and posting service",
                    "Agent remittances, agent master file, write-offs, transfers of allocated collections, advances", "/receivables",
                    List.of("accountsreceivable"), List.of(), List.of("AGENT_MASTER", "REMITTANCE"), List.of("/api/v1/ar/"), List.of(),
                    List.of("AGENT_RECEIVABLES", "CASH_ADVANCES")),
            new Flow("BILLING_AR", "Billing", "Receivables, cash and general ledger", "Billing API and posting service",
                    "Bills, credit notes, payments (online payments included)", "/billing",
                    List.of("billing"), List.of(), List.of(), List.of("/api/v1/billing/"), List.of("RECURRING_BILL_FAILED"), List.of("BILLING_RECEIVABLES")),
            new Flow("BANK_RECON_GL", "Bank reconciliation", "Cash management and general ledger", "Upload pipeline and posting service",
                    "Bank statements, gateway settlement reports and payouts, reconciling adjustments", "/bank-reconciliation",
                    List.of("bankreconciliation"), List.of(), List.of("BANK_STATEMENT", "GATEWAY_SETTLEMENT"), List.of("/api/v1/bank-reconciliation/"),
                    List.of(), List.of("CASH_IN_BANK")),
            new Flow("UPLOADS_GL", "Journal uploads and API batches", "General ledger", "Upload pipeline (file or API batch), approved before posting",
                    "Journals, accounts and account changes, exchange rates, allocation statistics", "/imports",
                    List.of(), List.of(), List.of("JOURNALS", "ACCOUNTS", "ACCOUNT_CHANGES", "EXCHANGE_RATES", "ALLOC_STATISTICS"),
                    List.of("/api/v1/imports/"), List.of("AUTO_REVERSAL_FAILED"), List.of("INTER_BRANCH", "CONTROL_ACCOUNT_SUBLEDGERS")),
            new Flow("BUDGET_UPLOADS", "Budget and procurement plan uploads", "Budget and procurement", "Upload pipeline",
                    "Approved budget lines, annual procurement plan items", "/budget",
                    List.of(), List.of(), List.of("BUDGET_LINES", "APP_ITEMS"), List.of("/api/v1/budget/"), List.of(), List.of()),
            new Flow("HR_REPORTING", "Human resources records", "Financial reporting", "Upload pipeline",
                    "Leave credits and salaries for the leave liability (PAS 19); income tax and PFRS entries", "/pfrs",
                    List.of("financialreporting"), List.of(), List.of("LEAVE_BALANCES"), List.of(), List.of(), List.of()),
            new Flow("MASTER_DATA", "Master data uploads", "Every module", "Upload pipeline",
                    "Org units (offices) and suppliers used across the modules", "/organization",
                    List.of(), List.of(), List.of("ORG_UNITS", "SUPPLIERS"), List.of(), List.of(), List.of()),
            new Flow("COA_AUDIT_GL", "COA audit findings", "General ledger", "Posting service (published API)",
                    "Adjustments booked to settle audit findings", "/coa-findings",
                    List.of("coaaudit"), List.of(), List.of(), List.of("/api/v1/coa-findings/"), List.of(), List.of()));

    private final JdbcClient jdbc;
    private final List<SubsidiaryLedger> ledgers;
    private final LedgerApi ledger;
    private final AccessGuard access;
    private final BusinessClock clock;
    private final PcsoFeedService feeds;

    IntegrationMapService(JdbcClient jdbc, List<SubsidiaryLedger> ledgers, LedgerApi ledger, AccessGuard access, BusinessClock clock, PcsoFeedService feeds) {
        this.feeds = feeds;
        this.jdbc = jdbc;
        this.ledgers = ledgers;
        this.ledger = ledger;
        this.access = access;
        this.clock = clock;
    }

    static final List<String> READERS = List.of(OutboxService.READ, "imp:job:read", "acct:report:read");

    @Transactional(readOnly = true)
    public MapView map(LocalDate asOf, boolean checkConsistency) {
        if (READERS.stream().noneMatch(p -> access.can(p, AccessGuard.Scope.ANY))) {
            access.require(OutboxService.READ);
        }
        var today = clock.today();
        var date = asOf == null ? today : asOf;
        if (date.isAfter(today)) {
            throw new Errors.RuleViolation("FUTURE_DATE", "Check the integration as of today or an earlier date");
        }
        var since = LocalDateTime.ofInstant(clock.now(), ZoneOffset.UTC).minusDays(WINDOW_DAYS);
        var byCode = ledgers.stream().collect(Collectors.toMap(SubsidiaryLedger::code, Function.identity(), (a, b) -> a));
        var flows = new ArrayList<FlowView>();
        for (var f : FLOWS) {
            var m = Measure.NONE;
            for (var mod : f.journalModules()) {
                m = m.plus(safe(() -> journals(mod, since)));
            }
            for (var mod : f.budgetModules()) {
                m = m.plus(safe(() -> budget(mod, since)));
            }
            for (var t : f.uploadTypes()) {
                m = m.plus(safe(() -> uploads(List.of(t), since, null)));
            }
            m = m.plus(safe(() -> errorLog(f.apiPaths(), f.errorCodes(), since)));
            String consistency = "NOT_CHECKED";
            BigDecimal difference = null;
            String note = f.subledgers().isEmpty() ? "No subsidiary ledger to compare" : "Not checked";
            if (checkConsistency && !f.subledgers().isEmpty()) {
                var checked = 0;
                var total = BigDecimal.ZERO;
                var notes = new ArrayList<String>();
                for (var code : f.subledgers()) {
                    var s = byCode.get(code);
                    if (s == null || !access.can(s.permission(), AccessGuard.Scope.ANY)) {
                        continue;
                    }
                    try {
                        var diff = BigDecimal.ZERO;
                        for (var b : s.balances(date)) {
                            diff = diff.add(b.amount().subtract(ledger.bookBalanceAsOf(b.accountCode(), b.fundCode(), date)).abs());
                        }
                        diff = diff.setScale(2, RoundingMode.HALF_UP);
                        total = total.add(diff);
                        checked++;
                        notes.add(s.name() + (diff.signum() == 0 ? ": agrees" : ": differs by " + diff.toPlainString()));
                    } catch (RuntimeException e) {
                        log.warn("Subsidiary ledger {} could not be compared", code, e);
                        notes.add(s.name() + ": could not be compared");
                    }
                }
                if (checked > 0) {
                    consistency = total.signum() == 0 ? "AGREES" : "DIFFERS";
                    difference = total;
                }
                note = notes.isEmpty() ? "You may not see the subsidiary ledgers of this flow" : String.join("; ", notes);
            }
            var status = m.errors() > 0 || "DIFFERS".equals(consistency) ? "ATTENTION" : m.lastRun() == null ? "IDLE" : "OK";
            flows.add(new FlowView(f.code(), f.from(), f.to(), f.mechanism(), f.data(), f.screen(), m.lastRun(), m.lastRef(), m.runs(), m.errors(),
                    m.lastError(), consistency, difference, note, status));
        }
        var external = external(since);
        int attention = (int) (flows.stream().filter(v -> "ATTENTION".equals(v.status())).count()
                + external.stream().filter(v -> v.errors() > 0).count());
        return new MapView(clock.now(), date, WINDOW_DAYS, flows, external, attention);
    }

    /** The other systems PCSO named (TOR 27.3.1, 27.3.2; integration matrix H) and how each is connected today. */
    private List<ExternalView> external(LocalDateTime since) {
        var out = new ArrayList<ExternalView>();
        var lottery = safe(() -> uploads(List.of("SALES", "PRIZES", "PRIZE_CLAIMS", "REMITTANCE"), since, null));
        var lotteryApi = safe(() -> uploads(List.of("SALES", "PRIZES", "PRIZE_CLAIMS", "REMITTANCE", "JOURNALS"), since, "API"));
        var lotteryFeed = feed("LOTTERY", since);
        out.add(view("LOTTERY", "Lottery systems (betting platform)", "Into the FAS",
                "Daily sales feed (scheduled and on-demand pull, idempotent by record), upload pipeline (Excel or CSV) and API batches with an "
                        + "idempotency key (POST /api/v1/imports/batches)",
                "Daily sales per game, outlet and draw, commissions, prizes, prize claims, agent remittances", lotteryFeed.state(),
                lotteryFeed.note() + " " + lotteryApi.runs() + " API batch(es) in the last " + WINDOW_DAYS + " days.",
                lottery.plus(lotteryFeed.measure()), lotteryFeed.pending(), "/integrations?tab=feeds"));
        out.add(view("BANKS", "Banks", "Into the FAS", "Statement upload (Excel or CSV) through the pipeline",
                "Bank statements with opening and closing balances", "IN_USE",
                "Bank-specific formats (MT940, BAI2, camt.053) and positive pay await each bank's specification (CL-031, CL-032)",
                safe(() -> uploads(List.of("BANK_STATEMENT"), since, null)), 0, "/bank-reconciliation"));
        var gw = safe(() -> simple("""
                SELECT COUNT(*), MAX(created_at) FROM bill.payment_intent WHERE created_at >= :since""", since))
                .plus(safe(() -> uploads(List.of("GATEWAY_SETTLEMENT"), since, null)))
                .plus(safe(() -> errors("""
                        SELECT COUNT(*), MAX(reason) FROM bill.gateway_callback_rejection WHERE received_at >= :since""", since)));
        out.add(view("PAYMENT_GATEWAY", "Payment gateway", "Both ways", "Hosted checkout, signed callbacks (allow-list, replay window), "
                        + "status polling, settlement report upload", "Online payments of bills, refunds, settlements and fees", "SIMULATED",
                "Runs against the simulator until PCSO chooses the provider (CL-040)", gw, 0, "/billing"));
        var eisPending = safeCount("SELECT COUNT(*) FROM bill.eis_submission WHERE status IN ('QUEUED', 'HELD')");
        var eis = safe(() -> simple("SELECT COUNT(*), MAX(updated_at) FROM bill.eis_submission WHERE status IN ('SENT', 'ACCEPTED') AND updated_at >= :since",
                since)).plus(safe(() -> errors("""
                        SELECT COUNT(*), MAX(last_error) FROM bill.eis_submission WHERE status IN ('REJECTED', 'FAILED') AND updated_at >= :since""", since)));
        out.add(view("BIR_EIS", "BIR Electronic Invoicing System", "Out of the FAS", "Queue with retries and backoff, acknowledgment kept",
                "E-invoices, e-receipts and their cancellations", "SIMULATED",
                "Transmits to the simulator until BIR issues the FAS's credentials and the EIS specification (CL-023)", eis, eisPending, "/billing"));
        var hris = feed("HRIS", since);
        out.add(view("HRIS", "Human resources system", "Into the FAS",
                "Daily feed (scheduled and on-demand pull) into journals for approval; upload pipeline (leave credits)",
                "Payroll register, deductions and remittances; employee master; leave credits and salaries (PAS 19)", hris.state(), hris.note(),
                safe(() -> uploads(List.of("LEAVE_BALANCES"), since, null)).plus(hris.measure()), hris.pending(), "/integrations?tab=feeds"));
        var csis = feed("CSIS", since);
        out.add(view("CSIS", "Charity Services Information System", "Both ways",
                "Daily feed of approved guarantee letters into vouchers for approval; outbound events through the outbox",
                "Charity assistance payables to hospitals and claimants; fund utilization", csis.state(), csis.note(),
                safe(() -> outbox("CSIS", since)).plus(csis.measure()),
                csis.pending() + safeCount("SELECT COUNT(*) FROM intg.outbox_message WHERE channel = 'CSIS' AND status IN ('PENDING', 'HELD', 'SENDING')"),
                "/integrations?tab=feeds"));
        var mailPending = safeCount("SELECT COUNT(*) FROM ntf.notification WHERE channel IN ('EMAIL', 'SMS') AND status IN ('PENDING', 'SENDING')");
        var mail = safe(() -> simple("""
                SELECT COUNT(*), MAX(sent_at) FROM ntf.notification WHERE channel IN ('EMAIL', 'SMS') AND status = 'SENT' AND sent_at >= :since""", since))
                .plus(safe(() -> errors("""
                        SELECT COUNT(*), MAX(channel) FROM ntf.notification WHERE channel IN ('EMAIL', 'SMS') AND status = 'FAILED' AND created_at >= :since""",
                        since)));
        out.add(view("EMAIL_SMS", "E-mail and SMS", "Out of the FAS", "Mail relay and SMS gateway with retries and a delivery log",
                "Notifications, statements, confirmation letters", "IN_USE",
                "The relay and the SMS gateway are set per deployment; the SMS provider, price per message part, monthly budget and alert level are "
                        + "approved settings (demo values active until PCSO replaces them)", mail,
                mailPending, "/notifications"));
        var pending = safeCount("SELECT COUNT(*) FROM intg.outbox_message WHERE status IN ('PENDING', 'HELD', 'SENDING')");
        out.add(view("WEBHOOKS", "Other PCSO systems (webhooks)", "Out of the FAS",
                "Transactional outbox: signed messages, retries with backoff, circuit breaker, dead letters released by an administrator",
                "Events PCSO subscribes them to, e.g. approvals completed", "IN_USE",
                "Nothing is sent until PCSO approves the event subscriptions and channels", safe(() -> outbox(null, since)), pending, "/integrations"));
        return out;
    }

    /** A PCSO system feed on the map: simulated (demo) or the system's endpoint, its schedule, activity and rejected queue. */
    private record FeedState(String state, String note, Measure measure, long pending) {
    }

    private FeedState feed(String code, LocalDateTime since) {
        try {
            var h = feeds.health(code).orElse(null);
            if (h == null) {
                return new FeedState("IN_USE", "", Measure.NONE, 0);
            }
            var simulated = "SIMULATOR".equals(h.sourceKind());
            var note = (simulated ? "Demo connector active on the built-in simulator (demo formats); PCSO may replace it with the system's endpoint. "
                    : "Connected to the system's endpoint. ")
                    + (h.enabled() ? "Pulled daily at " + h.pullTime() + "." : "Pulled on demand.")
                    + (h.lastBusinessDate() == null ? "" : " Last business date " + h.lastBusinessDate() + ".")
                    + (h.openRejected() > 0 ? " " + h.openRejected() + " rejected record(s) waiting." : "");
            return new FeedState(simulated ? "SIMULATED" : "IN_USE", note, safe(() -> feeds.measure(code, since)), h.openRejected());
        } catch (RuntimeException e) {
            log.warn("Feed {} state unavailable: {}", code, e.getMessage());
            return new FeedState("IN_USE", "", Measure.NONE, 0);
        }
    }

    private static ExternalView view(String code, String system, String direction, String method, String data, String state, String note, Measure m,
            long pending, String screen) {
        return new ExternalView(code, system, direction, method, data, state, note, m.lastRun(), m.runs(), m.errors(), m.lastError(), pending, screen);
    }

    // --- measurements ---

    private Measure journals(String module, LocalDateTime since) {
        var count = jdbc.sql("""
                SELECT COUNT(*) FROM acct.journal WHERE source_module = :m AND status IN ('POSTED', 'REVERSED') AND posted_at >= :since""")
                .param("m", module).param("since", since).query(Long.class).single();
        var last = jdbc.sql("""
                SELECT TOP 1 journal_no, posted_at FROM acct.journal WHERE source_module = :m AND status IN ('POSTED', 'REVERSED') AND posted_at IS NOT NULL
                ORDER BY posted_at DESC, id DESC""").param("m", module)
                .query((rs, n) -> new Measure(0, utc(rs.getObject(2, LocalDateTime.class)), "Journal " + rs.getString(1), 0, null)).optional();
        return new Measure(count, last.map(Measure::lastRun).orElse(null), last.map(Measure::lastRef).orElse(null), 0, null);
    }

    private Measure budget(String module, LocalDateTime since) {
        var count = jdbc.sql("SELECT COUNT(*) FROM bud.budget_ledger_entry WHERE source_module = :m AND created_at >= :since").param("m", module)
                .param("since", since).query(Long.class).single();
        var last = jdbc.sql("""
                SELECT TOP 1 source_type, source_ref, created_at FROM bud.budget_ledger_entry WHERE source_module = :m ORDER BY created_at DESC, id DESC""")
                .param("m", module).query((rs, n) -> new Measure(0, utc(rs.getObject(3, LocalDateTime.class)), readable(rs.getString(1)), 0, null)).optional();
        return new Measure(count, last.map(Measure::lastRun).orElse(null), last.map(Measure::lastRef).orElse(null), 0, null);
    }

    /** Committed uploads of the types (of one channel, if given); rejected files and open reconciliation differences are errors. */
    private Measure uploads(List<String> types, LocalDateTime since, String channel) {
        var channelSql = channel == null ? "" : " AND channel = :ch";
        var count = jdbc.sql("SELECT COUNT(*) FROM imp.import_job WHERE type_code IN (:t) AND status = 'COMMITTED' AND uploaded_at >= :since" + channelSql)
                .param("t", types).param("since", since);
        if (channel != null) {
            count = count.param("ch", channel);
        }
        var runs = count.query(Long.class).single();
        var lastQ = jdbc.sql("SELECT TOP 1 file_name, uploaded_at FROM imp.import_job WHERE type_code IN (:t) AND status = 'COMMITTED'" + channelSql
                + " ORDER BY uploaded_at DESC, id DESC").param("t", types);
        if (channel != null) {
            lastQ = lastQ.param("ch", channel);
        }
        var last = lastQ.query((rs, n) -> new Measure(0, utc(rs.getObject(2, LocalDateTime.class)), "Upload " + rs.getString(1), 0, null)).optional();
        var errQ = jdbc.sql("""
                SELECT COUNT(*), MAX(COALESCE(reconciliation_note, file_errors, CONCAT(type_code, ': ', file_name, ' has rows with errors')))
                FROM imp.import_job WHERE type_code IN (:t) AND uploaded_at >= :since
                  AND (status IN ('FILE_REJECTED', 'HAS_ERRORS') OR reconciliation = 'MISMATCH' AND recon_resolved_at IS NULL)""" + channelSql)
                .param("t", types).param("since", since);
        if (channel != null) {
            errQ = errQ.param("ch", channel);
        }
        var err = errQ.query((rs, n) -> new Measure(0, null, null, rs.getLong(1), rs.getString(2))).single();
        return new Measure(runs, last.map(Measure::lastRun).orElse(null), last.map(Measure::lastRef).orElse(null), err.errors(), err.lastError());
    }

    private Measure errorLog(List<String> paths, List<String> codes, LocalDateTime since) {
        if (paths.isEmpty() && codes.isEmpty()) {
            return Measure.NONE;
        }
        var where = new ArrayList<String>();
        for (int i = 0; i < paths.size(); i++) {
            where.add("affected_resource LIKE :p" + i);
        }
        if (!codes.isEmpty()) {
            where.add("error_code IN (:codes)");
        }
        var q = jdbc.sql("SELECT COUNT(*), MAX(message) FROM ops.error_log WHERE occurred_at >= :since AND severity <> 'WARNING' AND ("
                + String.join(" OR ", where) + ")").param("since", since);
        for (int i = 0; i < paths.size(); i++) {
            q = q.param("p" + i, "% " + paths.get(i) + "%");
        }
        if (!codes.isEmpty()) {
            q = q.param("codes", codes);
        }
        return q.query((rs, n) -> new Measure(0, null, null, rs.getLong(1), rs.getString(2))).single();
    }

    private Measure outbox(String channel, LocalDateTime since) {
        var ch = channel == null ? "" : " AND channel = :ch";
        var ok = jdbc.sql("SELECT COUNT(*), MAX(delivered_at) FROM intg.outbox_message WHERE status = 'DELIVERED' AND delivered_at >= :since" + ch)
                .param("since", since);
        var bad = jdbc.sql("SELECT COUNT(*), MAX(last_error) FROM intg.outbox_message WHERE status = 'DEAD' AND updated_at >= :since" + ch)
                .param("since", since);
        if (channel != null) {
            ok = ok.param("ch", channel);
            bad = bad.param("ch", channel);
        }
        var a = ok.query((rs, n) -> new Measure(rs.getLong(1), utc(rs.getObject(2, LocalDateTime.class)), null, 0, null)).single();
        var b = bad.query((rs, n) -> new Measure(0, null, null, rs.getLong(1), rs.getString(2))).single();
        return a.plus(b);
    }

    /** {@code SELECT COUNT(*), MAX(<time>) ... WHERE ... >= :since}: runs and the last time. */
    private Measure simple(String sql, LocalDateTime since) {
        return jdbc.sql(sql).param("since", since)
                .query((rs, n) -> new Measure(rs.getLong(1), utc(rs.getObject(2, LocalDateTime.class)), null, 0, null)).single();
    }

    /** {@code SELECT COUNT(*), MAX(<message>) ...}: errors and the last error text. */
    private Measure errors(String sql, LocalDateTime since) {
        return jdbc.sql(sql).param("since", since).query((rs, n) -> new Measure(0, null, null, rs.getLong(1), rs.getString(2))).single();
    }

    private long safeCount(String sql) {
        try {
            return jdbc.sql(sql).query(Long.class).single();
        } catch (RuntimeException e) {
            log.warn("Integration map count failed: {}", e.getMessage());
            return 0;
        }
    }

    private static Measure safe(java.util.function.Supplier<Measure> s) {
        try {
            return s.get();
        } catch (RuntimeException e) {
            log.warn("Integration map measurement failed: {}", e.getMessage());
            return Measure.NONE;
        }
    }

    private static Instant utc(LocalDateTime t) {
        return t == null ? null : t.toInstant(ZoneOffset.UTC);
    }

    /** DISBURSEMENT_VOUCHER becomes "Disbursement voucher". */
    static String readable(String code) {
        if (code == null || code.isEmpty()) {
            return code;
        }
        var s = code.replace('_', ' ').toLowerCase(java.util.Locale.ROOT);
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    /** For tests: the flows by code. */
    static Map<String, Flow> flows() {
        return FLOWS.stream().collect(Collectors.toMap(Flow::code, Function.identity()));
    }
}

@RestController
@RequestMapping("/api/v1/integration/map")
class IntegrationMapController {

    private final IntegrationMapService service;

    IntegrationMapController(IntegrationMapService service) {
        this.service = service;
    }

    /**
     * Every flow between the modules and every connection with another system, with its last run, activity and errors
     * over the last 30 days, and each flow's subsidiary ledgers compared with the general ledger as of {@code asOf}.
     */
    @GetMapping
    public IntegrationMapService.MapView map(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf,
            @RequestParam(defaultValue = "true") boolean consistency) {
        return service.map(asOf, consistency);
    }
}
