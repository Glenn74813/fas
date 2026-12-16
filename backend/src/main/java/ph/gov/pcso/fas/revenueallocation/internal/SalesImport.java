package ph.gov.pcso.fas.revenueallocation.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.imports.ImportType;

/**
 * Sales upload, drawn and advance (TOR 25.1.1): one row per agency, game, sales date and draw date. A row whose draw
 * is after its sales date is an advance sale. Loaded only after a checker approves the file; then allocated and
 * posted all or nothing. The template is a proposed format until the systems provider's file is known (CL-069); the
 * provider's own file (demo layout, increment 181) is turned into this template by the provider-file upload.
 *
 * <p>Integrity checks of increment 181: the optional {@code sales_type} (DRAWN or ADVANCE, as the provider reports it)
 * must agree with the dates, and an advance sale's draw may be at most {@value #MAX_ADVANCE_KEY} days after the sales
 * date (demo {@value #DEMO_MAX_ADVANCE_DAYS} until PCSO approves its own).
 */
@Component
class SalesImport implements ImportType {

    static final String MAX_ADVANCE_KEY = "rev.advance-sales-max-days";
    static final int DEMO_MAX_ADVANCE_DAYS = 30;

    private final SalesService sales;
    private final org.springframework.jdbc.core.simple.JdbcClient jdbc;
    private final ph.gov.pcso.fas.systemconfiguration.ConfigLookup config;

    SalesImport(SalesService sales, org.springframework.jdbc.core.simple.JdbcClient jdbc, ph.gov.pcso.fas.systemconfiguration.ConfigLookup config) {
        this.sales = sales;
        this.jdbc = jdbc;
        this.config = config;
    }

    /** The approved limit for advance sales on the date, else the demo placeholder. */
    int maxAdvanceDays(LocalDate on) {
        return config.effective(MAX_ADVANCE_KEY, on).map(v -> {
            try {
                return Integer.parseInt(v.value().trim());
            } catch (NumberFormatException e) {
                return DEMO_MAX_ADVANCE_DAYS;
            }
        }).orElse(DEMO_MAX_ADVANCE_DAYS);
    }

    /** What the upload wrote, read back after commit (TOR 1.19). */
    @Override
    public java.util.Optional<Reconciliation> reconcile(String jobId) {
        return java.util.Optional.of(jdbc.sql("SELECT COUNT(*), COALESCE(SUM(gross_sales), 0) FROM rev.sales_line WHERE import_job = :j").param("j", jobId).query((rs, n) -> new Reconciliation(rs.getLong(1), rs.getBigDecimal(2))).single());
    }

    @Override
    public String code() {
        return "SALES";
    }

    @Override
    public String name() {
        return "Sales (drawn and advance)";
    }

    @Override
    public String requiredPermission() {
        return SalesService.UPLOAD;
    }

    @Override
    public List<Column> columns() {
        return List.of(
                new Column("business_date", true, ColumnType.DATE, 10, "Sales date"),
                new Column("draw_date", true, ColumnType.DATE, 10, "Draw the sales are for (later than the sales date for advance sales)"),
                new Column("game_code", true, ColumnType.CODE, 30, "FAS game code"),
                new Column("agency_code", true, ColumnType.CODE, 30, "Agency code"),
                new Column("gross_sales", true, ColumnType.DECIMAL, 20, "Gross sales"),
                new Column("deductions", false, ColumnType.DECIMAL, 20, "The agent's deductions as reported (e.g. commission); 0 if none"),
                new Column("net_due", false, ColumnType.DECIMAL, 20, "Net amount due from the agent; if given, must equal gross less deductions"),
                new Column("sales_type", false, ColumnType.CODE, 10,
                        "DRAWN (draw on the sales date) or ADVANCE (a later draw), as the provider reports it; checked against the dates"));
    }

    private static SalesService.SaleInput input(Map<String, String> r) {
        var deductions = r.getOrDefault("deductions", "");
        return new SalesService.SaleInput(LocalDate.parse(r.get("business_date")), LocalDate.parse(r.get("draw_date")), r.get("game_code"),
                r.get("agency_code"), new BigDecimal(r.get("gross_sales")), deductions.isEmpty() ? BigDecimal.ZERO : new BigDecimal(deductions));
    }

    @Override
    public List<String> validate(Map<String, String> row, ValidationContext ctx) {
        var in = input(row);
        var errors = new java.util.ArrayList<>(sales.problems(in));
        var net = row.getOrDefault("net_due", "");
        if (!net.isEmpty() && new BigDecimal(net).compareTo(in.gross().subtract(in.deductions())) != 0) {
            errors.add("net_due " + net + " is not gross sales less deductions (" + in.gross().subtract(in.deductions()).toPlainString() + ")");
        }
        if (in.businessDate().isAfter(ctx.today())) {
            errors.add("The sales date is in the future");
        }
        var type = row.getOrDefault("sales_type", "").toUpperCase(java.util.Locale.ROOT);
        var advance = in.drawDate().isAfter(in.businessDate());
        if (!type.isEmpty() && !type.equals("DRAWN") && !type.equals("ADVANCE")) {
            errors.add("Sales type is DRAWN or ADVANCE");
        } else if (type.equals("DRAWN") && advance) {
            errors.add("Reported as drawn sales but the draw (" + in.drawDate() + ") is after the sales date (an advance sale)");
        } else if (type.equals("ADVANCE") && !advance) {
            errors.add("Reported as advance sales but the draw is not after the sales date");
        }
        if (advance) {
            var max = maxAdvanceDays(in.businessDate());
            if (in.drawDate().isAfter(in.businessDate().plusDays(max))) {
                errors.add("An advance sale's draw may be at most " + max + " days after the sales date (" + MAX_ADVANCE_KEY + ")");
            }
        }
        return errors;
    }

    @Override
    public String duplicateKey(Map<String, String> row) {
        return String.join("|", row.get("agency_code").toUpperCase(java.util.Locale.ROOT), row.get("game_code").toUpperCase(java.util.Locale.ROOT),
                row.get("business_date"), row.get("draw_date"));
    }

    @Override
    public boolean alreadyCommitted(String key) {
        var p = key.split("\\|");
        return sales.exists(p[0], p[1], LocalDate.parse(p[2]), LocalDate.parse(p[3]));
    }

    @Override
    public Optional<String> controlTotalColumn() {
        return Optional.of("gross_sales");
    }

    @Override
    public void commit(List<Map<String, String>> rows, CommitContext ctx) {
        sales.allocate(rows.stream().map(SalesImport::input).toList(), ctx.jobId());
    }
}
