package ph.gov.pcso.fas.accountspayable.internal;

import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** BIR Form 2307 certificates for payees (MP-7.2-10). */
@RestController
@RequestMapping("/api/v1/ap/bir-2307")
class Bir2307Controller {

    private final Bir2307Service certificates;

    Bir2307Controller(Bir2307Service certificates) {
        this.certificates = certificates;
    }

    @GetMapping("/payees")
    public List<Bir2307Service.Payee> payees(@RequestParam int year, @RequestParam int quarter,
            @RequestParam(defaultValue = "2307") String form) {
        return certificates.payees(year, quarter, "2306".equals(form));
    }

    /** The certificate issued with one voucher (TOR 11.6). */
    @GetMapping("/voucher/{voucherId}")
    public Bir2307Service.Certificate voucherCertificate(@PathVariable UUID voucherId) {
        return certificates.voucherCertificate(voucherId);
    }

    @GetMapping("/{supplierId}")
    public Bir2307Service.Certificate certificate(@PathVariable UUID supplierId, @RequestParam int year, @RequestParam int quarter) {
        return certificates.certificate(supplierId, year, quarter);
    }
}
