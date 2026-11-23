package ph.gov.pcso.fas.systemconfiguration.internal;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.error.MessageWording;

/**
 * Names a setting in a refusal by what it is, not its key: "Approve ap.late-delivery-penalty first" reads "Approve
 * the setting “Late-delivery penalty …” (Administration › Configuration) first". The keys are read once; new keys
 * arrive only with a migration, that is with a restart.
 */
@Component
class SettingWording implements MessageWording {

    private static final Pattern KEY = Pattern.compile("(?<![\\w.-])(?:the |setting |approved )*([a-z][a-z0-9]*(?:[.-][a-z0-9]+)+)(?: setting)?(?![\\w-])");

    private final JdbcClient jdbc;
    private volatile Map<String, String> names;

    SettingWording(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String reword(String message) {
        var known = names();
        var m = KEY.matcher(message);
        var out = new StringBuilder();
        while (m.find()) {
            var name = known.get(m.group(1));
            m.appendReplacement(out, Matcher.quoteReplacement(name == null ? m.group()
                    : (m.group().startsWith("approved ") ? "approved " : "") + "the setting “" + name + "” (Administration › Configuration)"));
        }
        return m.appendTail(out).toString();
    }

    private Map<String, String> names() {
        var n = names;
        if (n == null) {
            n = jdbc.sql("SELECT config_key, description FROM cfg.config_key")
                    .query((rs, i) -> Map.entry(rs.getString(1), shortName(rs.getString(2))))
                    .list().stream().collect(java.util.stream.Collectors.toUnmodifiableMap(Map.Entry::getKey, Map.Entry::getValue, (a, b) -> a));
            names = n;
        }
        return n;
    }

    /** The first clause of the description: enough to find the setting on the Configuration screen. */
    static String shortName(String description) {
        if (description == null || description.isBlank()) {
            return "";
        }
        var d = description.strip();
        var cut = d.length();
        for (var stop : new String[] {"; ", ". ", " (", ": "}) {
            var i = d.indexOf(stop);
            if (i > 0 && i < cut) {
                cut = i;
            }
        }
        d = d.substring(0, cut);
        return d.length() > 80 ? d.substring(0, 77) + "…" : d;
    }
}
