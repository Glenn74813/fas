package ph.gov.pcso.fas.financialreporting.internal;

import org.springframework.context.ApplicationContext;

/** Runs the COA statements from tests outside the module (the demo portal's checks). */
public final class CoaStatementsSupport {

    private final CoaStatements coa;

    public CoaStatementsSupport(ApplicationContext ctx) {
        this.coa = ctx.getBean(CoaStatements.class);
    }

    /** Each line's label and amount (null for a heading). */
    public java.util.LinkedHashMap<String, java.math.BigDecimal> run(String code, int year, int period) {
        var r = coa.run(code, year, period, null, 0);
        var out = new java.util.LinkedHashMap<String, java.math.BigDecimal>();
        r.lines().forEach(l -> out.put(l.label(), l.amount()));
        out.put("#unmapped", java.math.BigDecimal.valueOf(r.unmappedAccounts().size()));
        return out;
    }
}
