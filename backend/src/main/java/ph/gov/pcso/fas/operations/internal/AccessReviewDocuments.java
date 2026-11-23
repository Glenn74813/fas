package ph.gov.pcso.fas.operations.internal;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.documents.ReportDocuments;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The periodic review of user access (COA Circular 2021-009; TOR 27): every role in force, who holds it, where and
 * since when, and when the holder last signed in, with what calls for a look (no sign-in for the chosen number of days,
 * a disabled user, a grant past its end), for the office heads to confirm or have revoked and sign.
 */
@Component
class AccessReviewDocuments extends ReportDocuments {

    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final BusinessClock clock;

    AccessReviewDocuments(JdbcClient jdbc, AccessGuard access, BusinessClock clock) {
        this.jdbc = jdbc;
        this.access = access;
        this.clock = clock;
    }

    @Override
    protected LocalDate today() {
        return clock.today();
    }

    @Override
    protected List<Report> reports() {
        return List.of(new Report("ACCESS_REVIEW", "User access review", "an as-of date (e.g. 2026-11-20); idleDays= days without sign-in to flag (default 90)",
                List.of("asOf", "idleDays", "count", "flagged", "rows[user, upn, role, scope, from, to, lastSignIn, flag]", "copyLabel", "printedBy", "printedAt"),
                this::review));
    }

    private Map<String, Object> review(Request r) {
        access.require("iam:grant:read");
        var asOf = r.asOf();
        var idle = r.param("idleDays") == null ? 90 : Integer.parseInt(r.param("idleDays"));
        var rows = jdbc.sql("""
                SELECT g.user_name, g.upn, g.role_name, u.code, g.include_descendants, g.fund_code, g.valid_from, g.valid_to, g.last_login_at, g.user_status,
                       g.account_type
                FROM iam.v_role_grant g LEFT JOIN org.v_unit u ON u.id = g.org_unit_id
                WHERE g.status = 'ACTIVE' AND g.valid_from <= :d ORDER BY g.user_name, g.role_name""").param("d", asOf).query((rs, n) -> {
                    var last = rs.getTimestamp(9) == null ? null : LocalDate.ofInstant(rs.getTimestamp(9).toInstant(), ZoneId.of("Asia/Manila"));
                    var to = rs.getDate(8) == null ? null : rs.getDate(8).toLocalDate();
                    String flag = "";
                    if ("DISABLED".equals(rs.getString(10))) {
                        flag = "User disabled; revoke";
                    } else if (to != null && to.isBefore(asOf)) {
                        flag = "Past its end date";
                    } else if (!"SERVICE".equals(rs.getString(11)) && (last == null || last.plusDays(idle).isBefore(asOf))) {
                        flag = last == null ? "Never signed in" : "No sign-in for over " + idle + " days";
                    }
                    var scope = rs.getString(4) == null ? "All offices" : rs.getString(4) + (rs.getBoolean(5) ? " and below" : "");
                    return row("user", text(rs.getString(1)), "upn", text(rs.getString(2)), "role", rs.getString(3),
                            "scope", scope + (rs.getString(6) == null ? "" : " · " + rs.getString(6)), "from", date(rs.getDate(7).toLocalDate()),
                            "to", to == null ? "" : date(to), "lastSignIn", last == null ? "—" : date(last), "flag", flag);
                }).list();
        var m = new HashMap<String, Object>();
        m.put("asOf", date(asOf));
        m.put("idleDays", String.valueOf(idle));
        m.put("count", String.valueOf(rows.size()));
        m.put("flagged", String.valueOf(rows.stream().filter(x -> !((String) x.get("flag")).isEmpty()).count()));
        m.put("rows", rows);
        return m;
    }
}
