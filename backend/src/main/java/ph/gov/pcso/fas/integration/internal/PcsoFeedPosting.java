package ph.gov.pcso.fas.integration.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.accountspayable.DisbursementApi;
import ph.gov.pcso.fas.accountsreceivable.EmployeeDirectory;
import ph.gov.pcso.fas.imports.BatchIngestion;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.suppliers.SupplierDirectory;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;

/**
 * Hands the records of a PCSO system feed to the modules that own them, through their published APIs only (increment
 * 100): the lottery sales and prizes as sales and prize uploads (the receivables, revenue and fund split follow their
 * approval), the payroll and remittances as journal uploads, and the CSIS guarantee letters as disbursement vouchers
 * submitted for approval. Uploads go through the pipeline's own checks; a batch with bad rows is split so the good rows go
 * on and each bad record carries the pipeline's reasons into the rejected queue. Runs as the feed's account.
 */
@Component
class PcsoFeedPosting {

    private static final Logger log = LoggerFactory.getLogger(PcsoFeedPosting.class);

    static final String ACCOUNTS_KEY = "intg.feeds.accounts";
    static final String MAX_LETTER_KEY = "intg.feeds.csis-max-per-letter";
    static final BigDecimal DEFAULT_MAX_LETTER = new BigDecimal("500000.00");
    static final Set<String> ASSISTANCE = Set.of("HOSPITAL_BILL", "MEDICINES", "DIALYSIS", "CHEMOTHERAPY", "LABORATORY", "IMPLANT", "OTHER");
    static final Set<String> AGENCIES = Set.of("BIR", "GSIS", "PHILHEALTH", "PAGIBIG");

    /** The accounts the feeds post to; the built-in demo accounts follow the Revised Chart of Accounts (COA Circular 2020-002). */
    record Accounts(String csisFund, String csisCharge, String payrollFund, String salaries, String pera, String dueBir, String dueGsis, String duePagibig,
            String duePhilhealth, String netPay, String cashInBank) {
        static final Accounts DEFAULT = new Accounts("CHARITY", "50214120", "OPERATING", "50101010", "50102010", "20201010", "20201020", "20201030",
                "20201040", "20101020", "10102020");
    }

    /** A record to hand over: its stored ID, type, fields and amount. */
    record Candidate(long id, String type, Map<String, String> fields, BigDecimal amount) {
    }

    /** What became of a record: POSTED (with its document), RECORDED (kept for reference) or REJECTED (with the reasons). */
    record Outcome(String status, String errors, String targetKind, String targetId, String targetRef) {
        static Outcome posted(String kind, String id, String ref) {
            return new Outcome("POSTED", null, kind, id, ref);
        }

        static Outcome recorded(String note) {
            return new Outcome("RECORDED", note, null, null, null);
        }

        static Outcome rejected(String errors) {
            return new Outcome("REJECTED", errors, null, null, null);
        }
    }

    private final BatchIngestion batches;
    private final DisbursementApi disbursements;
    private final SupplierDirectory suppliers;
    private final OrgDirectory org;
    private final EmployeeDirectory employees;
    private final ConfigLookup config;
    private final ObjectMapper json;
    private final BusinessClock clock;
    private final TransactionTemplate tx;

    PcsoFeedPosting(BatchIngestion batches, DisbursementApi disbursements, SupplierDirectory suppliers, OrgDirectory org, EmployeeDirectory employees,
            ConfigLookup config, ObjectMapper json, BusinessClock clock, PlatformTransactionManager txManager) {
        this.batches = batches;
        this.disbursements = disbursements;
        this.suppliers = suppliers;
        this.org = org;
        this.employees = employees;
        this.config = config;
        this.json = json;
        this.clock = clock;
        this.tx = new TransactionTemplate(txManager);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    Accounts accounts() {
        return config.effective(ACCOUNTS_KEY, clock.today()).map(v -> {
            try {
                var n = json.readTree(v.value());
                var d = Accounts.DEFAULT;
                return new Accounts(n.path("csisFund").asText(d.csisFund()), n.path("csisCharge").asText(d.csisCharge()),
                        n.path("payrollFund").asText(d.payrollFund()), n.path("salaries").asText(d.salaries()), n.path("pera").asText(d.pera()),
                        n.path("dueBir").asText(d.dueBir()), n.path("dueGsis").asText(d.dueGsis()), n.path("duePagibig").asText(d.duePagibig()),
                        n.path("duePhilhealth").asText(d.duePhilhealth()), n.path("netPay").asText(d.netPay()), n.path("cashInBank").asText(d.cashInBank()));
            } catch (java.io.IOException e) {
                return Accounts.DEFAULT;
            }
        }).orElse(Accounts.DEFAULT);
    }

    BigDecimal maxPerLetter() {
        return config.effective(MAX_LETTER_KEY, clock.today()).map(v -> PcsoFeedFormats.decimal(v.value())).orElse(DEFAULT_MAX_LETTER);
    }

    /** The checks of one record beyond its format: what each feed's own rules require before it is handed over. */
    List<String> precheck(String feed, Map<String, String> r) {
        var errors = new ArrayList<String>();
        switch (feed + ":" + r.getOrDefault("recordType", "")) {
            case "CSIS:GUARANTEE_LETTER" -> {
                var payee = r.getOrDefault("payeeCode", "");
                var s = suppliers.findByCode(payee);
                if (s.isEmpty()) {
                    errors.add("Payee " + payee + " is not in the supplier master: add the hospital or claimant (Suppliers), then retry");
                } else if (!s.get().canTransact()) {
                    errors.add("Payee " + payee + " is " + s.get().status().toLowerCase(java.util.Locale.ROOT) + " in the supplier master");
                }
                var office = r.getOrDefault("officeCode", "");
                if (!office.isBlank() && org.unitByCodeOn(office, clock.today()).isEmpty()) {
                    errors.add("Office " + office + " is not an office in use");
                }
                var type = r.getOrDefault("assistanceType", "");
                if (!type.isBlank() && !ASSISTANCE.contains(type)) {
                    errors.add("assistanceType " + type + " is not one of " + String.join(", ", new java.util.TreeSet<>(ASSISTANCE)));
                }
                var amount = PcsoFeedFormats.decimal(r.get("amount"));
                var max = maxPerLetter();
                if (amount != null && amount.signum() == 0) {
                    errors.add("The guarantee letter has no amount");
                } else if (amount != null && max != null && amount.compareTo(max) > 0) {
                    errors.add("Amount " + amount.toPlainString() + " is above the " + max.toPlainString()
                            + " one guarantee letter may carry (intg.feeds.csis-max-per-letter): review it with the Charity Sector");
                }
            }
            case "LOTTERY:SALES" -> {
                var gross = PcsoFeedFormats.decimal(r.get("grossSales"));
                var commission = PcsoFeedFormats.decimal(r.get("commission"));
                var net = PcsoFeedFormats.decimal(r.get("netDue"));
                if (gross != null && commission != null && net != null && net.compareTo(gross.subtract(commission)) != 0) {
                    errors.add("netDue " + net.toPlainString() + " is not gross sales less commission (" + gross.subtract(commission).toPlainString() + ")");
                }
                if (gross != null && commission != null && commission.compareTo(gross) > 0) {
                    errors.add("The commission is larger than the gross sales");
                }
            }
            case "HRIS:PAYROLL" -> {
                var basic = PcsoFeedFormats.decimal(r.get("basicPay"));
                var pera = PcsoFeedFormats.decimal(r.get("pera"));
                var gross = PcsoFeedFormats.decimal(r.get("grossPay"));
                var net = PcsoFeedFormats.decimal(r.get("netPay"));
                if (basic != null && pera != null && gross != null && gross.compareTo(basic.add(pera)) != 0) {
                    errors.add("grossPay " + gross.toPlainString() + " is not basic pay plus PERA (" + basic.add(pera).toPlainString() + ")");
                }
                if (gross != null && net != null) {
                    var deductions = BigDecimal.ZERO;
                    for (var f : List.of("withholdingTax", "gsis", "philhealth", "pagibig")) {
                        var v = PcsoFeedFormats.decimal(r.get(f));
                        deductions = deductions.add(v == null ? BigDecimal.ZERO : v);
                    }
                    if (net.compareTo(gross.subtract(deductions)) != 0) {
                        errors.add("netPay " + net.toPlainString() + " is not gross pay less the deductions (" + gross.subtract(deductions).toPlainString() + ")");
                    }
                }
                if (!r.getOrDefault("payPeriod", "").matches("\\d{4}-\\d{2}-[AB]")) {
                    errors.add("payPeriod must be yyyy-MM-A (1st to 15th) or yyyy-MM-B (16th to month end)");
                }
                officeKnown(r, errors);
            }
            case "HRIS:REMITTANCE" -> {
                var agency = r.getOrDefault("agency", "");
                if (!agency.isBlank() && !AGENCIES.contains(agency)) {
                    errors.add("agency " + agency + " is not one of BIR, GSIS, PHILHEALTH, PAGIBIG");
                }
                if (!r.getOrDefault("forMonth", "").matches("\\d{4}-\\d{2}")) {
                    errors.add("forMonth must be yyyy-MM");
                }
                officeKnown(r, errors);
            }
            case "HRIS:EMPLOYEE" -> {
                var type = r.getOrDefault("employmentType", "");
                if (!type.isBlank() && !Set.of("PLANTILLA", "CONTRACT_OF_SERVICE", "JOB_ORDER").contains(type)) {
                    errors.add("employmentType " + type + " is not PLANTILLA, CONTRACT_OF_SERVICE or JOB_ORDER");
                }
                var status = r.getOrDefault("status", "");
                if (!status.isBlank() && !Set.of("ACTIVE", "SEPARATED").contains(status)) {
                    errors.add("status " + status + " is not ACTIVE or SEPARATED");
                }
            }
            default -> {
            }
        }
        return errors;
    }

    private void officeKnown(Map<String, String> r, List<String> errors) {
        var office = r.getOrDefault("officeCode", "");
        if (!office.isBlank() && org.unitByCodeOn(office, clock.today()).isEmpty()) {
            errors.add("Office " + office + " is not an office in use");
        }
    }

    /**
     * Hands the records over; returns each record's outcome by its stored ID.
     *
     * @param key   unique per run (the idempotency key of the batches)
     * @param retry true when retrying rejected records (journals then get a new reference)
     */
    Map<Long, Outcome> post(String feed, String key, String messageId, LocalDate businessDate, List<Candidate> records, boolean retry) {
        var out = new LinkedHashMap<Long, Outcome>();
        if (records.isEmpty()) {
            return out;
        }
        switch (feed) {
            case "LOTTERY" -> {
                upload("SALES", key + ":sales", messageId + "-sales", only(records, "SALES"), PcsoFeedPosting::salesRow, "Sales upload", out);
                upload("PRIZES", key + ":prizes", messageId + "-prizes", only(records, "PRIZE"), PcsoFeedPosting::prizeRow, "Prize upload", out);
            }
            case "HRIS" -> {
                for (var e : only(records, "EMPLOYEE")) {
                    var no = e.fields().getOrDefault("employeeNo", "");
                    var known = employees.active().stream().anyMatch(x -> x.employeeNo().equalsIgnoreCase(no));
                    out.put(e.id(), Outcome.recorded(known ? "Matches the FAS employee list"
                            : "Not in the FAS employee list: add the employee under Receivables, Employees if advances or property are to be recorded"));
                }
                var a = accounts();
                // one journal per payroll period and office (responsibility center), one per office for the remittances
                var byPeriod = new LinkedHashMap<String, List<Candidate>>();
                only(records, "PAYROLL").forEach(c -> byPeriod.computeIfAbsent(c.fields().get("payPeriod") + "|" + c.fields().get("officeCode"),
                        k -> new ArrayList<>()).add(c));
                for (var p : byPeriod.entrySet()) {
                    var part = p.getKey().split("\\|", 2);
                    var ref = journalRef("HRIS-PAY-" + part[0], part[1], retry, key);
                    journal(idem(key + ":pay:" + p.getKey()), ref, businessDate, "Payroll " + part[0] + " of " + part[1] + " from the HRIS (" + p.getValue().size()
                            + " employees)", payrollLines(a, p.getValue()), p.getValue(), out);
                }
                var byOffice = new LinkedHashMap<String, List<Candidate>>();
                only(records, "REMITTANCE").forEach(c -> byOffice.computeIfAbsent(c.fields().get("officeCode"), k -> new ArrayList<>()).add(c));
                for (var o : byOffice.entrySet()) {
                    var ref = journalRef("HRIS-REM-" + businessDate.toString().replace("-", ""), o.getKey(), retry, key);
                    journal(idem(key + ":rem:" + o.getKey()), ref, businessDate, "Remittances of payroll deductions of " + o.getKey() + " from the HRIS ("
                            + o.getValue().size() + ")", remittanceLines(a, o.getValue()), o.getValue(), out);
                }
            }
            case "CSIS" -> csis(businessDate, only(records, "GUARANTEE_LETTER"), out);
            default -> records.forEach(r -> out.put(r.id(), Outcome.rejected("No posting is defined for " + feed)));
        }
        return out;
    }

    /** An idempotency key of the allowed characters and length (8 to 100 of letters, digits, '.', '_', ':' and '-'). */
    static String idem(String key) {
        var k = key.replaceAll("[^A-Za-z0-9._:-]", "-");
        return k.length() <= 100 ? k : k.substring(0, 88) + ":" + Integer.toHexString(k.hashCode());
    }

    /** A journal reference unique per period (or date) and office, at most 40 characters; a retry gets its own. */
    static String journalRef(String base, String office, boolean retry, String key) {
        var o = office == null ? "" : office.length() > 12 ? Integer.toHexString(office.hashCode()).toUpperCase(java.util.Locale.ROOT) : office;
        var ref = base + "-" + o + (retry ? "-R" + Math.abs(key.hashCode() % 100000) : "");
        return ref.length() > 40 ? ref.substring(0, 40) : ref;
    }

    private static List<Candidate> only(List<Candidate> records, String type) {
        return records.stream().filter(r -> r.type().equals(type)).toList();
    }

    private static Map<String, String> salesRow(Map<String, String> f) {
        var m = new LinkedHashMap<String, String>();
        m.put("business_date", f.getOrDefault("businessDate", ""));
        m.put("draw_date", f.getOrDefault("drawDate", ""));
        m.put("game_code", f.getOrDefault("gameCode", ""));
        m.put("agency_code", f.getOrDefault("outletCode", ""));
        m.put("gross_sales", f.getOrDefault("grossSales", ""));
        m.put("deductions", f.getOrDefault("commission", ""));
        m.put("net_due", f.getOrDefault("netDue", ""));
        return m;
    }

    private static Map<String, String> prizeRow(Map<String, String> f) {
        var m = new LinkedHashMap<String, String>();
        m.put("prize_ref", f.getOrDefault("prizeRef", ""));
        m.put("draw_date", f.getOrDefault("drawDate", ""));
        m.put("game_code", f.getOrDefault("gameCode", ""));
        m.put("tier", f.getOrDefault("tier", ""));
        m.put("amount", f.getOrDefault("amount", ""));
        m.put("branch_code", f.getOrDefault("branchCode", ""));
        return m;
    }

    /**
     * One record per row: the batch goes in whole; if some rows fail the pipeline's checks they are rejected with its
     * reasons and the others go in again as a clean batch, sent for approval.
     */
    private void upload(String type, String key, String ref, List<Candidate> records, java.util.function.Function<Map<String, String>, Map<String, String>> row,
            String label, Map<Long, Outcome> out) {
        if (records.isEmpty()) {
            return;
        }
        BatchIngestion.Outcome first;
        try {
            first = tx.execute(s -> batches.ingest(key, new BatchIngestion.Batch(type, ref, records.stream().map(c -> row.apply(c.fields())).toList(), true)));
        } catch (RuntimeException e) {
            log.warn("Feed batch {} refused: {}", key, e.getMessage());
            records.forEach(r -> out.put(r.id(), Outcome.rejected(reason(e))));
            return;
        }
        if ("PENDING_APPROVAL".equals(first.status()) || "COMMITTED".equals(first.status())) {
            records.forEach(r -> out.put(r.id(), Outcome.posted("UPLOAD", first.jobId().toString(), label + " " + ref)));
            return;
        }
        if (!first.fileErrors().isEmpty() && first.rows().isEmpty()) {
            records.forEach(r -> out.put(r.id(), Outcome.rejected(String.join("; ", first.fileErrors()))));
            return;
        }
        var rows = first.rows().stream().sorted(java.util.Comparator.comparingInt(BatchIngestion.RowOutcome::rowNo)).toList();
        var good = new ArrayList<Candidate>();
        for (int i = 0; i < records.size(); i++) {
            var c = records.get(i);
            var o = i < rows.size() ? rows.get(i) : null;
            if (o == null) {
                out.put(c.id(), Outcome.rejected("The upload pipeline did not report this record"));
            } else if ("VALID".equals(o.status())) {
                good.add(c);
            } else if ("DUPLICATE".equals(o.status())) {
                out.put(c.id(), Outcome.rejected("Already in the FAS (a duplicate of a record loaded before)"
                        + (o.errors().isEmpty() ? "" : ": " + String.join("; ", o.errors()))));
            } else {
                out.put(c.id(), Outcome.rejected(o.errors().isEmpty() ? "Refused by the " + type.toLowerCase(java.util.Locale.ROOT) + " upload checks"
                        : String.join("; ", o.errors())));
            }
        }
        if (good.isEmpty()) {
            return;
        }
        try {
            var second = tx.execute(s -> batches.ingest(key + ":valid", new BatchIngestion.Batch(type, ref + "-valid",
                    good.stream().map(c -> row.apply(c.fields())).toList(), true)));
            var ok = "PENDING_APPROVAL".equals(second.status()) || "COMMITTED".equals(second.status());
            for (var c : good) {
                out.put(c.id(), ok ? Outcome.posted("UPLOAD", second.jobId().toString(), label + " " + ref + "-valid")
                        : Outcome.rejected("The upload of the valid records was not accepted: " + second.status()));
            }
        } catch (RuntimeException e) {
            good.forEach(c -> out.put(c.id(), Outcome.rejected(reason(e))));
        }
    }

    // --- HRIS journals ---

    /** A journal line before it becomes an upload row: account, office, debit or credit, particulars. */
    record Line(String account, String office, BigDecimal debit, BigDecimal credit, String text) {
    }

    private static List<Line> payrollLines(Accounts a, List<Candidate> lines) {
        var sums = new LinkedHashMap<String, BigDecimal>(); // "D|account|office" → amount
        for (var c : lines) {
            var f = c.fields();
            var office = f.get("officeCode");
            add(sums, "D|" + a.salaries() + "|" + office, f.get("basicPay"));
            add(sums, "D|" + a.pera() + "|" + office, f.get("pera"));
            add(sums, "C|" + a.dueBir() + "|" + office, f.get("withholdingTax"));
            add(sums, "C|" + a.dueGsis() + "|" + office, f.get("gsis"));
            add(sums, "C|" + a.duePhilhealth() + "|" + office, f.get("philhealth"));
            add(sums, "C|" + a.duePagibig() + "|" + office, f.get("pagibig"));
            add(sums, "C|" + a.netPay() + "|" + office, f.get("netPay"));
        }
        return lines(sums, Map.of(a.salaries(), "Basic salaries", a.pera(), "PERA", a.dueBir(), "Tax withheld", a.dueGsis(), "GSIS personal share",
                a.duePhilhealth(), "PhilHealth personal share", a.duePagibig(), "Pag-IBIG personal share", a.netPay(), "Net pay due to employees"));
    }

    private static List<Line> remittanceLines(Accounts a, List<Candidate> records) {
        var sums = new LinkedHashMap<String, BigDecimal>();
        for (var c : records) {
            var f = c.fields();
            var due = switch (f.getOrDefault("agency", "")) {
                case "BIR" -> a.dueBir();
                case "GSIS" -> a.dueGsis();
                case "PHILHEALTH" -> a.duePhilhealth();
                default -> a.duePagibig();
            };
            add(sums, "D|" + due + "|" + f.get("officeCode"), f.get("amount"));
            add(sums, "C|" + a.cashInBank() + "|" + f.get("officeCode"), f.get("amount"));
        }
        return lines(sums, Map.of(a.dueBir(), "Remitted to the BIR", a.dueGsis(), "Remitted to the GSIS", a.duePhilhealth(), "Remitted to PhilHealth",
                a.duePagibig(), "Remitted to Pag-IBIG", a.cashInBank(), "Paid from the bank (ADA)"));
    }

    private static void add(Map<String, BigDecimal> sums, String key, String value) {
        var v = PcsoFeedFormats.decimal(value);
        if (v != null && v.signum() != 0) {
            sums.merge(key, v, BigDecimal::add);
        }
    }

    private static List<Line> lines(Map<String, BigDecimal> sums, Map<String, String> texts) {
        var out = new ArrayList<Line>();
        sums.forEach((k, v) -> {
            var p = k.split("\\|", 3);
            var d = "D".equals(p[0]);
            out.add(new Line(p[1], p[2], d ? v : null, d ? null : v, texts.getOrDefault(p[1], "") + " (HRIS)"));
        });
        return out;
    }

    private void journal(String key, String ref, LocalDate date, String description, List<Line> lines, List<Candidate> records, Map<Long, Outcome> out) {
        if (lines.isEmpty()) {
            records.forEach(r -> out.put(r.id(), Outcome.rejected("Nothing to post: every amount is zero")));
            return;
        }
        var fund = accounts().payrollFund();
        var rows = new ArrayList<Map<String, String>>();
        int n = 1;
        for (var l : lines) {
            var m = new LinkedHashMap<String, String>();
            m.put("journal_ref", ref);
            m.put("posting_date", date.toString());
            m.put("document_date", date.toString());
            m.put("description", description);
            m.put("line_no", Integer.toString(n++));
            m.put("account_code", l.account());
            m.put("fund_code", fund);
            m.put("org_unit_code", l.office());
            m.put("line_description", l.text());
            m.put("debit", l.debit() == null ? "" : l.debit().toPlainString());
            m.put("credit", l.credit() == null ? "" : l.credit().toPlainString());
            rows.add(m);
        }
        try {
            var o = tx.execute(s -> batches.ingest(key, new BatchIngestion.Batch("JOURNALS", ref, rows, true)));
            if ("PENDING_APPROVAL".equals(o.status()) || "COMMITTED".equals(o.status())) {
                records.forEach(r -> out.put(r.id(), Outcome.posted("UPLOAD", o.jobId().toString(), "Journal upload " + ref)));
                return;
            }
            var reasons = new java.util.LinkedHashSet<String>(o.fileErrors());
            o.rows().forEach(r -> reasons.addAll(r.errors()));
            var why = "The journal " + ref + " was not accepted by the journal upload checks"
                    + (reasons.isEmpty() ? "" : ": " + String.join("; ", reasons));
            records.forEach(r -> out.put(r.id(), Outcome.rejected(clip(why))));
        } catch (RuntimeException e) {
            records.forEach(r -> out.put(r.id(), Outcome.rejected(reason(e))));
        }
    }

    // --- CSIS vouchers ---

    /** One voucher per payee and office: each guarantee letter is a billing of it, charged to the Charity Fund. */
    private void csis(LocalDate businessDate, List<Candidate> letters, Map<Long, Outcome> out) {
        var a = accounts();
        var groups = new LinkedHashMap<String, List<Candidate>>();
        letters.forEach(c -> groups.computeIfAbsent(c.fields().get("payeeCode") + "|" + c.fields().get("officeCode"), k -> new ArrayList<>()).add(c));
        for (var g : groups.values()) {
            var first = g.getFirst().fields();
            try {
                var supplier = suppliers.findByCode(first.get("payeeCode")).orElseThrow(() -> new IllegalStateException("Payee "
                        + first.get("payeeCode") + " is not in the supplier master"));
                var unit = org.unitByCodeOn(first.get("officeCode"), clock.today()).orElseThrow(() -> new IllegalStateException("Office "
                        + first.get("officeCode") + " is not in use"));
                var billings = g.stream().map(c -> new DisbursementApi.NewBilling(c.fields().get("glNo"), LocalDate.parse(c.fields().get("approvedOn")),
                        c.amount(), readable(c.fields().get("assistanceType")) + " for " + c.fields().get("beneficiary") + " (CSIS guarantee letter)")).toList();
                var total = g.stream().map(Candidate::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
                var particulars = "Charity assistance approved in CSIS on " + businessDate + ": " + g.size() + " guarantee letter(s) payable to "
                        + supplier.name() + " (" + String.join(", ", g.stream().map(c -> c.fields().get("glNo")).toList()) + ")";
                var dvId = tx.execute(s -> disbursements.submitNew(a.csisFund(), unit.publicId(), supplier.publicId(), clock.today(), clip(particulars),
                        billings, List.of(new DisbursementApi.NewCharge(a.csisCharge(), "Charity assistance (CSIS)", total)), null));
                var dvNo = disbursements.find(dvId).map(DisbursementApi.Payable::dvNo).orElse(null);
                for (var c : g) {
                    out.put(c.id(), Outcome.posted("VOUCHER", dvId.toString(), "Disbursement voucher " + (dvNo == null ? "" : dvNo)));
                }
            } catch (RuntimeException e) {
                log.warn("CSIS voucher refused: {}", e.getMessage());
                for (var c : g) {
                    out.put(c.id(), Outcome.rejected(reason(e)));
                }
            }
        }
    }

    // --- the state of what a record became ---

    record TargetState(String state, boolean refused, String path) {
    }

    Optional<TargetState> state(String kind, String id) {
        if (kind == null || id == null) {
            return Optional.empty();
        }
        try {
            var uuid = UUID.fromString(id);
            if ("UPLOAD".equals(kind)) {
                return batches.status(uuid).map(o -> new TargetState(switch (o.status()) {
                    case "PENDING_APPROVAL" -> "Waiting for approval";
                    case "COMMITTED" -> "Approved and posted";
                    case "REJECTED" -> "Rejected by the approver";
                    case "CANCELLED" -> "Cancelled";
                    case "VALIDATED" -> "Validated, not yet sent for approval";
                    default -> readable(o.status());
                }, "REJECTED".equals(o.status()) || "CANCELLED".equals(o.status()), "/imports"));
            }
            if ("VOUCHER".equals(kind)) {
                return disbursements.find(uuid).map(p -> new TargetState("Voucher " + readable(p.status()).toLowerCase(java.util.Locale.ROOT),
                        "REJECTED".equals(p.status()) || "CANCELLED".equals(p.status()), "/payables?id=" + uuid));
            }
        } catch (RuntimeException e) {
            log.debug("Target state of {} {} unavailable: {}", kind, id, e.getMessage());
        }
        return Optional.empty();
    }

    static String reason(RuntimeException e) {
        var msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        if (e instanceof DomainException d && !d.violations().isEmpty()) {
            msg = msg + ": " + String.join("; ", d.violations().stream().map(DomainException.Violation::message).toList());
        }
        return clip(msg);
    }

    static String clip(String s) {
        return s == null || s.length() <= 1900 ? s : s.substring(0, 1900) + "…";
    }

    static String readable(String code) {
        return IntegrationMapService.readable(code);
    }
}
