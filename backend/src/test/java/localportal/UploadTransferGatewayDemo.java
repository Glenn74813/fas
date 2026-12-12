package localportal;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.accountsreceivable.internal.ArDemoSupport;
import ph.gov.pcso.fas.billing.internal.BillingDemoSupport;
import ph.gov.pcso.fas.billing.internal.GatewayDemoSupport;
import ph.gov.pcso.fas.cashmanagement.internal.TransferControlsTestSupport;

/**
 * Increment 73, upload, transfer and payment gateway controls (TOR 1.19, 1.20, 1.21). An agent master update whose
 * before values are kept on the upload; a transfer limit on HO-OPR-01 proposed by Noel and approved by Dante, and a
 * transfer over it refused and logged for review; two online payments through the simulated gateway, one paid in full
 * and one for less (accepted by Bo at Bea's request), a callback refused from an address not on the allow-list; the
 * gateway's settlement report with its fee and a payment not ours, posted and matched to the payout credit on the next
 * HO-OPR-01 statement (with its opening and closing balances). Amounts and references marked "(demo)" are not PCSO's.
 */
final class UploadTransferGatewayDemo implements DemoArea {

    private static final String NOEL = "Noel Treasurer";
    private static final String DANTE = "Dante Controller";
    private static final String MIA = "Mia Treasury Officer";
    private static final String TESS = "Tess Bank Reconciler";
    private static final String BEA = "Bea Billing Officer";
    private static final String BO = "Bo Billing Supervisor";

    @Override
    public void load(DemoContext d) {
        var today = d.today();

        // TOR 1.19: an agent master update, the agent's values before it kept on the upload
        var values = new java.util.LinkedHashMap<>(new ArDemoSupport(d.ctx()).agentFileValues(d.ctx(), "AG-0001"));
        values.put("address", "2/F Demo Arcade, 15 Demo Street, Quezon City (moved, demo)");
        values.put("contact_no", "0917-555-0101");
        var agentCsv = String.join(",", values.keySet()) + "\n" + String.join(",", values.values().stream().map(UploadTransferGatewayDemo::quote).toList())
                + "\n";
        d.upload("Wes AR Accountant", "Xia AR Supervisor", "AGENT_MASTER", "IMPORT_AGENT_MASTER", "demo-agent-update.csv", agentCsv);

        // TOR 1.20: a limit on HO-OPR-01, and a transfer over it refused and logged
        var transfers = new TransferControlsTestSupport(d.ctx());
        transfers.accountLimit(d.user(NOEL), d.user(DANTE), "HO-OPR-01", "5000000.00", "20000000.00", null, null, today,
                "Treasury memo 2026-12 on transfer limits (demo)");
        transfers.refusedTransfer(d.user(MIA), "HO-OPR-01", "HO-SAV-01", "7500000.00", today, "Placement of excess operating funds (demo)");

        // TOR 1.21: posting rules of the settlement (fees, and payments not matched held in suspense)
        var acct = new AccountingFixtures(d.ctx());
        acct.rule(d.user("Carla Chief Accountant"), d.user(DANTE), "GATEWAY_SETTLEMENT", "FEE", null, null, "50301040");
        acct.rule(d.user("Carla Chief Accountant"), d.user(DANTE), "GATEWAY_SETTLEMENT", "SUSPENSE", null, null, "29999990");

        var customer = d.jdbc().sql("SELECT TOP 1 public_id FROM bill.customer ORDER BY id").query(UUID.class).single();
        var bills = new BillingDemoSupport(d.ctx());
        var gateway = new GatewayDemoSupport(d.ctx());
        long bea = d.user(BEA);
        var full = bills.bill(bea, customer, d.ho(), today, today.plusDays(30), "Stall rental, paid online (demo)", "RENT", "Stall rental, December (demo)",
                "5000.00", "VAT", true);
        var paid = gateway.paid(bea, full.id(), null);
        gateway.callbackFrom(paid.providerRef(), "203.0.113.9");
        var part = bills.bill(bea, customer, d.ho(), today, today.plusDays(30), "Booth rental, paid online (demo)", "RENT", "Booth rental (demo)",
                "2000.00", "VAT", true);
        var short_ = gateway.paid(bea, part.id(), new BigDecimal("2000.00"));
        gateway.resolve(bea, d.user(BO), short_.id(), "ACCEPT", "Customer paid before VAT was added; the VAT stays on the bill (demo)");

        // the gateway's settlement report: our payment less the fee, and one that is not ours (held in suspense)
        var gross = paid.amount();
        var fee = new BigDecimal("56.00");
        var net = gross.subtract(fee);
        var settlement = "gateway,gateway_ref,settlement_date,gross_amount,fee_amount,net_amount,payout_ref,bank_account_code\n"
                + "SIMULATED," + paid.providerRef() + "," + today + "," + gross + "," + fee + "," + net + ",PO-DEMO-0001,HO-OPR-01\n"
                + "SIMULATED,GW-DEMO-UNKNOWN," + today + ",300.00,3.00,297.00,PO-DEMO-0001,HO-OPR-01\n";
        d.upload(TESS, NOEL, "GATEWAY_SETTLEMENT", "IMPORT_GATEWAY_SETTLEMENT", "demo-gateway-settlement.csv", settlement);

        // the next HO-OPR-01 statement, continuing from the last one, with the payout's credit
        var opening = d.jdbc().sql("""
                SELECT TOP 1 s.closing_balance FROM brec.bank_statement s JOIN cash.bank_account b ON b.id = s.bank_account_id
                WHERE b.code = 'HO-OPR-01' ORDER BY s.period_to DESC, s.id DESC""").query(BigDecimal.class).single();
        var payout = net.add(new BigDecimal("297.00"));
        var closing = opening.add(payout);
        d.upload(TESS, NOEL, "BANK_STATEMENT", "IMPORT_BANK_STATEMENT", "demo-statement-gateway.csv",
                "bank_account_code,txn_date,bank_ref,description,reference,debit,credit,balance,opening_balance,closing_balance\n"
                        + "HO-OPR-01," + today + ",DEMO-ST-3,Gateway payout PO-DEMO-0001 (demo),,," + payout.toPlainString() + "," + closing.toPlainString()
                        + "," + opening.toPlainString() + "," + closing.toPlainString() + "\n");
    }

    private static String quote(String v) {
        return v.contains(",") || v.contains("\"") ? "\"" + v.replace("\"", "\"\"") + "\"" : v;
    }

    @Override
    public Map<String, Integer> expected() {
        return Map.ofEntries(Map.entry("cash.transfer_limit", 1), Map.entry("cash.transfer_exception", 1), Map.entry("bill.gateway_action", 1),
                Map.entry("bill.gateway_callback_rejection", 1), Map.entry("brec.gateway_payout", 1), Map.entry("brec.gateway_settlement", 2),
                Map.entry("brec.bank_statement", 3), Map.entry("rpt.leave_balance", 1));
    }
}
