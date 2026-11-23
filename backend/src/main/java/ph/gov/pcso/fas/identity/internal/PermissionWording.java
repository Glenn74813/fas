package ph.gov.pcso.fas.identity.internal;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.error.MessageWording;

/**
 * Names a permission in a refusal by what it allows: "approved by someone holding acct:period:post_soft_closed" reads
 * "… holding the permission “Post to a soft-closed period”". The catalogue changes only by migration, so it is read once.
 */
@Component
class PermissionWording implements MessageWording {

    private static final Pattern CODE = Pattern.compile("(?<![\\w:])([a-z]+(?::[a-z_]+){2,})(?![\\w:])");

    private final JdbcClient jdbc;
    private volatile Map<String, String> names;

    PermissionWording(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String reword(String message) {
        var known = names();
        var m = CODE.matcher(message);
        var out = new StringBuilder();
        while (m.find()) {
            var name = known.get(m.group(1));
            m.appendReplacement(out, Matcher.quoteReplacement(name == null ? "the required permission" : "the permission “" + name + "”"));
        }
        return m.appendTail(out).toString();
    }

    private Map<String, String> names() {
        var n = names;
        if (n == null) {
            n = jdbc.sql("SELECT code, description FROM iam.permission")
                    .query((rs, i) -> Map.entry(rs.getString(1), rs.getString(2)))
                    .list().stream().collect(java.util.stream.Collectors.toUnmodifiableMap(Map.Entry::getKey, Map.Entry::getValue, (a, b) -> a));
            names = n;
        }
        return n;
    }
}
