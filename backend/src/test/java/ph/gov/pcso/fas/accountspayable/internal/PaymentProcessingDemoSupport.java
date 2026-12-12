package ph.gov.pcso.fas.accountspayable.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.documents.internal.SupportingDocumentsTestSupport;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Demo portal records for the processing of payments (TOR 13, increment 89), made as the given users: a Request for
 * Payment with its kind of claim and every document it needs, several billings with the dates received, the voucher's
 * source of funds, cash payments, transmittal slips and time extensions on purchase orders.
 */
public final class PaymentProcessingDemoSupport {

    /** One supplier billing: number, date, date received, description and amount. */
    public record Billing(String invoiceNo, LocalDate invoiceDate, LocalDate receivedDate, String description, String amount) {
    }

    private final PaymentRequestService requests;
    private final RequestDocuments requestDocuments;
    private final VoucherService vouchers;
    private final PaymentProcessing processing;
    private final TransmittalService transmittals;
    private final PenaltyRegister penalties;
    private final ClaimTypes claimTypes;
    private final SupportingDocumentsTestSupport docs;
    private final WorkflowFixtures wf;

    public PaymentProcessingDemoSupport(ApplicationContext ctx) {
        this.requests = ctx.getBean(PaymentRequestService.class);
        this.requestDocuments = ctx.getBean(RequestDocuments.class);
        this.vouchers = ctx.getBean(VoucherService.class);
        this.processing = ctx.getBean(PaymentProcessing.class);
        this.transmittals = ctx.getBean(TransmittalService.class);
        this.penalties = ctx.getBean(PenaltyRegister.class);
        this.claimTypes = ctx.getBean(ClaimTypes.class);
        this.docs = new SupportingDocumentsTestSupport(ctx);
        this.wf = new WorkflowFixtures(ctx);
    }

    /**
     * A request with one charge and several billings, its kind of claim and every document that kind needs (one scan each),
     * submitted and approved by the manager; returns its ID.
     */
    public UUID completeRequest(long requisitioner, long manager, String fund, UUID office, UUID supplier, LocalDate date, String purpose, String account,
            String description, String computation, String claimType, List<Billing> billings) {
        var total = billings.stream().map(b -> new BigDecimal(b.amount())).reduce(BigDecimal.ZERO, BigDecimal::add);
        var r = Actors.as(requisitioner, () -> requests.create(new PaymentRequestService.RequestInput(fund, office, supplier, date, purpose, null,
                List.of(new PaymentRequestService.LineInput(account, description, computation, total)), billings.stream()
                        .map(b -> new PaymentRequestService.BillingInput(b.invoiceNo(), b.invoiceDate(), new BigDecimal(b.amount()), b.description(),
                                b.receivedDate()))
                        .toList())));
        Actors.as(requisitioner, () -> requestDocuments.setClaimType(r.id(), claimType));
        for (var kind : claimTypes.effective(date).stream().filter(c -> c.code().equals(claimType)).findFirst().orElseThrow().documents()) {
            docs.attach(requisitioner, RequestDocuments.OWNER, r.id().toString(), kind);
        }
        Actors.as(requisitioner, () -> requests.submit(r.id()));
        wf.approve(PaymentRequestService.WORKFLOW, r.id(), manager);
        return r.id();
    }

    /** AP vouchers the request, states its source of funds, submits it and the approver approves it; returns the voucher's ID. */
    public UUID fundedVoucher(long clerk, long approver, UUID request, LocalDate dvDate, String bursNo, String allotmentClass, String fundingSource) {
        var dv = Actors.as(clerk, () -> requests.prepareVoucher(request, dvDate)).dvId();
        Actors.as(clerk, () -> processing.setFunding(dv, new PaymentProcessing.FundingInput(bursNo, allotmentClass, fundingSource)));
        Actors.as(clerk, () -> vouchers.submit(dv, null));
        wf.approve(VoucherService.WORKFLOW, dv, approver);
        return dv;
    }

    /** Pays an approved voucher in cash (or another non-check method) on the given date. */
    public void paid(long clerk, UUID dv, String method, String ref, LocalDate date) {
        Actors.as(clerk, () -> {
            vouchers.claimPayment(dv, method, ref);
            vouchers.released(dv, date, ref);
            return null;
        });
    }

    /** A transmittal slip for the vouchers; when {@code receivedBy} is given, its receipt too. Returns its number. */
    public String transmit(long clerk, LocalDate date, String from, String to, String purpose, List<UUID> dvs, String receivedBy) {
        var t = Actors.as(clerk, () -> transmittals.create(new TransmittalService.TransmittalInput(date, from, to, purpose, null,
                dvs.stream().map(d -> new TransmittalService.ItemInput(d, null, null)).toList())));
        if (receivedBy != null) {
            Actors.as(clerk, () -> transmittals.receive(t.id(), receivedBy, null));
        }
        return t.transmittalNo();
    }

    /** A time extension on a purchase order; approved by {@code approver} when given, else left pending. */
    public void extension(long clerk, Long approver, UUID po, String kind, int days, String reference, String reason) {
        var x = Actors.as(clerk, () -> penalties.record(new PenaltyRegister.ExtensionInput(po, kind, days, reference, reason)));
        if (approver != null) {
            Actors.as(approver, () -> penalties.decide(x.id(), true, "Extension order on file (demo)"));
        }
    }
}
