package ph.gov.pcso.fas.financialreporting.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.documents.DocumentFormat;
import ph.gov.pcso.fas.shared.reporting.MaturityProfile;
import ph.gov.pcso.fas.shared.reporting.NoteSchedule;

/**
 * Liquidity risk (PFRS 7 ¶39, B11-B11F): the undiscounted contractual cash flows of the financial liabilities, and of
 * the financial assets held to manage liquidity, in time bands by when they fall due, with the net gap of each band.
 * Each module that holds such items contributes a {@link MaturityProfile}.
 */
@Component
class LiquidityRisk implements NoteSchedule {

    static final List<String> BANDS = List.of("Due or on demand", "Up to 1 month", "1 to 3 months", "3 to 12 months", "1 to 5 years", "Over 5 years");

    private final List<MaturityProfile> profiles;

    LiquidityRisk(List<MaturityProfile> profiles) {
        this.profiles = profiles;
    }

    @Override
    public String code() {
        return "PFRS7_MATURITY_ANALYSIS";
    }

    @Override
    public String title() {
        return "Liquidity risk: maturity analysis of financial assets and liabilities (PFRS 7)";
    }

    @Override
    public String permission() {
        return StatementService.READ;
    }

    @Override
    public List<String> columns() {
        var c = new ArrayList<String>();
        c.add("Item");
        c.addAll(BANDS);
        c.add("Total");
        return c;
    }

    /** The band a flow due on {@code due} falls in, seen from {@code asOf}. */
    static int band(LocalDate asOf, LocalDate due) {
        if (!due.isAfter(asOf)) {
            return 0;
        }
        if (!due.isAfter(asOf.plusMonths(1))) {
            return 1;
        }
        if (!due.isAfter(asOf.plusMonths(3))) {
            return 2;
        }
        if (!due.isAfter(asOf.plusMonths(12))) {
            return 3;
        }
        return due.isAfter(asOf.plusYears(5)) ? 5 : 4;
    }

    @Override
    @Transactional(readOnly = true)
    public List<List<String>> rows(LocalDate asOf) {
        var liabilities = new LinkedHashMap<String, BigDecimal[]>();
        var assets = new LinkedHashMap<String, BigDecimal[]>();
        for (var p : profiles) {
            for (var f : p.flows(asOf)) {
                var row = (f.asset() ? assets : liabilities).computeIfAbsent(f.item(), k -> zeros());
                row[band(asOf, f.due())] = row[band(asOf, f.due())].add(f.amount());
            }
        }
        var out = new ArrayList<List<String>>();
        var totalL = zeros();
        var totalA = zeros();
        liabilities.forEach((item, v) -> {
            out.add(row("Liability: " + item, v));
            add(totalL, v);
        });
        out.add(row("Total financial liabilities", totalL));
        assets.forEach((item, v) -> {
            out.add(row("Asset: " + item, v));
            add(totalA, v);
        });
        out.add(row("Total financial assets", totalA));
        var gap = zeros();
        for (int i = 0; i < gap.length; i++) {
            gap[i] = totalA[i].subtract(totalL[i]);
        }
        out.add(row("Net liquidity gap", gap));
        return out;
    }

    private static BigDecimal[] zeros() {
        var z = new BigDecimal[BANDS.size()];
        java.util.Arrays.fill(z, BigDecimal.ZERO);
        return z;
    }

    private static void add(BigDecimal[] into, BigDecimal[] v) {
        for (int i = 0; i < into.length; i++) {
            into[i] = into[i].add(v[i]);
        }
    }

    private static List<String> row(String label, BigDecimal[] v) {
        var r = new ArrayList<String>();
        r.add(label);
        var total = BigDecimal.ZERO;
        for (var x : v) {
            r.add(DocumentFormat.amount(x));
            total = total.add(x);
        }
        r.add(DocumentFormat.amount(total));
        return r;
    }
}
