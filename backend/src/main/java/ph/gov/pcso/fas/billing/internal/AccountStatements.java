package ph.gov.pcso.fas.billing.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Statements of account (TOR 16.2, 16.3): for a period, the balance brought forward, each bill, payment, voided payment,
 * credit and debit note and cancellation in date order with a running balance, the balance carried forward, the bills
 * still open with their days overdue, the aging of what is owed (current, 1–30, 31–60, 61–90 and over 90 days), the
 * customer's accounts with their own totals when consolidated, and how to pay.
 * <p>
 * Every figure is worked out per bill as it stood on a date, from the dated events of the bill (its date, the dates of
 * the payments applied to it, of their voids, of the credit notes and of its cancellation), so the closing balance is
 * always the sum of the open items, and on the date of printing it agrees with the customers' receivable subledger
 * ({@link BillingReceivableSubledger}).
 * <p>
 * The statements can be for one customer, a range of customer numbers, a department (the internal customers of an
 * office and its sub-offices, and the bills that office or its sub-offices raised for other customers), the bills of
 * one billing office, or only delinquent accounts (overdue by at least a number of days); the filters combine.
 */
@Service("billingAccountStatements")
class AccountStatements {

    private final JdbcClient jdbc;
    private final CustomerRepository customers;
    private final OrgDirectory org;
    private final BillSettings settings;
    private final AccessGuard access;
    private final BusinessClock clock;

    AccountStatements(JdbcClient jdbc, CustomerRepository customers, OrgDirectory org, BillSettings settings, AccessGuard access, BusinessClock clock) {
        this.jdbc = jdbc;
        this.customers = customers;
        this.org = org;
        this.settings = settings;
        this.access = access;
        this.clock = clock;
    }

    /**
     * What to state. {@code billingOfficeId}: only the bills that office raised. {@code departmentId}: the internal
     * customers of that office and its sub-offices (all their bills) and the bills raised by it or its sub-offices.
     * {@code from}: the start of the period (default: the first of the as-of month). {@code departmentScope}: what a
     * department covers (TOR 16.2(b), PCSO to confirm which is its default): BOTH (default), INTERNAL (only the
     * accounts of its own offices, billed as internal customers) or RAISED (only the bills its offices raised).
     */
    record Query(UUID customerId, String customerFrom, String customerTo, UUID billingOfficeId, UUID departmentId, boolean delinquentOnly,
            Integer minDaysOverdue, LocalDate from, LocalDate asOf, boolean consolidated, String departmentScope) {

        static final java.util.Set<String> SCOPES = java.util.Set.of("BOTH", "INTERNAL", "RAISED");

        Query(UUID customerId, String customerFrom, String customerTo, UUID billingOfficeId, UUID departmentId, boolean delinquentOnly,
                Integer minDaysOverdue, LocalDate from, LocalDate asOf, boolean consolidated) {
            this(customerId, customerFrom, customerTo, billingOfficeId, departmentId, delinquentOnly, minDaysOverdue, from, asOf, consolidated, null);
        }

        String scope() {
            var s = departmentScope == null || departmentScope.isBlank() ? "BOTH" : departmentScope.trim().toUpperCase(java.util.Locale.ROOT);
            if (!SCOPES.contains(s)) {
                throw new Errors.RuleViolation("INVALID_SCOPE", "A department covers BOTH its internal accounts and the bills it raised, INTERNAL or RAISED");
            }
            return s;
        }

        static Query of(BillingStatements.StatementQuery q) {
            return new Query(q.customerId(), q.customerFrom(), q.customerTo(), q.orgUnitId(), null, q.delinquentOnly(), q.minDaysOverdue(), null, q.asOf(),
                    q.consolidated());
        }
    }

    record OpenBill(String billNo, String account, LocalDate billDate, LocalDate dueDate, String particulars, BigDecimal total, BigDecimal paid,
            BigDecimal balance, long daysOverdue) {
    }

    /** One line of the period's activity: a charge (bill, debit note, voided payment) or a credit (payment, credit note, cancellation). */
    record Activity(LocalDate date, String kind, String reference, String account, String description, BigDecimal charges, BigDecimal credits,
            BigDecimal balance) {
    }

    record Aging(BigDecimal current, BigDecimal days1to30, BigDecimal days31to60, BigDecimal days61to90, BigDecimal over90, BigDecimal total) {
    }

    /** One account of a consolidated statement (TOR 16.3) with its own figures for the period. */
    record AccountTotal(String customerNo, String name, BigDecimal opening, BigDecimal charges, BigDecimal credits, BigDecimal balance, BigDecimal overdue) {
    }

    record Statement(UUID customerId, String customerNo, String customerName, String customerType, String internalOffice, String address, String tin,
            LocalDate from, LocalDate asOf, String scope, BigDecimal openingBalance, List<Activity> activity, BigDecimal totalCharges,
            BigDecimal totalCredits, BigDecimal closingBalance, List<OpenBill> openBills, Aging aging, List<AccountTotal> accounts, BigDecimal balance,
            BigDecimal overdue, BigDecimal current, long maxDaysOverdue, String collectionInstructions) {
    }

    /** A dated change to one bill's balance. */
    private record Event(LocalDate date, int order, long billId, String kind, String reference, String description, BigDecimal amount, String group) {
    }

    private record BillRow(long id, String billNo, long customerId, LocalDate billDate, LocalDate dueDate, String particulars, BigDecimal total,
            String status, long orgUnitId, LocalDate cancelledOn, String cancelReason, String debitNoteNo, String debitNoteOn, String fundCode) {
    }

    @Transactional(readOnly = true)
    public List<Statement> statements(Query q) {
        // only the bills of the reader's offices and funds are stated (Inc 165)
        return compute(q, access.requireAny(Bill.READ));
    }

    /** The statements without the reader's permission check: for the monthly e-mail run, which acts for no one. */
    @Transactional(readOnly = true)
    List<Statement> compute(Query q) {
        return compute(q, ph.gov.pcso.fas.shared.security.DataScope.all());
    }

    private List<Statement> compute(Query q, ph.gov.pcso.fas.shared.security.DataScope visible) {
        var to = q.asOf() == null ? clock.today() : q.asOf();
        var from = q.from() == null ? to.withDayOfMonth(1) : q.from();
        if (from.isAfter(to)) {
            throw new Errors.RuleViolation("PERIOD_INVALID", "The period starts after the statement date");
        }
        var min = q.minDaysOverdue() == null ? 1 : Math.max(1, q.minDaysOverdue());
        var where = new ArrayList<String>();
        var params = new LinkedHashMap<String, Object>();
        if (q.customerId() != null) {
            var c = customers.findByPublicId(q.customerId()).orElseThrow(() -> new Errors.NotFound("Customer"));
            where.add("c.id = :c");
            params.put("c", c.getId());
        }
        if (q.customerFrom() != null && !q.customerFrom().isBlank()) {
            where.add("c.customer_no >= :from");
            params.put("from", q.customerFrom().trim().toUpperCase(Locale.ROOT));
        }
        if (q.customerTo() != null && !q.customerTo().isBlank()) {
            where.add("c.customer_no <= :to");
            params.put("to", q.customerTo().trim().toUpperCase(Locale.ROOT));
        }
        Long office = null;
        if (q.billingOfficeId() != null) {
            office = org.unitOn(q.billingOfficeId(), to).orElseThrow(() -> new Errors.NotFound("Office")).id();
            where.add("EXISTS (SELECT 1 FROM bill.billing_statement b WHERE b.customer_id = c.id AND b.org_unit_id = :unit)");
            params.put("unit", office);
        }
        OrgDirectory.UnitRef department = null;
        var scope = q.scope();
        var internalToo = !"RAISED".equals(scope);
        var raisedToo = !"INTERNAL".equals(scope);
        if (q.departmentId() != null) {
            department = org.unitOn(q.departmentId(), to).orElseThrow(() -> new Errors.NotFound("Department"));
            where.add("(c.org_unit_id IS NOT NULL OR EXISTS (SELECT 1 FROM bill.billing_statement b WHERE b.customer_id = c.id))");
        }
        if (q.consolidated()) {
            where.add("c.parent_id IS NULL");
        }
        var targets = jdbc.sql("SELECT c.id FROM bill.customer c" + (where.isEmpty() ? "" : " WHERE " + String.join(" AND ", where)) + " ORDER BY c.customer_no")
                .params(params).query(Long.class).list();
        var inDepartment = new HashMap<Long, Boolean>();
        var dept = department;
        java.util.function.LongPredicate within = unit -> dept == null
                || inDepartment.computeIfAbsent(unit, u -> org.selfAndAncestorsOn(u, to).contains(dept.id()));
        var out = new ArrayList<Statement>();
        for (var id : targets) {
            var c = customers.findById(id).orElseThrow();
            var members = new ArrayList<Customer>();
            members.add(c);
            if (q.consolidated()) {
                jdbc.sql("SELECT id FROM bill.customer WHERE parent_id = :p ORDER BY customer_no").param("p", id).query(Long.class).list()
                        .forEach(m -> members.add(customers.findById(m).orElseThrow()));
            }
            // the bills in scope: with a department, all bills of its internal customers, and the bills its offices raised for others
            var wholeAccount = new HashSet<Long>();
            for (var m : members) {
                if (dept != null && internalToo && m.getOrgUnitId() != null && within.test(m.getOrgUnitId())) {
                    wholeAccount.add(m.getId());
                }
            }
            var officeId = office;
            var bills = bills(members.stream().map(Customer::getId).toList(), to).stream()
                    .filter(b -> officeId == null || b.orgUnitId() == officeId)
                    .filter(b -> visible.allows(b.orgUnitId(), b.fundCode()))
                    .filter(b -> dept == null || wholeAccount.contains(b.customerId()) || (raisedToo && within.test(b.orgUnitId()))).toList();
            if (dept != null && bills.isEmpty() && wholeAccount.isEmpty()) {
                continue;
            }
            var st = statement(c, members, bills, from, to, min, scope(dept, office, wholeAccount.contains(c.getId())));
            if (q.delinquentOnly() && st.overdue().signum() == 0) {
                continue;
            }
            // with several customers, those with nothing to state are left out
            if (q.customerId() == null && st.activity().isEmpty() && st.openingBalance().signum() == 0 && st.closingBalance().signum() == 0) {
                continue;
            }
            out.add(st);
        }
        out.sort(Comparator.comparing(Statement::customerNo));
        return out;
    }

    private String scope(OrgDirectory.UnitRef dept, Long office, boolean internal) {
        if (dept != null) {
            return internal ? "Internal customer of " + dept.name() : "Bills raised by " + dept.name() + " and its sub-offices";
        }
        if (office != null) {
            return "Bills raised by " + org.unit(office).map(OrgDirectory.UnitRef::name).orElse("the office");
        }
        return null;
    }

    private List<BillRow> bills(List<Long> customerIds, LocalDate to) {
        return jdbc.sql("""
                SELECT b.id, b.bill_no, b.customer_id, b.bill_date, b.due_date, b.particulars, b.total, b.status, b.org_unit_id,
                       CASE WHEN b.status = 'CANCELLED' THEN COALESCE(j.posting_date, b.bill_date) END, b.cancel_reason,
                       dn.note_no, ob.bill_no, b.fund_code
                FROM bill.billing_statement b
                LEFT JOIN acct.journal j ON j.public_id = b.cancel_journal_id
                LEFT JOIN bill.adjustment_note dn ON dn.debit_bill_id = b.id
                LEFT JOIN bill.billing_statement ob ON ob.id = dn.bill_id
                WHERE b.customer_id IN (:ids) AND b.bill_no IS NOT NULL AND b.status <> 'DRAFT' AND b.bill_date <= :to
                ORDER BY b.bill_date, b.bill_no""").param("ids", customerIds).param("to", to)
                .query((rs, n) -> new BillRow(rs.getLong(1), rs.getString(2), rs.getLong(3), rs.getObject(4, LocalDate.class), rs.getObject(5, LocalDate.class),
                        rs.getString(6), rs.getBigDecimal(7).setScale(2), rs.getString(8), rs.getLong(9), rs.getObject(10, LocalDate.class), rs.getString(11),
                        rs.getString(12), rs.getString(13), rs.getString(14)))
                .list();
    }

    private List<Event> events(List<Long> customerIds, Map<Long, BillRow> bills, LocalDate to) {
        var out = new ArrayList<Event>();
        for (var b : bills.values()) {
            var text = b.debitNoteNo() == null ? b.particulars() : "Debit note " + b.debitNoteNo() + " on bill " + b.debitNoteOn();
            out.add(new Event(b.billDate(), 0, b.id(), b.debitNoteNo() == null ? "Bill" : "Debit note", b.billNo(), text, b.total(), "B" + b.id()));
            if (b.cancelledOn() != null && !b.cancelledOn().isAfter(to)) {
                out.add(new Event(b.cancelledOn(), 3, b.id(), "Bill cancelled", b.billNo(), "Cancelled" + (b.cancelReason() == null ? "" : ": " + b.cancelReason()),
                        b.total().negate(), "X" + b.id()));
            }
        }
        if (bills.isEmpty()) {
            return out;
        }
        jdbc.sql("""
                SELECT a.bill_id, p.id, p.payment_date, p.method, p.reference_no, p.status, COALESCE(vj.posting_date, CAST(d.voided_at AS DATE), p.payment_date),
                       d.doc_no, SUM(a.amount)
                FROM bill.payment_application a JOIN bill.payment p ON p.id = a.payment_id
                LEFT JOIN bill.e_document d ON d.payment_id = p.id
                LEFT JOIN acct.journal vj ON vj.public_id = p.void_journal_id
                WHERE p.customer_id IN (:ids) AND p.payment_date <= :to
                GROUP BY a.bill_id, p.id, p.payment_date, p.method, p.reference_no, p.status, vj.posting_date, d.voided_at, d.doc_no""")
                .param("ids", customerIds).param("to", to).query(rs -> {
                    var billId = rs.getLong(1);
                    if (!bills.containsKey(billId)) {
                        return;
                    }
                    var paymentId = rs.getLong(2);
                    var method = words(rs.getString(4));
                    var ref = rs.getString(8) != null ? rs.getString(8) : rs.getString(5);
                    var text = method + (rs.getString(5) == null ? "" : " " + rs.getString(5));
                    var amount = rs.getBigDecimal(9).setScale(2);
                    out.add(new Event(rs.getObject(3, LocalDate.class), 1, billId, "Payment", ref, text, amount.negate(), "P" + paymentId));
                    var voidedOn = rs.getObject(7, LocalDate.class);
                    if ("VOIDED".equals(rs.getString(6)) && !voidedOn.isAfter(to)) {
                        out.add(new Event(voidedOn, 4, billId, "Payment voided", ref, "Payment " + ref + " voided", amount, "V" + paymentId));
                    }
                });
        jdbc.sql("""
                SELECT n.bill_id, n.id, n.note_no, n.note_date, n.total, n.reason FROM bill.adjustment_note n
                WHERE n.customer_id IN (:ids) AND n.kind = 'CREDIT' AND n.status = 'APPROVED' AND n.note_date <= :to""")
                .param("ids", customerIds).param("to", to).query(rs -> {
                    var billId = rs.getLong(1);
                    if (bills.containsKey(billId)) {
                        out.add(new Event(rs.getObject(4, LocalDate.class), 2, billId, "Credit note", rs.getString(3), "Credit note on bill "
                                + bills.get(billId).billNo() + ": " + rs.getString(6), rs.getBigDecimal(5).setScale(2).negate(), "N" + rs.getLong(2)));
                    }
                });
        out.sort(Comparator.comparing(Event::date).thenComparing(Event::order).thenComparing(Event::reference, Comparator.nullsFirst(Comparator.naturalOrder())));
        return out;
    }

    private Statement statement(Customer c, List<Customer> members, List<BillRow> rows, LocalDate from, LocalDate to, int min, String scope) {
        var byId = new LinkedHashMap<Long, BillRow>();
        rows.forEach(b -> byId.put(b.id(), b));
        var accountNo = new HashMap<Long, String>();
        members.forEach(m -> accountNo.put(m.getId(), m.getCustomerNo()));
        var events = events(members.stream().map(Customer::getId).toList(), byId, to);
        var opening = BigDecimal.ZERO.setScale(2);
        var balanceByBill = new HashMap<Long, BigDecimal>();
        var openingByAccount = new HashMap<Long, BigDecimal>();
        var charges = new HashMap<Long, BigDecimal>();
        var credits = new HashMap<Long, BigDecimal>();
        // the period's lines: one per payment (over the bills it paid), one per other event
        var lines = new LinkedHashMap<String, Object[]>();
        for (var e : events) {
            balanceByBill.merge(e.billId(), e.amount(), BigDecimal::add);
            var customer = byId.get(e.billId()).customerId();
            if (e.date().isBefore(from)) {
                opening = opening.add(e.amount());
                openingByAccount.merge(customer, e.amount(), BigDecimal::add);
                continue;
            }
            (e.amount().signum() >= 0 ? charges : credits).merge(customer, e.amount().abs(), BigDecimal::add);
            var line = lines.computeIfAbsent(e.group(), k -> new Object[] {e, BigDecimal.ZERO, customer});
            line[1] = ((BigDecimal) line[1]).add(e.amount());
        }
        var activity = new ArrayList<Activity>();
        var running = opening;
        BigDecimal totalCharges = BigDecimal.ZERO.setScale(2), totalCredits = BigDecimal.ZERO.setScale(2);
        for (var line : lines.values()) {
            var e = (Event) line[0];
            var amount = (BigDecimal) line[1];
            running = running.add(amount);
            var charge = amount.signum() >= 0 ? amount : BigDecimal.ZERO.setScale(2);
            var credit = amount.signum() < 0 ? amount.negate() : BigDecimal.ZERO.setScale(2);
            totalCharges = totalCharges.add(charge);
            totalCredits = totalCredits.add(credit);
            activity.add(new Activity(e.date(), e.kind(), e.reference(), accountNo.get((Long) line[2]), e.description(), charge, credit, running));
        }
        var open = new ArrayList<OpenBill>();
        BigDecimal current = BigDecimal.ZERO.setScale(2), d30 = current, d60 = current, d90 = current, over = current, overdue = current;
        long maxDays = 0;
        var overdueByAccount = new HashMap<Long, BigDecimal>();
        for (var b : byId.values()) {
            var balance = balanceByBill.getOrDefault(b.id(), BigDecimal.ZERO).setScale(2);
            if (balance.signum() == 0) {
                continue;
            }
            var days = Math.max(0, ChronoUnit.DAYS.between(b.dueDate(), to));
            open.add(new OpenBill(b.billNo(), accountNo.get(b.customerId()), b.billDate(), b.dueDate(), b.particulars(), b.total(), b.total().subtract(balance),
                    balance, days));
            if (days == 0) {
                current = current.add(balance);
            } else if (days <= 30) {
                d30 = d30.add(balance);
            } else if (days <= 60) {
                d60 = d60.add(balance);
            } else if (days <= 90) {
                d90 = d90.add(balance);
            } else {
                over = over.add(balance);
            }
            if (days >= min) {
                overdue = overdue.add(balance);
                overdueByAccount.merge(b.customerId(), balance, BigDecimal::add);
            }
            maxDays = Math.max(maxDays, days);
        }
        open.sort(Comparator.comparing(OpenBill::dueDate).thenComparing(OpenBill::billNo));
        var balance = open.stream().map(OpenBill::balance).reduce(BigDecimal.ZERO.setScale(2), BigDecimal::add);
        if (balance.compareTo(running) != 0) {
            throw new IllegalStateException("Statement of " + c.getCustomerNo() + " does not balance: " + running + " carried forward, " + balance + " open");
        }
        var zero = BigDecimal.ZERO.setScale(2);
        var accounts = members.size() == 1 ? List.<AccountTotal>of() : members.stream().map(m -> {
            var o = openingByAccount.getOrDefault(m.getId(), zero).setScale(2);
            var ch = charges.getOrDefault(m.getId(), zero).setScale(2);
            var cr = credits.getOrDefault(m.getId(), zero).setScale(2);
            return new AccountTotal(m.getCustomerNo(), m.getName(), o, ch, cr, o.add(ch).subtract(cr), overdueByAccount.getOrDefault(m.getId(), zero).setScale(2));
        }).toList();
        var instructions = c.getCollectionInstructions() != null && !c.getCollectionInstructions().isBlank() ? c.getCollectionInstructions().strip()
                : settings.collectionInstructions(to).orElse(null);
        var internalOffice = c.getOrgUnitId() == null ? null : org.unit(c.getOrgUnitId()).map(OrgDirectory.UnitRef::name).orElse(null);
        return new Statement(c.getPublicId(), c.getCustomerNo(), c.getName(), c.getCustomerType(), internalOffice, c.getAddress(), c.getTin(), from, to, scope,
                opening, activity, totalCharges, totalCredits, running, open, new Aging(current, d30, d60, d90, over, balance), accounts, balance, overdue,
                balance.subtract(overdue), maxDays, instructions);
    }

    /** "BANK_TRANSFER" → "Bank transfer". */
    static String words(String code) {
        if (code == null || code.isBlank()) {
            return "";
        }
        var s = code.replace('_', ' ').toLowerCase(Locale.ROOT);
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
