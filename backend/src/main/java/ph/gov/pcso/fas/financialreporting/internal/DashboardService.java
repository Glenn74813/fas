package ph.gov.pcso.fas.financialreporting.internal;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.reporting.DashboardFigure;
import ph.gov.pcso.fas.shared.reporting.DashboardTrend;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The role dashboards of the home page (MP-21-01): every figure the modules offer whose permission the user holds, so
 * the chief accountant, the AP clerk and the property officer each see their own. A figure that fails is left out.
 */
@Service
class DashboardService {

    private static final Logger log = LoggerFactory.getLogger(DashboardService.class);

    /** Months the home page charts cover, the current one last. */
    static final int TREND_MONTHS = 12;

    private final List<DashboardFigure> figures;
    private final List<DashboardTrend> trends;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;

    DashboardService(List<DashboardFigure> figures, List<DashboardTrend> trends, AccessGuard access, CurrentUser currentUser, BusinessClock clock) {
        this.figures = figures;
        this.trends = trends;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
    }

    record TrendPoint(String month, BigDecimal value) {
    }

    record TrendView(String code, String area, String label, String link, String kind, List<TrendPoint> points) {
    }

    record FigureView(String code, String area, String label, String link, BigDecimal value, String kind, String note, boolean attention) {
    }

    @Transactional(readOnly = true)
    public List<FigureView> mine() {
        currentUser.requireId();
        var today = clock.today();
        return figures.stream().filter(f -> access.can(f.permission(), AccessGuard.Scope.ANY))
                .sorted(Comparator.comparing(DashboardFigure::area).thenComparingInt(DashboardFigure::order)).map(f -> {
                    try {
                        var v = f.value(today);
                        return new FigureView(f.code(), f.area(), f.label(), f.link(), v.value(), v.kind().name(), v.note(), v.attention());
                    } catch (RuntimeException e) {
                        log.warn("Dashboard figure {} failed", f.code(), e);
                        return null;
                    }
                }).filter(java.util.Objects::nonNull).toList();
    }

    /** The monthly series of the home page charts the user may see, over the last {@link #TREND_MONTHS} months with empty months as zero. */
    @Transactional(readOnly = true)
    public List<TrendView> trends() {
        currentUser.requireId();
        var today = clock.today();
        var first = java.time.YearMonth.from(today).minusMonths(TREND_MONTHS - 1);
        return trends.stream().filter(t -> access.can(t.permission(), AccessGuard.Scope.ANY))
                .sorted(Comparator.comparingInt(DashboardTrend::order).thenComparing(DashboardTrend::code)).map(t -> {
                    try {
                        var m = t.monthly(first.atDay(1), today);
                        var points = java.util.stream.IntStream.range(0, TREND_MONTHS).mapToObj(first::plusMonths)
                                .map(ym -> new TrendPoint(ym.toString(), m.getOrDefault(ym, BigDecimal.ZERO).setScale(2, java.math.RoundingMode.HALF_UP)))
                                .toList();
                        return new TrendView(t.code(), t.area(), t.label(), t.link(), t.kind().name(), points);
                    } catch (RuntimeException e) {
                        log.warn("Dashboard trend {} failed", t.code(), e);
                        return null;
                    }
                }).filter(java.util.Objects::nonNull).toList();
    }
}

@RestController
class DashboardController {

    private final DashboardService dashboard;

    DashboardController(DashboardService dashboard) {
        this.dashboard = dashboard;
    }

    /** The figures of the signed-in user's role dashboards (MP-21-01). */
    @GetMapping("/api/v1/dashboard/figures")
    public List<DashboardService.FigureView> figures() {
        return dashboard.mine();
    }

    /** The monthly series of the signed-in user's home page charts (MP-21-01). */
    @GetMapping("/api/v1/dashboard/trends")
    public List<DashboardService.TrendView> trends() {
        return dashboard.trends();
    }
}
