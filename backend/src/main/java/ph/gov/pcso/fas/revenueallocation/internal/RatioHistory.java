package ph.gov.pcso.fas.revenueallocation.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.UserDirectory;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;

/**
 * The history of a game's allocation ratios (TOR 19.10, 19.13): each span of dates the same ratios were in force,
 * from the approved versions of {@code rev.allocation-rules}, with who proposed and approved the change and why.
 * Versions that left the game's ratios as they were extend the span before them.
 */
@Service
class RatioHistory {

    private final GameRepository games;
    private final ConfigLookup config;
    private final ObjectMapper mapper;
    private final UserDirectory users;
    private final AccessGuard access;

    RatioHistory(GameRepository games, ConfigLookup config, ObjectMapper mapper, UserDirectory users, AccessGuard access) {
        this.games = games;
        this.config = config;
        this.mapper = mapper;
        this.users = users;
        this.access = access;
    }

    record Span(LocalDate effectiveFrom, LocalDate effectiveTo, boolean defaultRatios, String rounding, String deductionsBorneBy,
            List<GameService.ShareView> shares, String basis, String proposedBy, String approvedBy, Instant approvedAt, String reason,
            UUID versionId) {
    }

    record History(String gameCode, String gameName, List<Span> spans) {
    }

    @Transactional(readOnly = true)
    public History history(UUID gameId) {
        access.requireAny(GameService.READ); // reference for every office
        var game = games.findByPublicId(gameId).orElseThrow(() -> new Errors.NotFound("Game"));
        var spans = new ArrayList<Span>();
        AllocationRules.Rule last = null;
        for (var v : config.approvedHistory(RevSettings.RULES, "")) {
            var rule = RevSettings.ruleFor(AllocationRules.parse(v.value(), mapper, new ArrayList<>()), game.getCode()).orElse(null);
            if (rule == null) {
                last = null;
                continue;
            }
            if (last != null && same(last, rule) && !spans.isEmpty() && contiguous(spans.get(spans.size() - 1), v.effectiveFrom())) {
                var p = spans.remove(spans.size() - 1);
                spans.add(new Span(p.effectiveFrom(), v.effectiveTo(), p.defaultRatios(), p.rounding(), p.deductionsBorneBy(), p.shares(), p.basis(),
                        p.proposedBy(), p.approvedBy(), p.approvedAt(), p.reason(), p.versionId()));
                continue;
            }
            spans.add(new Span(v.effectiveFrom(), v.effectiveTo(), AllocationRules.ANY_GAME.equals(rule.game().trim()), rule.rounding(),
                    rule.deductionsBorneBy(), rule.shares().stream().map(s -> new GameService.ShareView(s.fund(), s.category(), s.rate())).toList(),
                    rule.basis(), name(v.proposedBy()), v.approvedBy() == null ? null : name(v.approvedBy()), v.approvedAt(), v.reason(), v.versionId()));
            last = rule;
        }
        return new History(game.getCode(), game.getName(), spans.reversed());
    }

    private static boolean contiguous(Span previous, LocalDate from) {
        return previous.effectiveTo() == null || !previous.effectiveTo().plusDays(1).isBefore(from);
    }

    private static boolean same(AllocationRules.Rule a, AllocationRules.Rule b) {
        if (!Objects.equals(a.rounding(), b.rounding()) || !Objects.equals(a.deductionsBorneBy(), b.deductionsBorneBy())
                || !Objects.equals(a.basis(), b.basis()) || a.shares().size() != b.shares().size()) {
            return false;
        }
        for (int i = 0; i < a.shares().size(); i++) {
            var x = a.shares().get(i);
            var y = b.shares().get(i);
            if (!x.key().toUpperCase(Locale.ROOT).equals(y.key().toUpperCase(Locale.ROOT)) || x.rate().compareTo(y.rate()) != 0) {
                return false;
            }
        }
        return true;
    }

    private String name(long userId) {
        return users.find(userId).map(UserDirectory.UserRef::displayName).orElse("Unknown user");
    }
}
