package ph.gov.pcso.fas.suppliers.internal;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.documents.ReportDocuments;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/** The supplier master list, printed through PCSO's approved template. */
@Component
class SupplierDocuments extends ReportDocuments {

    private final SupplierService suppliers;
    private final BusinessClock clock;

    SupplierDocuments(SupplierService suppliers, BusinessClock clock) {
        this.suppliers = suppliers;
        this.clock = clock;
    }

    @Override
    protected LocalDate today() {
        return clock.today();
    }

    @Override
    protected List<Report> reports() {
        return List.of(new Report("SUPPLIER_MASTER_LIST", "Supplier Master List", "an as-of date (e.g. 2026-11-10); status= to limit to a status",
                List.of("asOf", "rows[code, name, contact, email, phone, address, tin, philgepsNo, terms, vatStatus, status]", "count", "copyLabel", "printedBy",
                        "printedAt"),
                this::masterList));
    }

    private Map<String, Object> masterList(Request r) {
        // TOR 12.8: as of a past date, each supplier's name, TIN, address and VAT status are those of the version then in force
        var asOf = r.asOf();
        var rows = suppliers.search(null, r.param("status")).stream().map(s -> {
            var v = asOf == null ? java.util.Optional.<ph.gov.pcso.fas.suppliers.SupplierDirectory.SupplierRef>empty() : suppliers.findAsOf(s.id(), asOf);
            return row("code", s.code(), "name", v.map(x -> x.name()).orElse(s.name()), "contact", s.contactPerson(), "email",
                s.email(), "phone", s.phone(), "address", v.map(x -> x.address()).orElse(s.address()), "tin", v.map(x -> x.tin()).orElse(s.tin()),
                "philgepsNo", s.philgepsNo(), "terms", s.paymentTermsDays() == null ? "" : s.paymentTermsDays() + " days", "vatStatus",
                words(v.map(x -> x.vatStatus()).orElse(s.vatStatus())), "status", words(s.status()));
        }).toList();
        var m = new HashMap<String, Object>();
        m.put("asOf", date(r.asOf()));
        m.put("rows", rows);
        m.put("count", String.valueOf(rows.size()));
        return m;
    }
}
