package ph.gov.pcso.fas.accounting.internal;

import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.DataScope;
import ph.gov.pcso.fas.shared.security.OfficeFilter;

/**
 * Which journals a user may see (Inc 163, branch-scoped access). A journal has no office of its own: its lines do. A
 * branch user sees a journal with at least one line in their offices and funds, and the drafts they prepared; head
 * office sees every journal. Acting on a journal (reversal, approval of lines) needs every line in scope.
 */
@Component
class JournalScope {

    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final JdbcClient jdbc;

    JournalScope(AccessGuard access, CurrentUser currentUser, JdbcClient jdbc) {
        this.access = access;
        this.currentUser = currentUser;
        this.jdbc = jdbc;
    }

    /**
     * The condition " AND (...)" on a query over {@code acct.journal} aliased {@code journalAlias}, or "" for head office.
     * Adds its parameters to {@code params}.
     */
    String journals(DataScope scope, String journalAlias, Map<String, Object> params) {
        if (scope.everything()) {
            return "";
        }
        var f = OfficeFilter.of(scope, "jsl.org_unit_id", "jsl.fund_code", "jsc");
        params.putAll(f.params());
        params.put("jscMe", currentUser.requireId());
        return " AND (" + journalAlias + ".prepared_by = :jscMe OR EXISTS (SELECT 1 FROM acct.journal_line jsl WHERE jsl.journal_id = "
                + journalAlias + ".id AND " + f.sql() + "))";
    }

    /**
     * The condition " AND ..." on a query over {@code acct.journal_line} aliased {@code lineAlias} (ledgers, trial balances,
     * subsidiary ledgers): only the lines of the user's offices and funds, or "" for head office.
     */
    String lines(DataScope scope, String lineAlias, Map<String, Object> params, String prefix) {
        if (scope.everything()) {
            return "";
        }
        var f = OfficeFilter.of(scope, lineAlias + ".org_unit_id", lineAlias + ".fund_code", prefix);
        params.putAll(f.params());
        return " AND " + f.sql();
    }

    private static final java.util.regex.Pattern MARK = java.util.regex.Pattern.compile("/\\*scope:(lines|journals):([a-z_][a-z0-9_]*)\\*/");

    /**
     * Fills the office-scope marks of a report query: {@code /*scope:lines:l*}{@code /} becomes " AND " + the filter on
     * the lines (or balances) aliased {@code l}; {@code /*scope:journals:j*}{@code /} the condition on journals aliased
     * {@code j}. For head office every mark becomes empty. Adds the parameters to {@code params}.
     */
    String apply(String sql, DataScope scope, Map<String, Object> params) {
        var m = MARK.matcher(sql);
        var out = new StringBuilder();
        int i = 0;
        while (m.find()) {
            var alias = m.group(2);
            var text = "lines".equals(m.group(1)) ? lines(scope, alias, params, "ls" + i) : journals(scope, alias, params);
            m.appendReplacement(out, java.util.regex.Matcher.quoteReplacement(text));
            i++;
        }
        m.appendTail(out);
        return out.toString();
    }

    /** 404 unless the journal has a line in scope or the user prepared it. */
    void requireVisible(Journal j, String permission) {
        var scope = access.requireAny(permission);
        if (scope.everything() || preparedByMe(j)) {
            return;
        }
        if (j.getLines().stream().noneMatch(l -> scope.allows(l.getOrgUnitId(), l.getFundCode()))) {
            throw access.outOfScope(permission, "Journal");
        }
    }

    /** 404 unless the journal (by internal id) has a line in scope or the user prepared it. */
    void requireVisible(long journalId, String permission) {
        var scope = access.requireAny(permission);
        if (scope.everything()) {
            return;
        }
        var params = new java.util.HashMap<String, Object>();
        params.put("jid", journalId);
        var found = jdbc.sql("SELECT COUNT(*) FROM acct.journal j WHERE j.id = :jid" + journals(scope, "j", params))
                .params(params).query(Long.class).single();
        if (found == 0) {
            throw access.outOfScope(permission, "Journal");
        }
    }

    /** Every line in scope (reversing or acting on the whole journal); 404 if none is, 422 if only some are. */
    void requireAllLines(Journal j, String permission) {
        requireVisible(j, permission);
        var scope = access.scopeOf(permission);
        if (!scope.everything() && j.getLines().stream().anyMatch(l -> !scope.allows(l.getOrgUnitId(), l.getFundCode()))) {
            throw new ph.gov.pcso.fas.shared.error.Errors.RuleViolation("JOURNAL_OUTSIDE_SCOPE",
                    "This journal also has lines of offices or funds outside yours; head office acts on it");
        }
    }

    /** Whether the user may see the journal with this public id (no audit; for yes/no checks such as attachments). */
    boolean canSee(java.util.UUID publicId, String permission) {
        var scope = access.scopeOf(permission);
        if (scope.isEmpty()) {
            return false;
        }
        var params = new java.util.HashMap<String, Object>();
        params.put("jpid", publicId);
        return jdbc.sql("SELECT COUNT(*) FROM acct.journal j WHERE j.public_id = :jpid" + journals(scope, "j", params))
                .params(params).query(Long.class).single() > 0;
    }

    private boolean preparedByMe(Journal j) {
        return j.getPreparedBy() != null && j.getPreparedBy() == currentUser.requireId();
    }
}
