package ph.gov.pcso.fas.billing.internal;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.documents.ReportDocuments;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The statement of account (TOR 16.2, 16.3) printed through PCSO's approved template, one statement a page: the
 * balance brought forward, the period's bills, payments, voids, credit and debit notes and cancellations with a running
 * balance, the open bills with their days overdue, the aging, the accounts of a consolidated customer and how to pay,
 * with a remittance stub. The ref is a customer's ID (its statement, with its accounts) or {@code batch} (every customer
 * the filters select); either may end in {@code @YYYY-MM-DD}, the statement date, so each date's statement is its own
 * original. Parameters: asOf, from, customerFrom, customerTo, departmentId, orgUnitId (billing office), delinquentOnly,
 * minDaysOverdue, consolidated.
 */
@Component
class AccountStatementDocuments extends ReportDocuments {

    static final String TYPE = "ACCOUNT_STATEMENT";

    private static final List<String> TOP = List.of("title", "sellerName", "sellerAddress", "sellerTin", "asOf", "periodLabel", "selection", "count",
            "hasStatements");
    private static final List<String> STATEMENT = List.of("customerNo", "customerName", "customerType", "address", "tin", "internalOffice", "hasInternalOffice",
            "scope", "hasScope", "openingBalance", "totalCharges", "totalCredits", "closingBalance", "hasActivity",
            "rows[date, kind, reference, account, description, charges, credits, balance]",
            "openBills[billNo, account, billDate, dueDate, particulars, total, paid, balance, daysOverdue]", "hasOpenBills", "agingCurrent", "aging1to30",
            "aging31to60", "aging61to90", "agingOver90", "agingTotal", "isConsolidated", "accounts[customerNo, name, opening, charges, credits, balance, overdue]",
            "amountDue", "overdue", "maxDaysOverdue", "isOverdue", "collectionInstructions", "hasCollectionInstructions");

    private final BillingStatements statements;
    private final BillSettings settings;
    private final OrgDirectory org;
    private final BusinessClock clock;

    AccountStatementDocuments(BillingStatements statements, BillSettings settings, OrgDirectory org, BusinessClock clock) {
        this.statements = statements;
        this.settings = settings;
        this.org = org;
        this.clock = clock;
    }

    @Override
    protected LocalDate today() {
        return clock.today();
    }

    @Override
    protected List<Report> reports() {
        var fields = new ArrayList<>(TOP);
        fields.add("groups[" + String.join(", ", STATEMENT) + "]");
        return List.of(new Report(TYPE, "Statement of account", "a customer's ID (with its accounts) or batch; @YYYY-MM-DD may follow (the statement date)",
                fields, this::fill));
    }

    /** The preview: one statement with two lines of each list. */
    @Override
    public Map<String, Object> sample(String documentType) {
        if (!TYPE.equals(documentType)) {
            return Map.of();
        }
        var m = sampleOf(TOP);
        m.put("groups", List.of(sampleOf(STATEMENT)));
        return m;
    }

    private Map<String, Object> fill(Request r) {
        var ref = r.ref();
        var at = ref.indexOf('@');
        var asOf = date(r.param("asOf"));
        if (at >= 0) {
            asOf = date(ref.substring(at + 1));
            ref = ref.substring(0, at).trim();
        }
        if (asOf == null) {
            asOf = r.today();
        }
        var from = date(r.param("from"));
        UUID customer = null;
        if (!ref.equalsIgnoreCase("batch")) {
            customer = new Request(ref, Map.of(), r.today()).id("Customer");
        }
        var consolidated = r.param("consolidated") == null ? customer != null : Boolean.parseBoolean(r.param("consolidated"));
        var delinquent = Boolean.parseBoolean(r.param("delinquentOnly"));
        Integer minDays = null;
        if (r.param("minDaysOverdue") != null) {
            try {
                minDays = Integer.valueOf(r.param("minDaysOverdue"));
            } catch (NumberFormatException e) {
                throw new Errors.RuleViolation("DAYS_INVALID", "Give the days overdue as a whole number");
            }
        }
        var department = uuid(r.param("departmentId"), "Department");
        var office = uuid(r.param("orgUnitId"), "Office");
        var q = new AccountStatements.Query(customer, r.param("customerFrom"), r.param("customerTo"), office, department, delinquent, minDays, from, asOf,
                consolidated, r.param("departmentScope"));
        var list = statements.statements(q);
        var m = new HashMap<String, Object>();
        var seller = settings.seller(asOf).orElse(null);
        m.put("title", "STATEMENT OF ACCOUNT");
        m.put("sellerName", seller == null ? "" : text(seller.name()));
        m.put("sellerAddress", seller == null ? "" : text(seller.address()));
        m.put("sellerTin", seller == null ? "" : text(seller.tin()));
        m.put("asOf", date(asOf));
        var start = from == null ? asOf.withDayOfMonth(1) : from;
        m.put("periodLabel", periodLabel(new LocalDate[] {start, asOf}));
        m.put("selection", selection(q, asOf));
        m.put("count", String.valueOf(list.size()));
        m.put("hasStatements", !list.isEmpty());
        m.put("groups", list.stream().map(this::statement).toList());
        m.put(DOCUMENT_DATE, asOf);
        return m;
    }

    private Map<String, Object> statement(AccountStatements.Statement s) {
        // the activity first: the electronic (CSV) copy lists each customer's lines
        var m = new LinkedHashMap<String, Object>();
        m.put("customerNo", s.customerNo());
        m.put("customerName", s.customerName());
        m.put("rows", s.activity().stream().map(a -> row("date", date(a.date()), "kind", a.kind(), "reference", text(a.reference()), "account", text(a.account()),
                "description", text(a.description()), "charges", amountOrBlank(a.charges()), "credits", amountOrBlank(a.credits()), "balance",
                amount(a.balance()))).toList());
        m.put("customerType", words(s.customerType()));
        m.put("address", text(s.address()));
        m.put("tin", text(s.tin()));
        m.put("internalOffice", text(s.internalOffice()));
        m.put("hasInternalOffice", s.internalOffice() != null);
        m.put("scope", text(s.scope()));
        m.put("hasScope", s.scope() != null);
        m.put("openingBalance", amount(s.openingBalance()));
        m.put("totalCharges", amount(s.totalCharges()));
        m.put("totalCredits", amount(s.totalCredits()));
        m.put("closingBalance", amount(s.closingBalance()));
        m.put("hasActivity", !s.activity().isEmpty());
        m.put("openBills", s.openBills().stream().map(b -> row("billNo", b.billNo(), "account", text(b.account()), "billDate", date(b.billDate()), "dueDate",
                date(b.dueDate()), "particulars", text(b.particulars()), "total", amount(b.total()), "paid", amountOrBlank(b.paid()), "balance", amount(b.balance()),
                "daysOverdue", b.daysOverdue() == 0 ? "" : String.valueOf(b.daysOverdue()))).toList());
        m.put("hasOpenBills", !s.openBills().isEmpty());
        m.put("agingCurrent", amount(s.aging().current()));
        m.put("aging1to30", amount(s.aging().days1to30()));
        m.put("aging31to60", amount(s.aging().days31to60()));
        m.put("aging61to90", amount(s.aging().days61to90()));
        m.put("agingOver90", amount(s.aging().over90()));
        m.put("agingTotal", amount(s.aging().total()));
        m.put("isConsolidated", !s.accounts().isEmpty());
        m.put("accounts", s.accounts().stream().map(a -> row("customerNo", a.customerNo(), "name", a.name(), "opening", amount(a.opening()), "charges",
                amountOrBlank(a.charges()), "credits", amountOrBlank(a.credits()), "balance", amount(a.balance()), "overdue", amountOrBlank(a.overdue()))).toList());
        m.put("amountDue", amount(s.balance()));
        m.put("overdue", amount(s.overdue()));
        m.put("maxDaysOverdue", String.valueOf(s.maxDaysOverdue()));
        m.put("isOverdue", s.overdue().signum() > 0);
        m.put("collectionInstructions", text(s.collectionInstructions()));
        m.put("hasCollectionInstructions", s.collectionInstructions() != null && !s.collectionInstructions().isBlank());
        return m;
    }

    /** The filters in words, printed under the title of a batch. */
    private String selection(AccountStatements.Query q, LocalDate on) {
        var parts = new ArrayList<String>();
        if (q.customerId() == null) {
            var from = q.customerFrom() == null ? null : q.customerFrom().trim();
            var to = q.customerTo() == null ? null : q.customerTo().trim();
            if (from != null || to != null) {
                parts.add("Customers " + (from == null ? "up" : "from " + from) + (to == null ? " onwards" : " to " + to));
            } else {
                parts.add("All customers");
            }
        }
        if (q.departmentId() != null) {
            parts.add("Department: " + org.unitOn(q.departmentId(), on).map(OrgDirectory.UnitRef::name).orElse("") + " and its sub-offices"
                    + switch (q.scope()) {
                        case "INTERNAL" -> " (its own accounts as internal customer)";
                        case "RAISED" -> " (the bills it raised)";
                        default -> " (its own accounts and the bills it raised)";
                    });
        }
        if (q.billingOfficeId() != null) {
            parts.add("Billing office: " + org.unitOn(q.billingOfficeId(), on).map(OrgDirectory.UnitRef::name).orElse(""));
        }
        if (q.delinquentOnly()) {
            var days = q.minDaysOverdue() == null ? 1 : Math.max(1, q.minDaysOverdue());
            parts.add("Delinquent accounts only (overdue " + days + (days == 1 ? " day" : " days") + " or more)");
        }
        if (q.consolidated()) {
            parts.add("Accounts consolidated under their customer");
        }
        return String.join(" · ", parts);
    }

    private static LocalDate date(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(s.trim());
        } catch (DateTimeParseException e) {
            throw new Errors.RuleViolation("DATE_INVALID", "Give the date as YYYY-MM-DD: " + s);
        }
    }

    private static UUID uuid(String s, String what) {
        if (s == null || s.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(s.trim());
        } catch (IllegalArgumentException e) {
            throw new Errors.NotFound(what + " " + s);
        }
    }
}
