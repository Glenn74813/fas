package ph.gov.pcso.fas.accountsreceivable.internal;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.reporting.SubledgerParties;

/** Agents (by agency code) and employees (by employee number, with their position), for the printed subsidiary ledgers. */
@Component
class ReceivableSubledgerParties implements SubledgerParties {

    private final JdbcClient jdbc;

    ReceivableSubledgerParties(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Set<String> subledgerTypes() {
        return Set.of("AGENT", "EMPLOYEE");
    }

    @Override
    public Map<String, Party> parties(String subledgerType, Collection<String> refs) {
        var out = new HashMap<String, Party>();
        var sql = switch (subledgerType) {
            case "AGENT" -> "SELECT agency_code, agency_name, address FROM ar.agent WHERE agency_code IN (:refs)";
            case "EMPLOYEE" -> "SELECT employee_no, name, position FROM ar.employee WHERE employee_no IN (:refs)";
            default -> null;
        };
        if (sql == null || refs == null || refs.isEmpty()) {
            return out;
        }
        var all = new ArrayList<>(refs);
        for (int i = 0; i < all.size(); i += 1000) {
            List<String> chunk = all.subList(i, Math.min(all.size(), i + 1000));
            jdbc.sql(sql).param("refs", chunk).query((rs, n) -> {
                out.put(rs.getString(1), new Party(rs.getString(2), rs.getString(3)));
                return Boolean.TRUE;
            }).list();
        }
        return out;
    }
}
