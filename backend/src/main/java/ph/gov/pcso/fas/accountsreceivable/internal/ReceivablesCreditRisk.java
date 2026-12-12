package ph.gov.pcso.fas.accountsreceivable.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.documents.DocumentFormat;
import ph.gov.pcso.fas.shared.reporting.NoteSchedule;

/**
 * Credit risk of the agents' receivables (PFRS 7 ¶35H, ¶35M, ¶35N, B8I): the gross receivables of each fund by age with
 * the expected loss rate of the provision matrix PCSO approves and the loss allowance it gives (the simplified approach
 * of PFRS 9 ¶5.5.15, lifetime expected credit losses). Not transactional itself, so a fund without rates or posting rules
 * is simply left out.
 */
@Component
class ReceivablesCreditRisk implements NoteSchedule {

    private final ImpairmentAllowanceService allowance;
    private final JdbcClient jdbc;

    ReceivablesCreditRisk(ImpairmentAllowanceService allowance, JdbcClient jdbc) {
        this.allowance = allowance;
        this.jdbc = jdbc;
    }

    @Override
    public String code() {
        return "PFRS7_RECEIVABLES_CREDIT_RISK";
    }

    @Override
    public String title() {
        return "Credit risk: receivables by age and the loss allowance (PFRS 7, PFRS 9 simplified approach)";
    }

    @Override
    public String permission() {
        return AgentService.READ;
    }

    @Override
    public List<String> columns() {
        return List.of("Fund", "Days since the sales date", "Gross receivables", "Expected loss rate", "Loss allowance");
    }

    @Override
    public List<List<String>> rows(LocalDate asOf) {
        var out = new ArrayList<List<String>>();
        var funds = jdbc.sql("SELECT DISTINCT fund_code FROM ar.receivable WHERE status = 'OPEN' AND business_date <= :d ORDER BY fund_code").param("d", asOf)
                .query(String.class).list();
        for (var fund : funds) {
            allowance.matrix(asOf, fund).ifPresent(p -> {
                var buckets = p.buckets();
                for (int i = 0; i < buckets.size(); i++) {
                    var b = buckets.get(i);
                    var next = i + 1 < buckets.size() ? buckets.get(i + 1).overDays() - 1 : -1;
                    var age = next < 0 ? b.overDays() + " or more" : b.overDays() + " to " + next;
                    out.add(List.of(fund, age, DocumentFormat.amount(b.receivables()), b.rate().multiply(BigDecimal.valueOf(100)).stripTrailingZeros().toPlainString() + "%",
                            DocumentFormat.amount(b.allowance())));
                }
                out.add(List.of(fund, "Total", DocumentFormat.amount(p.receivables()), "", DocumentFormat.amount(p.required())));
            });
        }
        return out;
    }
}
