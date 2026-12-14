package ph.gov.pcso.fas.cashmanagement.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.documents.SupportingDocumentPolicy;
import ph.gov.pcso.fas.documents.SupportingDocumentsApi;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Petty cash processing (TOR 13.1, 13.8(4)): the scanned receipts and other supporting documents of each Petty Cash
 * Voucher, and the schedule of processed petty cash fund: every replenishment of the period (its disbursement voucher)
 * with the vouchers it reimbursed, their accounts, amounts (an advance's receipts once liquidated, TOR 17.1) and
 * documents, and the vouchers still to be replenished.
 */
@Service
class PettyCashProcessing {

    record VoucherRow(UUID pcvId, String pcvNo, LocalDate pcvDate, String payee, String purpose, String accountCode, BigDecimal amount, String status,
            int documents) {
    }

    record AccountTotal(String accountCode, long vouchers, BigDecimal amount) {
    }

    /** One replenishment: its disbursement voucher, the vouchers it reimbursed, by account. */
    record Replenishment(String fundCode, String fundName, UUID dvId, String dvNo, LocalDate dvDate, String dvStatus, LocalDate paidOn,
            List<VoucherRow> vouchers, List<AccountTotal> byAccount, BigDecimal total) {
    }

    record Unreplenished(String fundCode, String fundName, List<VoucherRow> vouchers, BigDecimal total) {
    }

    record Schedule(LocalDate from, LocalDate to, String fundCode, List<Replenishment> replenishments, List<Unreplenished> pending, BigDecimal processed,
            BigDecimal awaiting) {
    }

    private final JdbcClient jdbc;
    private final SupportingDocumentsApi supporting;
    private final AccessGuard access;
    private final BusinessClock clock;

    PettyCashProcessing(JdbcClient jdbc, SupportingDocumentsApi supporting, AccessGuard access, BusinessClock clock) {
        this.jdbc = jdbc;
        this.supporting = supporting;
        this.access = access;
        this.clock = clock;
    }

    private record Raw(String fundCode, String fundName, UUID pcvId, String pcvNo, LocalDate pcvDate, String payee, String purpose, String account,
            BigDecimal amount, String status, UUID dvId, String dvNo, LocalDate dvDate, String dvStatus, LocalDate paidOn) {
    }

    /** {@code fundCode}: a petty cash fund's code, or null for all. Replenishments whose voucher is dated in the period. */
    @Transactional(readOnly = true)
    public Schedule schedule(LocalDate from, LocalDate to, String fundCode) {
        var scopes = List.of(access.scopeOf(PettyCashService.MANAGE), access.scopeOf(CollectionService.REPORT), access.scopeOf("ap:dv:read"));
        if (scopes.stream().allMatch(ph.gov.pcso.fas.shared.security.DataScope::isEmpty)) {
            throw new Errors.Forbidden("You may not see the petty cash schedules");
        }
        // the funds of the offices any of the three permissions reaches (Inc 164)
        var filters = new ArrayList<ph.gov.pcso.fas.shared.security.OfficeFilter>();
        for (int i = 0; i < scopes.size(); i++) {
            filters.add(ph.gov.pcso.fas.shared.security.OfficeFilter.of(scopes.get(i), "pf.org_unit_id", "pf.fund_code", "pcs" + i));
        }
        var office = "(" + String.join(" OR ", filters.stream().map(ph.gov.pcso.fas.shared.security.OfficeFilter::sql).toList()) + ")";
        var params = new java.util.HashMap<String, Object>();
        filters.forEach(x -> params.putAll(x.params()));
        var t = to == null ? clock.today() : to;
        var f = from == null ? t.withDayOfMonth(1) : from;
        if (f.isAfter(t)) {
            throw new Errors.RuleViolation("PERIOD_INVALID", "The period starts after it ends");
        }
        var fund = fundCode == null || fundCode.isBlank() ? null : fundCode.trim();
        var rows = jdbc.sql("""
                SELECT pf.code, pf.name, v.public_id, v.pcv_no, v.pcv_date, v.payee, v.purpose, v.account_code, COALESCE(v.expense_total, v.amount), v.status,
                       dv.public_id, dv.dv_no, dv.dv_date, dv.status, CAST(DATEADD(HOUR, 8, dv.paid_at) AS DATE)
                FROM cash.petty_cash_voucher v JOIN cash.petty_cash_fund pf ON pf.id = v.fund_id
                LEFT JOIN ap.disbursement_voucher dv ON dv.public_id = v.replenishment_dv
                WHERE v.status <> 'CANCELLED' AND (:fund IS NULL OR pf.code = :fund) AND\s""" + office + """
                  AND ((v.replenishment_dv IS NOT NULL AND dv.dv_date BETWEEN :f AND :t) OR (v.status = 'ISSUED' AND v.pcv_date <= :t))
                ORDER BY pf.code, dv.dv_date, dv.dv_no, v.pcv_date, v.pcv_no""").params(params).param("fund", fund).param("f", f).param("t", t)
                .query((rs, n) -> new Raw(rs.getString(1), rs.getString(2), UUID.fromString(rs.getString(3)), rs.getString(4), rs.getObject(5, LocalDate.class),
                        rs.getString(6), rs.getString(7), rs.getString(8), money(rs.getBigDecimal(9)), rs.getString(10),
                        rs.getString(11) == null ? null : UUID.fromString(rs.getString(11)), rs.getString(12), rs.getObject(13, LocalDate.class),
                        rs.getString(14), rs.getObject(15, LocalDate.class)))
                .list();
        var groups = new LinkedHashMap<String, List<Raw>>();
        var pending = new LinkedHashMap<String, List<Raw>>();
        for (var r : rows) {
            if (r.dvId() != null) {
                groups.computeIfAbsent(r.fundCode() + "|" + r.dvId(), k -> new ArrayList<>()).add(r);
            } else {
                pending.computeIfAbsent(r.fundCode(), k -> new ArrayList<>()).add(r);
            }
        }
        var reps = new ArrayList<Replenishment>();
        for (var g : groups.values()) {
            var first = g.get(0);
            var vs = g.stream().map(this::row).toList();
            var byAccount = new LinkedHashMap<String, AccountTotal>();
            for (var v : vs) {
                byAccount.merge(v.accountCode(), new AccountTotal(v.accountCode(), 1, v.amount()),
                        (a, b) -> new AccountTotal(a.accountCode(), a.vouchers() + 1, a.amount().add(b.amount())));
            }
            reps.add(new Replenishment(first.fundCode(), first.fundName(), first.dvId(), first.dvNo(), first.dvDate(), first.dvStatus(), first.paidOn(), vs,
                    new ArrayList<>(byAccount.values()), sum(vs)));
        }
        var waiting = pending.values().stream().map(g -> {
            var vs = g.stream().map(this::row).toList();
            return new Unreplenished(g.get(0).fundCode(), g.get(0).fundName(), vs, sum(vs));
        }).toList();
        return new Schedule(f, t, fund, reps, waiting, reps.stream().map(Replenishment::total).reduce(BigDecimal.ZERO.setScale(2), BigDecimal::add),
                waiting.stream().map(Unreplenished::total).reduce(BigDecimal.ZERO.setScale(2), BigDecimal::add));
    }

    private VoucherRow row(Raw r) {
        return new VoucherRow(r.pcvId(), r.pcvNo(), r.pcvDate(), r.payee(), r.purpose(), r.account(), r.amount(), r.status(),
                supporting.count(PettyCashVoucherDocuments.OWNER, r.pcvId().toString()));
    }

    private static BigDecimal sum(List<VoucherRow> vs) {
        return vs.stream().map(VoucherRow::amount).reduce(BigDecimal.ZERO.setScale(2), BigDecimal::add);
    }

    private static BigDecimal money(BigDecimal v) {
        return v == null ? BigDecimal.ZERO.setScale(2) : v.setScale(2, RoundingMode.HALF_UP);
    }
}

/**
 * The scanned receipts and supporting documents of a Petty Cash Voucher (TOR 13.1; PD 1445 s.4(6)): added by the
 * custodian who issues vouchers until the voucher is replenished; seen by custodians, fund managers, the cash reports
 * and AP (who replenish the fund).
 */
@Component
class PettyCashVoucherDocuments implements SupportingDocumentPolicy {

    static final String OWNER = "PETTY_CASH_VOUCHER";

    private final JdbcClient jdbc;
    private final AccessGuard access;

    PettyCashVoucherDocuments(JdbcClient jdbc, AccessGuard access) {
        this.jdbc = jdbc;
        this.access = access;
    }

    @Override
    public String ownerType() {
        return OWNER;
    }

    @Override
    public String ownerName() {
        return "Petty cash voucher";
    }

    /** The voucher's status and its fund's office and fund, which the access checks go by (Inc 164). */
    private record Owner(String status, AccessGuard.Scope scope) {
    }

    private Owner owner(String ref) {
        UUID id;
        try {
            id = UUID.fromString(ref);
        } catch (IllegalArgumentException e) {
            throw new Errors.NotFound("Petty cash voucher");
        }
        return jdbc.sql("SELECT v.status, f.org_unit_id, f.fund_code FROM cash.petty_cash_voucher v JOIN cash.petty_cash_fund f ON f.id = v.fund_id WHERE v.public_id = :id")
                .param("id", id).query((rs, n) -> new Owner(rs.getString(1), AccessGuard.Scope.of(rs.getLong(2), rs.getString(3)))).optional()
                .orElseThrow(() -> new Errors.NotFound("Petty cash voucher"));
    }

    @Override
    public boolean canRead(String ownerRef) {
        var o = owner(ownerRef);
        return access.can(PettyCashService.ISSUE, o.scope()) || access.can(PettyCashService.MANAGE, o.scope())
                || access.can(CollectionService.REPORT, o.scope()) || access.can("ap:dv:read", o.scope());
    }

    @Override
    public boolean canAttach(String ownerRef) {
        var o = owner(ownerRef);
        return (o.status().equals("ISSUED") || o.status().equals("REPLENISHMENT_PENDING")) && access.can(PettyCashService.ISSUE, o.scope());
    }
}

@RestController
@RequestMapping("/api/v1/cash/petty-cash")
class PettyCashProcessingController {

    private final PettyCashProcessing processing;

    PettyCashProcessingController(PettyCashProcessing processing) {
        this.processing = processing;
    }

    @GetMapping("/processed-schedule")
    public PettyCashProcessing.Schedule schedule(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) String fund) {
        return processing.schedule(from, to, fund);
    }
}
