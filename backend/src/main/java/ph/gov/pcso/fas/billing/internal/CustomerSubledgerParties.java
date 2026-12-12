package ph.gov.pcso.fas.billing.internal;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.shared.reporting.SubledgerParties;

/** Billing customers by customer number, for the printed subsidiary ledgers of receivables. */
@Component
class CustomerSubledgerParties implements SubledgerParties {

    private final JdbcClient jdbc;

    CustomerSubledgerParties(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Set<String> subledgerTypes() {
        return Set.of("CUSTOMER");
    }

    @Override
    public Map<String, Party> parties(String subledgerType, Collection<String> refs) {
        var out = new HashMap<String, Party>();
        var sql = switch (subledgerType) {
            case "CUSTOMER" -> "SELECT customer_no, name, address FROM bill.customer WHERE customer_no IN (:refs)";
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
