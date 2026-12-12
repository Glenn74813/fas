package ph.gov.pcso.fas.fixedassets.internal;

import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.shared.reporting.NoteSchedule;

/**
 * The depreciation policy of each approved property class, for the accounting-policies note (PAS 16 ¶73(a)-(c);
 * PAS 38 ¶118): kind, method, useful life and residual value. Depreciation is straight-line from the month of
 * acquisition when acquired on or before the 15th, else the next month (GAM Vol. I ch. 10).
 */
@Component
class UsefulLives implements NoteSchedule {

    private final JdbcClient jdbc;

    UsefulLives(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String code() {
        return "PPE_USEFUL_LIVES";
    }

    @Override
    public String title() {
        return "Property classes: useful lives and residual values (PAS 16, PAS 38)";
    }

    @Override
    public String permission() {
        return Fa.READ;
    }

    @Override
    public List<String> columns() {
        return List.of("Class", "Kind", "Method", "Useful life", "Residual value");
    }

    @Override
    @Transactional(readOnly = true)
    public List<List<String>> rows(LocalDate asOf) {
        return jdbc.sql("""
                SELECT name, kind, depreciable, useful_life_months, residual_percent FROM fa.asset_class WHERE status = 'ACTIVE' ORDER BY kind, name""")
                .query((rs, n) -> {
                    var kind = switch (rs.getString(2)) {
                        case "INTANGIBLE" -> "Intangible asset";
                        case "SEMI_EXPENDABLE" -> "Semi-expendable (expensed on issue)";
                        default -> "Property, plant and equipment";
                    };
                    var months = rs.getObject(4) == null ? null : rs.getInt(4);
                    var residual = rs.getBigDecimal(5);
                    if (!rs.getBoolean(3) || months == null) {
                        return List.of(rs.getString(1), kind, "Not depreciated", "", "");
                    }
                    var life = months % 12 == 0 ? (months / 12) + " years" : months + " months";
                    return List.of(rs.getString(1), kind, "INTANGIBLE".equals(rs.getString(2)) ? "Straight-line amortization" : "Straight-line", life,
                            residual == null ? "" : residual.stripTrailingZeros().toPlainString() + "% of cost");
                }).list();
    }
}
