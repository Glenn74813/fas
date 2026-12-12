package ph.gov.pcso.fas.accountspayable.internal;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;

/** Demo portal records for the payables tax work (TOR 11.3-11.5), made as the given users. */
public final class TaxDemoSupport {

    private final TaxComputationService computations;
    private final TaxExemptionService exemptions;

    public TaxDemoSupport(ApplicationContext ctx) {
        this.computations = ctx.getBean(TaxComputationService.class);
        this.exemptions = ctx.getBean(TaxExemptionService.class);
    }

    /** Adds an LGU and returns its ID; a municipality names its province. */
    public UUID lgu(long actor, String code, String name, String type, UUID provinceId, String region, UUID payee) {
        return Actors.as(actor, () -> computations.saveLgu(null, new TaxComputationService.LguInput(code, name, type, provinceId, region, payee))).id();
    }

    public void assign(long actor, UUID lgu, List<String> agentCodes) {
        Actors.as(actor, () -> computations.assignAgents(lgu, agentCodes));
    }

    /** Records an exemption certificate and has a second person approve it. */
    public void exemption(long recorder, long approver, UUID supplier, String certificateNo, String issuedBy, String legalBasis, LocalDate from,
            LocalDate to) {
        var e = Actors.as(recorder, () -> exemptions.record(new TaxExemptionService.Input(supplier, certificateNo, issuedBy, legalBasis, List.of(), from, to)));
        Actors.as(approver, () -> exemptions.decide(e.id(), "APPROVE", null));
    }

    /** Prepares the month's DST or LGU computation, has it approved and, when {@code vouchers}, generates its vouchers. */
    public UUID computation(long preparer, long approver, String kind, YearMonth month, UUID unit, boolean vouchers) {
        var c = Actors.as(preparer, () -> computations.prepare(kind, month.toString()));
        Actors.as(approver, () -> computations.decide(c.id(), true, null));
        if (vouchers) {
            Actors.as(preparer, () -> computations.generateVouchers(c.id(), unit));
        }
        return c.id();
    }
}
