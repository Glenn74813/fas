package ph.gov.pcso.fas.cashmanagement.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.accountspayable.DisbursementApi;

/**
 * The balance of a petty cash fund as of any date and upon each replenishment (TOR 17.2). The cash on hand per books
 * on a date is the imprest less what the vouchers dated on or before it have taken out and not yet had back: the cash
 * given on an advance until it is liquidated, then its receipts; a voucher stops counting on the day it is cancelled
 * or the check replenishing it is released. Being worked out from the dates kept on each voucher (replenished_on,
 * liquidated_on, cancelled_on), a past date gives the balance as it stood then, not as the vouchers stand today.
 */
@Component
class PettyCashBalances {

    private static final ZoneId MANILA = ZoneId.of("Asia/Manila");

    record ReplenishmentView(UUID id, UUID dvId, String dvNo, String dvStatus, LocalDate requestedOn, BigDecimal imprest, BigDecimal balanceBefore,
            BigDecimal amount, BigDecimal balanceAfter, BigDecimal advancesOut, int voucherCount, BigDecimal cashCounted, BigDecimal countVariance,
            String countNote, String status, LocalDate releasedOn, BigDecimal balanceReleased) {
    }

    /** The parts of the balance on a date. */
    record Parts(LocalDate established, BigDecimal imprest, BigDecimal advancesOut, BigDecimal awaitingReplenishment, BigDecimal inReplenishment,
            int vouchersOut, int overdueAdvances) {

        BigDecimal unreplenished() {
            return advancesOut.add(awaitingReplenishment);
        }

        BigDecimal balance() {
            return imprest.subtract(unreplenished());
        }
    }

    private final JdbcClient jdbc;
    private final PettyCashReplenishmentRepository replenishments;
    private final DisbursementApi disbursements;
    private final PettyCashRules rules;

    PettyCashBalances(JdbcClient jdbc, PettyCashReplenishmentRepository replenishments, DisbursementApi disbursements, PettyCashRules rules) {
        this.jdbc = jdbc;
        this.replenishments = replenishments;
        this.disbursements = disbursements;
        this.rules = rules;
    }

    /**
     * The fund holds its imprest from the earlier of the day its setting up was approved and its first voucher (vouchers
     * recorded for days before the approval), until then nothing; a fund not approved holds nothing.
     */
    Parts on(PettyCashFund f, LocalDate d) {
        return on(f, d, false);
    }

    /** {@code paying}: for a voucher being paid on {@code d}, which itself makes the fund hold its imprest from then. */
    Parts on(PettyCashFund f, LocalDate d, boolean paying) {
        var established = established(f);
        var holds = established != null && (paying || !established.isAfter(d));
        var imprest = holds ? f.getImprestAmount() : BigDecimal.ZERO;
        var days = rules.liquidation(d).liquidateWithinDays();
        var overdueBefore = days == null ? LocalDate.of(1900, 1, 1) : d.minusDays(days);
        return jdbc.sql("""
                SELECT COALESCE(SUM(CASE WHEN v.liquidated_on IS NULL OR v.liquidated_on > :d THEN v.amount ELSE 0 END), 0),
                       COALESCE(SUM(CASE WHEN v.liquidated_on <= :d THEN v.expense_total ELSE 0 END), 0),
                       COALESCE(SUM(CASE WHEN v.liquidated_on <= :d AND r.requested_on <= :d THEN v.expense_total ELSE 0 END), 0),
                       COUNT(v.id),
                       COALESCE(SUM(CASE WHEN v.kind = 'ADVANCE' AND (v.liquidated_on IS NULL OR v.liquidated_on > :d) AND v.pcv_date < :cut
                                         THEN 1 ELSE 0 END), 0)
                FROM cash.petty_cash_voucher v LEFT JOIN cash.petty_cash_replenishment r ON r.dv_id = v.replenishment_dv
                WHERE v.fund_id = :f AND v.pcv_date <= :d
                  AND NOT (v.status = 'CANCELLED' AND (v.cancelled_on IS NULL OR v.cancelled_on <= :d))
                  AND NOT (v.status = 'REPLENISHED' AND (v.replenished_on IS NULL OR v.replenished_on <= :d))""")
                .param("f", f.getId()).param("d", d).param("cut", overdueBefore)
                .query((rs, n) -> new Parts(established, money(imprest), money(rs.getBigDecimal(1)), money(rs.getBigDecimal(2)), money(rs.getBigDecimal(3)),
                        rs.getInt(4), rs.getInt(5)))
                .single();
    }

    LocalDate established(PettyCashFund f) {
        if (!f.active() && !"CLOSED".equals(f.getStatus())) {
            return null;
        }
        var approved = jdbc.sql("SELECT COALESCE(approved_at, created_at) FROM cash.petty_cash_fund WHERE id = :f").param("f", f.getId())
                .query(LocalDateTime.class).single();
        var date = approved.atZone(ZoneId.of("UTC")).withZoneSameInstant(MANILA).toLocalDate();
        var first = jdbc.sql("SELECT MIN(pcv_date) FROM cash.petty_cash_voucher WHERE fund_id = :f").param("f", f.getId())
                .query(LocalDate.class).optional().orElse(null);
        return first != null && first.isBefore(date) ? first : date;
    }

    /** The cash on hand at or below which the fund is due for replenishment (setting cash.petty-cash-liquidation), or null. */
    BigDecimal replenishAt(PettyCashFund f, LocalDate d) {
        var pct = rules.liquidation(d).replenishAtPercent();
        return pct == null ? null : f.getImprestAmount().multiply(pct).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
    }

    List<ReplenishmentView> replenishments(PettyCashFund f) {
        return replenishments.findByFundIdOrderByRequestedOnDescIdDesc(f.getId()).stream().map(this::view).toList();
    }

    ReplenishmentView view(PettyCashReplenishment r) {
        var dv = disbursements.find(r.getDvId());
        return new ReplenishmentView(r.getPublicId(), r.getDvId(), dv.map(DisbursementApi.Payable::dvNo).orElse(null),
                dv.map(DisbursementApi.Payable::status).orElse(null), r.getRequestedOn(), money(r.getImprest()), money(r.getBalanceBefore()),
                money(r.getAmount()), money(r.getBalanceAfter()), money(r.getAdvancesOut()), r.getVoucherCount(), money(r.getCashCounted()),
                money(r.getCountVariance()), r.getCountNote(), r.getStatus(), r.getReleasedOn(), money(r.getBalanceReleased()));
    }

    static BigDecimal money(BigDecimal v) {
        return v == null ? null : v.setScale(2, RoundingMode.HALF_UP);
    }
}
