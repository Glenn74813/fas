package ph.gov.pcso.fas.revenueallocation.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator;

/** Checks proposed allocation ratios (and again at approval): complete, adding up to 1, for known games and active funds. */
@Component
class RevConfigValidator implements ConfigValueValidator {

    private final ObjectMapper mapper;
    private final OrgDirectory org;
    private final GameRepository games;

    RevConfigValidator(ObjectMapper mapper, OrgDirectory org, GameRepository games) {
        this.mapper = mapper;
        this.org = org;
        this.games = games;
    }

    @Override
    public boolean supports(String key) {
        return RevSettings.RULES.equals(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        var problems = new ArrayList<String>();
        for (var r : AllocationRules.parse(value, mapper, problems)) {
            if (r.game() != null && !AllocationRules.ANY_GAME.equals(r.game().trim()) && games.findByCode(r.game().trim().toUpperCase(Locale.ROOT)).isEmpty()) {
                problems.add(r.game() + ": no such game; add the game first");
            }
            if (r.shares() != null) {
                r.shares().stream().filter(s -> s.fund() != null && !org.fundIsActive(s.fund())).map(s -> r.game() + ": " + s.fund()
                        + " is not an active fund").distinct().forEach(problems::add);
            }
        }
        return problems;
    }
}
