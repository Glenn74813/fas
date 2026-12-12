package ph.gov.pcso.fas.revenueallocation.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.cashmanagement.GameFundRatios;

/** The revenue allocation rules in force, per game and fund, for cash management's breakdown of transfers (TOR 10.1.15). */
@Component
class GameFundRatiosAdapter implements GameFundRatios {

    private final RevSettings settings;
    private final GameRepository games;

    GameFundRatiosAdapter(RevSettings settings, GameRepository games) {
        this.settings = settings;
        this.games = games;
    }

    @Override
    @Transactional(readOnly = true)
    public List<GameRatio> ratios(LocalDate date) {
        var known = new LinkedHashMap<String, Game>();
        games.findAllByOrderByCodeAsc().forEach(g -> known.put(g.getCode().toUpperCase(Locale.ROOT), g));
        return settings.rules(date).stream().map(r -> {
            var shares = new LinkedHashMap<String, BigDecimal>();
            r.shares().forEach(s -> shares.merge(s.fund().trim().toUpperCase(Locale.ROOT), s.rate(), BigDecimal::add));
            var g = known.get(r.game().trim().toUpperCase(Locale.ROOT));
            var any = AllocationRules.ANY_GAME.equals(r.game().trim());
            return new GameRatio(r.game().trim(), any ? "Every other game" : g == null ? r.game().trim() : g.getName(), g == null ? null : g.getProductLine(), shares, r.basis());
        }).toList();
    }
}
