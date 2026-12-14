package ph.gov.pcso.fas.revenueallocation.internal;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/** PCSO games (TOR 19.4, 19.8). A new game takes part in allocation once PCSO approves its ratios in {@code rev.allocation-rules}. */
@Service
class GameService {

    static final String MANAGE = "rev:game:manage";
    static final String READ = "rev:report:read";
    static final String MODULE = "revenueallocation";
    private static final Pattern CODE = Pattern.compile("^[A-Z0-9][A-Z0-9_]{0,29}$");

    private final GameRepository games;
    private final RevSettings settings;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    GameService(GameRepository games, RevSettings settings, AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit) {
        this.games = games;
        this.settings = settings;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    record ShareView(String fund, String category, java.math.BigDecimal rate) {
    }

    record GameView(UUID id, String code, String name, String productLine, boolean active, String rounding, String deductionsBorneBy,
            List<ShareView> shares, String basis, boolean defaultRatios) {
    }

    @Transactional(readOnly = true)
    public List<GameView> list() {
        access.requireAny(READ); // games and their ratios: reference for every office
        var rules = settings.rules(clock.today());
        return games.findAllByOrderByCodeAsc().stream().map(g -> {
            var r = RevSettings.ruleFor(rules, g.getCode());
            return new GameView(g.getPublicId(), g.getCode(), g.getName(), g.getProductLine(), g.isActive(),
                    r.map(AllocationRules.Rule::rounding).orElse(null), r.map(AllocationRules.Rule::deductionsBorneBy).orElse(null),
                    r.map(x -> x.shares().stream().map(s -> new ShareView(s.fund(), s.category(), s.rate())).toList()).orElse(List.of()),
                    r.map(AllocationRules.Rule::basis).orElse(null), r.map(x -> AllocationRules.ANY_GAME.equals(x.game().trim())).orElse(false));
        }).toList();
    }

    @Transactional
    public GameView create(String code, String name, String productLine) {
        access.require(MANAGE);
        var c = code == null ? "" : code.trim().toUpperCase(Locale.ROOT);
        if (!CODE.matcher(c).matches()) {
            throw new Errors.RuleViolation("INVALID_GAME_CODE", "Game code: letters, digits and '_', up to 30 characters");
        }
        if (name == null || name.isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", "The game name is required");
        }
        if (games.findByCode(c).isPresent()) {
            throw new Errors.Conflict("GAME_EXISTS", "Game " + c + " already exists");
        }
        var g = games.save(new Game(c, name.trim(), blank(productLine), currentUser.requireId(), clock.now()));
        audit.record(AuditEntry.of(MODULE, "games", "GAME_CREATED").object("Game", c).after(Map.of("name", g.getName())).build());
        return list().stream().filter(v -> v.code().equals(c)).findFirst().orElseThrow();
    }

    @Transactional
    public GameView update(UUID id, String name, String productLine, Boolean active) {
        access.require(MANAGE);
        var g = games.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Game"));
        if (name == null || name.isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", "The game name is required");
        }
        var before = Map.of("name", g.getName(), "productLine", String.valueOf(g.getProductLine()), "active", g.isActive());
        g.update(name.trim(), blank(productLine), active == null ? g.isActive() : active);
        audit.record(AuditEntry.of(MODULE, "games", "GAME_UPDATED").object("Game", g.getCode()).before(before)
                .after(Map.of("name", g.getName(), "productLine", String.valueOf(g.getProductLine()), "active", g.isActive())).build());
        return list().stream().filter(v -> v.code().equals(g.getCode())).findFirst().orElseThrow();
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
