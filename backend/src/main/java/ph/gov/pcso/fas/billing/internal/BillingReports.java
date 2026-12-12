package ph.gov.pcso.fas.billing.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.notifications.NotificationApi;
import ph.gov.pcso.fas.shared.context.RequestContext;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Billing reports: each customer's bills, payments and e-documents (TOR 26.5.2), the cashier's lookup by customer
 * name, number, telephone, address or document number (TOR 26.1.3), ageing of unpaid bills, and the daily notice of
 * overdue bills to the billing officers (TOR 26.7.2).
 */
@Service
class BillingReports {

    private final CustomerRepository customers;
    private final BillingStatementRepository bills;
    private final PaymentRepository payments;
    private final EDocumentRepository edocs;
    private final BillService billing;
    private final PaymentService payment;
    private final NotificationApi notifications;
    private final UserDirectory users;
    private final AccessGuard access;
    private final BusinessClock clock;
    private final boolean scheduling;

    private final ph.gov.pcso.fas.organization.ReportingDimensions dimensions;

    BillingReports(CustomerRepository customers, BillingStatementRepository bills, PaymentRepository payments, EDocumentRepository edocs, BillService billing,
            PaymentService payment, NotificationApi notifications, UserDirectory users, AccessGuard access, BusinessClock clock,
            @Value("${fas.scheduling.enabled:true}") boolean scheduling, ph.gov.pcso.fas.organization.ReportingDimensions dimensions) {
        this.dimensions = dimensions;
        this.customers = customers;
        this.bills = bills;
        this.payments = payments;
        this.edocs = edocs;
        this.billing = billing;
        this.payment = payment;
        this.notifications = notifications;
        this.users = users;
        this.access = access;
        this.clock = clock;
        this.scheduling = scheduling;
    }

    record Ledger(MasterService.CustomerView customer, List<BillService.BillView> bills, List<PaymentService.PaymentView> payments,
            List<PaymentService.EDocumentView> documents, BigDecimal balance, BigDecimal advances) {
    }

    @Transactional(readOnly = true)
    public Ledger ledger(UUID customerId) {
        access.require(Bill.READ);
        var c = customers.findByPublicId(customerId).orElseThrow(() -> new Errors.NotFound("Customer"));
        var bs = bills.search(c.getId(), null).stream().map(billing::view).toList();
        var ps = payments.findByCustomerIdOrderByPaymentDateAsc(c.getId()).stream().map(payment::view).toList();
        var ds = edocs.search(c.getId()).stream().map(payment::documentView).toList();
        var balance = bills.search(c.getId(), null).stream().filter(BillingStatement::open).map(BillingStatement::balance).reduce(BigDecimal.ZERO, BigDecimal::add);
        var advances = payments.findByCustomerIdOrderByPaymentDateAsc(c.getId()).stream().filter(p -> p.getStatus() == Payment.Status.RECORDED)
                .map(Payment::getUnapplied).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new Ledger(MasterService.view(c), bs, ps, ds, balance, advances);
    }

    record Lookup(List<MasterService.CustomerView> customers, List<BillService.BillView> bills, List<PaymentService.EDocumentView> documents) {
    }

    /** One box for the cashier: customers by name, number, TIN, phone or address, and bills or e-documents by number. */
    @Transactional(readOnly = true)
    public Lookup lookup(String q) {
        access.require(Bill.READ);
        if (q == null || q.isBlank()) {
            return new Lookup(List.of(), List.of(), List.of());
        }
        var text = q.trim();
        var cs = customers.search("%" + text.toLowerCase(Locale.ROOT) + "%").stream().limit(50).map(MasterService::view).toList();
        var bs = bills.findByBillNo(text.toUpperCase(Locale.ROOT)).map(billing::view).map(List::of).orElse(List.of());
        var ds = edocs.search(null).stream().filter(d -> d.getDocNo().equalsIgnoreCase(text)).map(payment::documentView).toList();
        return new Lookup(cs, bs, ds);
    }

    record AgingRow(String billNo, String customerNo, String customerName, LocalDate billDate, LocalDate dueDate, long daysPastDue, String bucket,
            BigDecimal balance, String fundCode) {
    }

    record Aging(LocalDate asOf, List<AgingRow> rows, Map<String, BigDecimal> totals) {
    }

    /** Unpaid bills by days past due: current, 1–30, 31–60, 61–90, over 90 (or the limits given). */
    @Transactional(readOnly = true)
    public Aging aging(LocalDate asOf, List<Integer> limits) {
        return aging(asOf, limits, null);
    }

    /** As above, for the offices under a unit of a reporting dimension (TOR 1.2). */
    @Transactional(readOnly = true)
    public Aging aging(LocalDate asOf, List<Integer> limits, java.util.UUID dimensionUnitId) {
        return aging(asOf, limits, dimensionUnitId, null);
    }

    /** With the basis of the grouping (TOR 1.4): the structure as it stood on {@code asOf}, or as it stands now. */
    @Transactional(readOnly = true)
    public Aging aging(LocalDate asOf, List<Integer> limits, java.util.UUID dimensionUnitId, String dimensionAsOf) {
        access.require(Bill.READ);
        var date = asOf == null ? clock.today() : asOf;
        var by = dimensions.filter(dimensionUnitId, dimensionAsOf, date);
        var bounds = limits == null || limits.isEmpty() ? List.of(30, 60, 90) : limits.stream().sorted().toList();
        var totals = new LinkedHashMap<String, BigDecimal>();
        totals.put("current", BigDecimal.ZERO);
        var lower = 1;
        for (var b : bounds) {
            totals.put(lower + "-" + b, BigDecimal.ZERO);
            lower = b + 1;
        }
        totals.put("over " + bounds.get(bounds.size() - 1), BigDecimal.ZERO);
        var rows = new ArrayList<AgingRow>();
        for (var b : bills.open()) {
            if (b.getBillDate().isAfter(date) || !by.includes(b.getOrgUnitId())) {
                continue;
            }
            var days = Math.max(0, ChronoUnit.DAYS.between(b.getDueDate(), date));
            var bucket = days == 0 ? "current" : null;
            var lo = 1;
            for (var limit : bounds) {
                if (bucket == null && days <= limit) {
                    bucket = lo + "-" + limit;
                }
                lo = limit + 1;
            }
            if (bucket == null) {
                bucket = "over " + bounds.get(bounds.size() - 1);
            }
            var c = customers.findById(b.getCustomerId()).orElseThrow();
            rows.add(new AgingRow(b.getBillNo(), c.getCustomerNo(), c.getName(), b.getBillDate(), b.getDueDate(), days, bucket, b.balance(), b.getFundCode()));
            totals.merge(bucket, b.balance(), BigDecimal::add);
        }
        return new Aging(date, rows, totals);
    }

    @Scheduled(cron = "${fas.billing.overdue-cron:0 0 7 * * *}", zone = "Asia/Manila")
    void scheduled() {
        if (!scheduling) {
            return;
        }
        RequestContext.set(RequestContext.system("billing-overdue"));
        try {
            remindOverdue();
        } finally {
            RequestContext.clear();
        }
    }

    /** Tells the billing officers, once a day, which bills are past due and unpaid (TOR 26.7.2). Returns how many. */
    @Transactional
    public int remindOverdue() {
        var today = clock.today();
        var overdue = bills.open().stream().filter(b -> b.getDueDate().isBefore(today) && !today.equals(b.getLastRemindedOn())).toList();
        if (overdue.isEmpty()) {
            return 0;
        }
        var total = overdue.stream().map(BillingStatement::balance).reduce(BigDecimal.ZERO, BigDecimal::add);
        var list = String.join(", ", overdue.stream().limit(10).map(BillingStatement::getBillNo).toList()) + (overdue.size() > 10 ? ", …" : "");
        for (var u : users.holders(Bill.CREATE, AccessGuard.Scope.ANY)) {
            notifications.notify(new NotificationApi.Notice(u.id(), "BILLING", overdue.size() + " overdue bill(s), " + total.setScale(2) + " unpaid",
                    "Past due and unpaid: " + list, "/billing?tab=aging"));
        }
        overdue.forEach(b -> b.reminded(today));
        return overdue.size();
    }
}
