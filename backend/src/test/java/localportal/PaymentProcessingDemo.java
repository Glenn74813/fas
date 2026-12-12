package localportal;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import ph.gov.pcso.fas.accountspayable.internal.PaymentProcessingDemoSupport;
import ph.gov.pcso.fas.accountspayable.internal.PaymentProcessingDemoSupport.Billing;
import ph.gov.pcso.fas.documents.internal.SupportingDocumentsTestSupport;

/**
 * Processing of payments (TOR 13, increment 89): a request for payment for a seminar venue with its kind of claim and
 * every document COA Circular 2012-001 asks for, two billings received on different days, vouchered with its BURS
 * number and funding source, approved and paid in cash; a second funded voucher with one billing still unpaid; both
 * transmitted to the Cash Division on a slip (received); time extensions on purchase orders (one approved, one pending);
 * and the scanned receipt of a petty cash voucher. Synthetic suppliers, amounts and references.
 */
final class PaymentProcessingDemo implements DemoArea {

    private static final String RIA = "Ria Requisitioner";
    private static final String DINA = "Dina Department Manager";
    private static final String OLGA = "Olga AP Clerk";
    private static final String CARLA = "Carla Chief Accountant";
    private static final String UMA = "Uma Petty Cash Custodian";

    @Override
    public void load(DemoContext d) {
        var p = new PaymentProcessingDemoSupport(d.ctx());
        var jdbc = d.jdbc();
        long ria = d.user(RIA);
        long dina = d.user(DINA);
        long olga = d.user(OLGA);
        long carla = d.user(CARLA);
        var today = d.today();
        var venue = supplier(d, "SUP-0012");
        var courier = supplier(d, "SUP-0007");

        // TOR 13.1, 13.10, 13.12: one request, two billings received on different days, every document of its kind
        var seminar = p.completeRequest(ria, dina, "OPERATING", d.ho(), venue, today.minusDays(4), "Venue and meals, records management seminar (demo)",
                "50202010", "Venue and meals", "2 days x 25 persons x 640", "SERVICES",
                List.of(new Billing("SOA-PP-2201", today.minusDays(9), today.minusDays(8), "Day 1, venue and meals (demo)", "16000.00"),
                        new Billing("SOA-PP-2202", today.minusDays(6), today.minusDays(5), "Day 2, venue and meals (demo)", "16000.00")));
        // TOR 13.6: the source of funds on the voucher; paid in cash (TOR 13.16)
        var dv1 = p.fundedVoucher(olga, carla, seminar, today.minusDays(3), "BURS-OPR-" + today.getYear() + "-0901", "MOOE",
                "Operating Fund: corporate operating budget, MOOE (demo)");
        p.paid(olga, dv1, "CASH", "CASH-PP-0901", today.minusDays(1));
        var courierRequest = p.completeRequest(ria, dina, "OPERATING", d.ho(), courier, today.minusDays(2), "Courier of draw results, second week (demo)",
                "50205010", "Courier", "36 parcels x 125", "SERVICES",
                List.of(new Billing("SOA-PP-2210", today.minusDays(3), today.minusDays(2), "Courier, 36 parcels (demo)", "4500.00")));
        var dv2 = p.fundedVoucher(olga, carla, courierRequest, today.minusDays(1), "BURS-OPR-" + today.getYear() + "-0902", "MOOE",
                "Operating Fund: corporate operating budget, MOOE (demo)");
        // TOR 13.15: both sent to the Cash Division on one slip, received there
        p.transmit(olga, today, "Accounting Division (demo)", "Cash Division (demo)", "For payment (demo)", List.of(dv1, dv2), "Leo Cashier (demo)");

        // TOR 13.13: time extensions on purchase orders still to be delivered (one approved, one waiting for the manager)
        var pos = jdbc.sql("SELECT TOP 2 public_id FROM procurement.purchase_order WHERE status IN ('APPROVED', 'PARTIALLY_SERVED') ORDER BY id")
                .query(UUID.class).list();
        if (!pos.isEmpty()) {
            p.extension(olga, dina, pos.get(0), "TIME_EXTENSION", 7, "Extension order EO-PP-01 (demo)",
                    "Supplier's request: delayed shipment from the manufacturer, granted by the HOPE (demo)");
        }
        if (pos.size() > 1) {
            p.extension(olga, null, pos.get(1), "FORCE_MAJEURE", 3, "Typhoon signal no. 3 bulletin (demo)", "Deliveries suspended by typhoon signal no. 3 (demo)");
        }

        // TOR 13.1: the scanned receipt of a petty cash voucher
        jdbc.sql("SELECT TOP 1 public_id FROM cash.petty_cash_voucher WHERE status = 'ISSUED' ORDER BY id").query(UUID.class).optional()
                .ifPresent(v -> new SupportingDocumentsTestSupport(d.ctx()).attach(d.user(UMA), "PETTY_CASH_VOUCHER", v.toString(), "Official receipt"));
    }

    private static UUID supplier(DemoContext d, String code) {
        return d.jdbc().sql("SELECT public_id FROM sup.supplier WHERE code = :c").param("c", code).query(UUID.class).single();
    }

    @Override
    public Map<String, Integer> expected() {
        return Map.of("ap.dv_funding", 2, "ap.transmittal", 1, "ap.transmittal_item", 2, "ap.delivery_extension", 2);
    }
}
