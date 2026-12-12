package ph.gov.pcso.fas.financialreporting.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.shared.security.AccessGuard;

/**
 * Tax losses and credits carried to later years (PAS 12 ¶34-36, the deferred tax asset of unused tax losses and credits):
 * <ul>
 * <li><b>Net operating loss carry-over</b> (NOLCO; NIRC Sec. 34(D)(3), RR 14-2001): a year's net operating loss is
 * deducted from the taxable income of the next three consecutive years, oldest first; the three years keep running in a
 * year the corporation pays the minimum corporate income tax. Losses of 2020 and 2021 may be carried over for five
 * years (RA 11494, Bayanihan II, Sec. 4(bbbb); RR 25-2020).</li>
 * <li><b>Excess minimum corporate income tax</b> (NIRC Sec. 27(E)(2)): the MCIT paid over the regular tax is carried
 * forward and credited against the regular (normal) income tax of the next three years, oldest first, in a year the
 * regular tax is the higher.</li>
 * </ul>
 * A carry-over arises when its year's income tax is approved; its use is reserved when a later year's tax is prepared.
 */
@Component
class TaxCarryovers {

    /** One carry-over: what arose, what later years have used, and what is left. */
    record Carryover(long id, String kind, int yearNo, String fundCode, BigDecimal amount, BigDecimal used, BigDecimal remaining, int expiresYear,
            String status) {
    }

    /** A carry-over applied in a year: {@code amount} of {@code kind} of {@code yearNo}. */
    record Applied(long carryoverId, String kind, int yearNo, int expiresYear, BigDecimal amount) {
    }

    /**
     * The year's tax after the carry-overs: NOLCO applied to the taxable income, the regular tax on what is left, the
     * excess MCIT of earlier years credited against it, and what the year itself carries over.
     */
    record Result(BigDecimal nolcoApplied, BigDecimal netTaxable, BigDecimal regularTax, BigDecimal taxDue, BigDecimal mcitCredit, BigDecimal currentTax,
            BigDecimal newNolco, BigDecimal newExcessMcit, BigDecimal carryoverAsset, List<Applied> applied) {
    }

    private final JdbcClient jdbc;
    private final AccessGuard access;

    TaxCarryovers(JdbcClient jdbc, AccessGuard access) {
        this.jdbc = jdbc;
        this.access = access;
    }

    /** The last year a carry-over of {@code yearNo} may be used. */
    static int expires(String kind, int yearNo) {
        return "NOLCO".equals(kind) && (yearNo == 2020 || yearNo == 2021) ? yearNo + 5 : yearNo + 3;
    }

    /** Carry-overs of earlier, approved years of the fund still usable in {@code yearNo}, oldest first. */
    List<Carryover> available(String fund, int yearNo) {
        return all(fund).stream().filter(c -> "APPROVED".equals(c.status()) && c.yearNo() < yearNo && c.expiresYear() >= yearNo && c.remaining().signum() > 0)
                .toList();
    }

    private List<Carryover> all(String fund) {
        return jdbc.sql("""
                SELECT c.id, c.kind, c.year_no, c.fund_code, c.amount,
                       COALESCE((SELECT SUM(u.amount) FROM rpt.tax_carryover_use u JOIN rpt.income_tax t ON t.id = u.income_tax_id
                                 WHERE u.carryover_id = c.id AND t.status IN ('PENDING', 'APPROVED')), 0), c.expires_year, s.status
                FROM rpt.tax_carryover c JOIN rpt.income_tax s ON s.id = c.income_tax_id
                WHERE (:f IS NULL OR c.fund_code = :f) ORDER BY c.fund_code, c.kind, c.year_no""")
                .param("f", new org.springframework.jdbc.core.SqlParameterValue(java.sql.Types.NVARCHAR, fund))
                .query((rs, n) -> new Carryover(rs.getLong(1), rs.getString(2), rs.getInt(3), rs.getString(4), rs.getBigDecimal(5), rs.getBigDecimal(6),
                        rs.getBigDecimal(5).subtract(rs.getBigDecimal(6)), rs.getInt(7), rs.getString(8))).list();
    }

    /** Every carry-over, for the Income tax tab. */
    @Transactional(readOnly = true)
    public List<Carryover> list() {
        access.require(StatementService.READ);
        return all(null);
    }

    Result apply(int yearNo, String fund, BigDecimal taxable, BigDecimal grossIncome, BigDecimal rate, BigDecimal mcitRate) {
        var available = available(fund, yearNo);
        var applied = new ArrayList<Applied>();
        // NOLCO, oldest first, against positive taxable income
        var nolco = BigDecimal.ZERO.setScale(2);
        var left = taxable.max(BigDecimal.ZERO);
        for (var c : available) {
            if ("NOLCO".equals(c.kind()) && left.signum() > 0) {
                var use = c.remaining().min(left);
                applied.add(new Applied(c.id(), c.kind(), c.yearNo(), c.expiresYear(), use));
                nolco = nolco.add(use);
                left = left.subtract(use);
            }
        }
        var net = taxable.subtract(nolco).setScale(2, RoundingMode.HALF_UP);
        var regular = net.signum() > 0 ? net.multiply(rate).setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO.setScale(2);
        var minimum = grossIncome.signum() > 0 ? grossIncome.multiply(mcitRate).setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO.setScale(2);
        var due = regular.max(minimum);
        // excess MCIT of earlier years, credited against the regular tax in a year it is the higher
        var credit = BigDecimal.ZERO.setScale(2);
        if (regular.compareTo(minimum) >= 0) {
            var room = regular;
            for (var c : available) {
                if ("MCIT".equals(c.kind()) && room.signum() > 0) {
                    var use = c.remaining().min(room);
                    applied.add(new Applied(c.id(), c.kind(), c.yearNo(), c.expiresYear(), use));
                    credit = credit.add(use);
                    room = room.subtract(use);
                }
            }
        }
        var newNolco = taxable.signum() < 0 ? taxable.negate().setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO.setScale(2);
        var newMcit = minimum.compareTo(regular) > 0 ? minimum.subtract(regular) : BigDecimal.ZERO.setScale(2);
        // unused losses and credits still usable after this year: the deferred tax asset PAS 12 ¶34 allows if recovery is probable
        var nolcoLeft = newNolco;
        var mcitLeft = newMcit;
        for (var c : available) {
            if (c.expiresYear() > yearNo) {
                var used = applied.stream().filter(a -> a.carryoverId() == c.id()).map(Applied::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
                if ("NOLCO".equals(c.kind())) {
                    nolcoLeft = nolcoLeft.add(c.remaining().subtract(used));
                } else {
                    mcitLeft = mcitLeft.add(c.remaining().subtract(used));
                }
            }
        }
        var asset = nolcoLeft.multiply(rate).setScale(2, RoundingMode.HALF_UP).add(mcitLeft);
        return new Result(nolco, net, regular, due, credit, due.subtract(credit), newNolco, newMcit, asset, applied);
    }

    /** Keeps what the year carries over and reserves what it uses. */
    void record(long incomeTaxId, int yearNo, String fund, Result r) {
        for (var a : r.applied()) {
            jdbc.sql("INSERT INTO rpt.tax_carryover_use (carryover_id, income_tax_id, amount) VALUES (:c, :t, :a)").param("c", a.carryoverId())
                    .param("t", incomeTaxId).param("a", a.amount()).update();
        }
        if (r.newNolco().signum() > 0) {
            insert(incomeTaxId, "NOLCO", yearNo, fund, r.newNolco());
        }
        if (r.newExcessMcit().signum() > 0) {
            insert(incomeTaxId, "MCIT", yearNo, fund, r.newExcessMcit());
        }
    }

    private void insert(long incomeTaxId, String kind, int yearNo, String fund, BigDecimal amount) {
        jdbc.sql("""
                INSERT INTO rpt.tax_carryover (income_tax_id, kind, year_no, fund_code, amount, expires_year) VALUES (:t, :k, :y, :f, :a, :e)""")
                .param("t", incomeTaxId).param("k", kind).param("y", yearNo).param("f", fund).param("a", amount).param("e", expires(kind, yearNo)).update();
    }

    /** What a year's income tax applied of earlier carry-overs. */
    List<Applied> usedBy(long incomeTaxId) {
        return jdbc.sql("""
                SELECT c.id, c.kind, c.year_no, c.expires_year, u.amount FROM rpt.tax_carryover_use u JOIN rpt.tax_carryover c ON c.id = u.carryover_id
                WHERE u.income_tax_id = :t ORDER BY c.kind DESC, c.year_no""").param("t", incomeTaxId)
                .query((rs, n) -> new Applied(rs.getLong(1), rs.getString(2), rs.getInt(3), rs.getInt(4), rs.getBigDecimal(5))).list();
    }

    /** What a year's income tax carries over: NOLCO and excess MCIT. */
    BigDecimal arising(long incomeTaxId, String kind) {
        return jdbc.sql("SELECT COALESCE(SUM(amount), 0) FROM rpt.tax_carryover WHERE income_tax_id = :t AND kind = :k").param("t", incomeTaxId).param("k", kind)
                .query(BigDecimal.class).single().setScale(2, RoundingMode.HALF_UP);
    }
}

@RestController
class TaxCarryoverController {

    private final TaxCarryovers carryovers;

    TaxCarryoverController(TaxCarryovers carryovers) {
        this.carryovers = carryovers;
    }

    @GetMapping("/api/v1/reports/pfrs/tax-carryovers")
    public List<TaxCarryovers.Carryover> list() {
        return carryovers.list();
    }
}
