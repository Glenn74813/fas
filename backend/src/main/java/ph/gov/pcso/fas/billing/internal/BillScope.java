package ph.gov.pcso.fas.billing.internal;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.DataScope;
import ph.gov.pcso.fas.shared.security.OfficeFilter;

/**
 * Branch-scoped access to the documents billing keeps by (doc_type, doc_public_id): e-deliveries and EIS submissions
 * (Inc 165). A BILL is placed by its office and fund, an E_INVOICE or E_RECEIPT by its payment's, a CASH_RCPT by the
 * cash receipt's (cash.receipt).
 */
@Component
class BillScope {

    private final JdbcClient jdbc;
    private final AccessGuard access;

    BillScope(JdbcClient jdbc, AccessGuard access) {
        this.jdbc = jdbc;
        this.access = access;
    }

    /** SQL keeping the rows whose document (columns {@code typeCol}, {@code idCol}) is in {@code scope}; "1 = 1" for head office. */
    static OfficeFilter documents(DataScope scope, String typeCol, String idCol, String prefix) {
        if (scope.everything()) {
            return new OfficeFilter("1 = 1", Map.of());
        }
        var b = OfficeFilter.of(scope, "x.org_unit_id", "x.fund_code", prefix + "b");
        var p = OfficeFilter.of(scope, "y.org_unit_id", "y.fund_code", prefix + "p");
        var c = OfficeFilter.of(scope, "z.org_unit_id", "z.fund_code", prefix + "c");
        var params = new HashMap<String, Object>();
        params.putAll(b.params());
        params.putAll(p.params());
        params.putAll(c.params());
        return new OfficeFilter("((" + typeCol + " = 'BILL' AND EXISTS (SELECT 1 FROM bill.billing_statement x WHERE x.public_id = " + idCol + " AND " + b.sql()
                + ")) OR (" + typeCol + " IN ('E_INVOICE', 'E_RECEIPT') AND EXISTS (SELECT 1 FROM bill.e_document ed JOIN bill.payment y ON y.id = ed.payment_id"
                + " WHERE ed.public_id = " + idCol + " AND " + p.sql() + ")) OR (" + typeCol + " = 'CASH_RCPT' AND EXISTS (SELECT 1 FROM cash.receipt z"
                + " WHERE z.public_id = " + idCol + " AND " + c.sql() + ")))", Map.copyOf(params));
    }

    /** Whether the document is in the user's scope for {@code permission}. */
    boolean visible(String permission, String docType, UUID docId) {
        var scope = access.scopeOf(permission);
        if (scope.isEmpty() || scope.everything()) {
            return scope.everything();
        }
        var f = documents(scope, ":t", ":d", "ds");
        return jdbc.sql("SELECT CASE WHEN " + f.sql() + " THEN 1 ELSE 0 END").param("t", docType).param("d", docId).params(f.params())
                .query(Integer.class).single() == 1;
    }

    /** 404 unless the document is in the user's scope (403 without the permission anywhere). */
    void requireDocument(String permission, String docType, UUID docId, String what) {
        access.requireAny(permission);
        if (!visible(permission, docType, docId)) {
            throw access.outOfScope(permission, what);
        }
    }
}
