package ph.gov.pcso.fas.cashmanagement.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.documents.SupportingDocumentsApi;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Matching expenses to petty cash vouchers by their unique PCV number (TOR 17.1): a voucher found by its number with
 * the receipts recorded against it, what it gave out, what came back or was paid on top, and the replenishment that
 * reimbursed it; and for a fund and period, every voucher with its match: an advance still open (overdue past PCSO's
 * days to liquidate), matched to its receipts, in a replenishment, replenished, or a mismatch (receipts that do not add
 * up to what the voucher took out, or a replenishment that reimbursed another amount).
 */
@Service
class PettyCashMatching {

    /** OPEN_ADVANCE, OVERDUE_ADVANCE, MATCHED, IN_REPLENISHMENT, REPLENISHED, CANCELLED or MISMATCH. */
    record PcvMatch(UUID id, String pcvNo, String fundCode, String fundName, String kind, LocalDate pcvDate, String payee, String purpose,
            String accountCode, BigDecimal amount, String status, List<PettyCashService.ExpenseView> receipts, BigDecimal receiptsTotal,
            BigDecimal expenseTotal, BigDecimal refundAmount, BigDecimal additionalAmount, LocalDate liquidatedOn, String match, String mismatch,
            String replenishmentDvNo, BigDecimal replenishedAmount, LocalDate replenishedOn, int documents, long daysOpen) {
    }

    record MatchingReport(String fundCode, String fundName, LocalDate from, LocalDate to, List<PcvMatch> vouchers, BigDecimal paidOut,
            BigDecimal receipts, BigDecimal refunds, BigDecimal additional, BigDecimal openAdvances, int overdueAdvances, int mismatches,
            Integer liquidateWithinDays) {
    }

    private final PettyCashVoucherRepository vouchers;
    private final PettyCashFundRepository funds;
    private final PettyCashService service;
    private final PettyCashRules rules;
    private final SupportingDocumentsApi supporting;
    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final BusinessClock clock;

    PettyCashMatching(PettyCashVoucherRepository vouchers, PettyCashFundRepository funds, PettyCashService service, PettyCashRules rules,
            SupportingDocumentsApi supporting, JdbcClient jdbc, AccessGuard access, BusinessClock clock) {
        this.vouchers = vouchers;
        this.funds = funds;
        this.service = service;
        this.rules = rules;
        this.supporting = supporting;
        this.jdbc = jdbc;
        this.access = access;
        this.clock = clock;
    }

    /** The scopes of the permissions that read vouchers; 403 when none is held anywhere. */
    private List<ph.gov.pcso.fas.shared.security.DataScope> requireRead() {
        var scopes = List.of(access.scopeOf(CollectionService.REPORT), access.scopeOf(PettyCashService.MANAGE), access.scopeOf("ap:dv:read"));
        if (scopes.stream().allMatch(ph.gov.pcso.fas.shared.security.DataScope::isEmpty)) {
            throw new Errors.Forbidden("You may not see petty cash vouchers");
        }
        return scopes;
    }

    /** 404 unless one of the read permissions covers the fund's office and fund (Inc 164). */
    private void requireFund(List<ph.gov.pcso.fas.shared.security.DataScope> scopes, PettyCashFund f, String what) {
        if (scopes.stream().noneMatch(s -> s.allows(f.getOrgUnitId(), f.getFundCode()))) {
            throw access.outOfScope(CollectionService.REPORT, what);
        }
    }

    /** The voucher with this PCV number and what was matched to it. */
    @Transactional(readOnly = true)
    public PcvMatch byNumber(String pcvNo) {
        var scopes = requireRead();
        if (pcvNo == null || pcvNo.isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", "Enter the PCV number");
        }
        var v = vouchers.findByPcvNo(pcvNo.trim()).or(() -> vouchers.findByPcvNo(pcvNo.trim().toUpperCase()))
                .orElseThrow(() -> new Errors.NotFound("Petty cash voucher " + pcvNo.trim()));
        var fund = funds.findById(v.getFundId()).orElseThrow();
        requireFund(scopes, fund, "Petty cash voucher " + pcvNo.trim());
        return match(v, fund, clock.today(), rules.liquidation(clock.today()).liquidateWithinDays());
    }

    /** Every voucher of the fund dated in the period with its match. */
    @Transactional(readOnly = true)
    public MatchingReport report(UUID fundId, LocalDate from, LocalDate to) {
        var scopes = requireRead();
        var f = funds.findByPublicId(fundId).orElseThrow(() -> new Errors.NotFound("Petty cash fund"));
        requireFund(scopes, f, "Petty cash fund");
        var t = to == null ? clock.today() : to;
        var fr = from == null ? t.withDayOfMonth(1) : from;
        if (fr.isAfter(t)) {
            throw new Errors.RuleViolation("PERIOD_INVALID", "The period starts after it ends");
        }
        var days = rules.liquidation(clock.today()).liquidateWithinDays();
        var rows = new ArrayList<PcvMatch>();
        for (var v : vouchers.findByFundIdAndPcvDateBetweenOrderByPcvDateAscIdAsc(f.getId(), fr, t)) {
            rows.add(match(v, f, clock.today(), days));
        }
        var live = rows.stream().filter(r -> !"CANCELLED".equals(r.status())).toList();
        return new MatchingReport(f.getCode(), f.getName(), fr, t, rows, sum(live.stream().map(PcvMatch::amount).toList()),
                sum(live.stream().map(PcvMatch::receiptsTotal).toList()), sum(live.stream().map(PcvMatch::refundAmount).toList()),
                sum(live.stream().map(PcvMatch::additionalAmount).toList()),
                sum(live.stream().filter(r -> r.match().endsWith("ADVANCE")).map(PcvMatch::amount).toList()),
                (int) live.stream().filter(r -> "OVERDUE_ADVANCE".equals(r.match())).count(),
                (int) live.stream().filter(r -> "MISMATCH".equals(r.match())).count(), days);
    }

    private PcvMatch match(PettyCashVoucher v, PettyCashFund f, LocalDate today, Integer days) {
        var receipts = service.receipts(v);
        var receiptsTotal = sum(receipts.stream().map(PettyCashService.ExpenseView::amount).toList());
        var view = service.view(v);
        var replenished = v.getReplenishmentDv() == null ? null : jdbc.sql("""
                SELECT SUM(b.amount) FROM ap.dv_billing b JOIN ap.disbursement_voucher dv ON dv.id = b.dv_id
                WHERE dv.public_id = :dv AND b.invoice_no = :no""").param("dv", v.getReplenishmentDv().toString()).param("no", v.getPcvNo())
                .query(BigDecimal.class).optional().map(PettyCashBalances::money).orElse(null);
        String mismatch = null;
        if (v.liquidated() && receiptsTotal.compareTo(v.getExpenseTotal()) != 0) {
            mismatch = "The receipts total " + receiptsTotal.toPlainString() + ", not the " + PettyCashBalances.money(v.getExpenseTotal()).toPlainString()
                    + " the voucher spent";
        } else if (replenished != null && v.liquidated() && replenished.compareTo(v.getExpenseTotal()) != 0) {
            mismatch = "The replenishment reimbursed " + replenished.toPlainString() + ", not the " + PettyCashBalances.money(v.getExpenseTotal())
                    .toPlainString() + " of its receipts";
        }
        var open = v.getStatus() != PettyCashVoucher.Status.CANCELLED && !v.liquidated();
        String match;
        if (v.getStatus() == PettyCashVoucher.Status.CANCELLED) {
            match = "CANCELLED";
        } else if (mismatch != null) {
            match = "MISMATCH";
        } else if (open) {
            match = days != null && v.getPcvDate().plusDays(days).isBefore(today) ? "OVERDUE_ADVANCE" : "OPEN_ADVANCE";
        } else if (v.getStatus() == PettyCashVoucher.Status.REPLENISHED) {
            match = "REPLENISHED";
        } else if (v.getStatus() == PettyCashVoucher.Status.REPLENISHMENT_PENDING) {
            match = "IN_REPLENISHMENT";
        } else {
            match = "MATCHED";
        }
        var end = v.getReplenishedOn() != null ? v.getReplenishedOn() : v.getCancelledOn() != null ? v.getCancelledOn() : today;
        return new PcvMatch(v.getPublicId(), v.getPcvNo(), f.getCode(), f.getName(), v.getKind().name(), v.getPcvDate(), v.getPayee(), v.getPurpose(),
                v.getAccountCode(), PettyCashBalances.money(v.getAmount()), v.getStatus().name(), receipts, receiptsTotal, view.expenseTotal(),
                view.refundAmount(), view.additionalAmount(), v.getLiquidatedOn(), match, mismatch, view.replenishmentDvNo(), replenished,
                v.getReplenishedOn(), supporting.count(PettyCashVoucherDocuments.OWNER, v.getPublicId().toString()),
                ChronoUnit.DAYS.between(v.getPcvDate(), end));
    }

    private static BigDecimal sum(List<BigDecimal> xs) {
        return xs.stream().filter(java.util.Objects::nonNull).reduce(BigDecimal.ZERO.setScale(2), BigDecimal::add);
    }
}

/** Petty cash: receipts matched by PCV number (TOR 17.1), balances as of a date and upon replenishment (TOR 17.2). */
@RestController
@RequestMapping("/api/v1/cash/petty-cash")
class PettyCashController {

    private final PettyCashService service;
    private final PettyCashMatching matching;

    PettyCashController(PettyCashService service, PettyCashMatching matching) {
        this.service = service;
        this.matching = matching;
    }

    /** The voucher with this PCV number, its receipts and its replenishment. */
    @GetMapping("/vouchers/by-number")
    public PettyCashMatching.PcvMatch byNumber(@RequestParam String pcvNo) {
        return matching.byNumber(pcvNo);
    }

    /** The vouchers of a fund dated in the period, each matched to its receipts and replenishment. */
    @GetMapping("/funds/{id}/matching")
    public PettyCashMatching.MatchingReport matching(@PathVariable UUID id,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return matching.report(id, from, to);
    }

    record Liquidation(LocalDate liquidatedOn, @NotNull @Size(min = 1, max = 50) List<PettyCashService.ExpenseInput> receipts) {
    }

    /** Liquidates a cash advance with its receipts. */
    @PostMapping("/vouchers/{id}/liquidate")
    public PettyCashService.VoucherView liquidate(@PathVariable UUID id, @Valid @RequestBody Liquidation b) {
        return service.liquidate(id, b.liquidatedOn(), b.receipts());
    }

    /** What a replenishment requested today would be: the cash on hand, the vouchers, the amount and the balance upon it. */
    @GetMapping("/funds/{id}/replenishment-preview")
    public PettyCashService.ReplenishmentPreview preview(@PathVariable UUID id) {
        return service.replenishmentPreview(id);
    }

    /** The fund's replenishments, latest first, each with its computation. */
    @GetMapping("/funds/{id}/replenishments")
    public List<PettyCashBalances.ReplenishmentView> replenishments(@PathVariable UUID id) {
        return service.replenishments(id);
    }
}
