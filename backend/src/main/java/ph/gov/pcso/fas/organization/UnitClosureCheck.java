package ph.gov.pcso.fas.organization;

import java.math.BigDecimal;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * What a financial unit still holds in one module, so it is not closed while it does (TOR 1.3, 1.6): balances in the
 * general ledger, documents still open, property, agents, warehouses, bank accounts and funds. Each module that keeps
 * records by office lists its own; a unit is closed only when no module lists anything.
 */
public interface UnitClosureCheck {

    /**
     * One kind of holding: where it is ({@code area}, e.g. "General ledger"), what it is, how many, their amount if any,
     * and what to do about it.
     */
    record Holding(String area, String what, long count, BigDecimal amount, String action) {
    }

    /** What the unit ({@code org.org_unit.id}) still holds here; empty when nothing. */
    List<Holding> holdings(long orgUnitId);

    /**
     * One holding from a query that takes the unit as {@code :u} and returns a count and an amount (or NULL); added to
     * {@code out} only when the count is not zero.
     */
    static void add(List<Holding> out, JdbcClient jdbc, String area, String what, String sql, long orgUnitId, String action) {
        jdbc.sql(sql).param("u", orgUnitId).query((rs, n) -> new Holding(area, what, rs.getLong(1),
                rs.getMetaData().getColumnCount() > 1 ? rs.getBigDecimal(2) : null, action)).optional()
                .filter(h -> h.count() > 0).ifPresent(out::add);
    }
}
