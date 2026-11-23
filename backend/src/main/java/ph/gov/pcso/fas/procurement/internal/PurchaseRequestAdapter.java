package ph.gov.pcso.fas.procurement.internal;

import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.procurement.PurchaseRequestApi;

@Component
class PurchaseRequestAdapter implements PurchaseRequestApi {

    private final PurchaseRequestService requests;

    PurchaseRequestAdapter(PurchaseRequestService requests) {
        this.requests = requests;
    }

    @Override
    public Drafted draft(Draft d) {
        var lines = d.lines() == null ? java.util.List.<PurchaseRequestService.LineInput>of() : d.lines().stream()
                .map(l -> new PurchaseRequestService.LineInput(d.orgUnitId(), l.accountCode(), l.itemCode(), l.description(), l.unit(), l.quantity(), l.unitCost()))
                .toList();
        var pr = requests.save(null, new PurchaseRequestService.PrInput(d.fundCode(), d.orgUnitId(), d.category(), d.purpose(), d.requiredBy(), lines));
        return new Drafted(pr.id(), pr.status());
    }
}
