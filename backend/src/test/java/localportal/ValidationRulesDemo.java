package localportal;

import java.util.List;
import java.util.Map;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigDemoSupport;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;

/**
 * Administration, validation rules on more kinds of entry (TOR 1.11, 1.12): PCSO's own required fields and formats on
 * receipts, purchase orders, journals posted by other modules, property records and fund transfers, in force from
 * today, and a change for customers waiting for the configuration approver. Loaded after every other area, with
 * rules the demo documents already meet, so the documents created later in the portal are checked by them.
 */
class ValidationRulesDemo implements DemoArea {

    @Override
    public void load(DemoContext d) {
        long maker = d.user("Ivan Config Maker");
        long checker = d.user("Joy Config Approver");
        var cfg = new ConfigTestSupport(d.ctx());
        cfg.validationRules(maker, checker, "CASH_RECEIPT", """
                {"rules":[{"id":"R1","name":"Payor named","field":"payorName","check":"REQUIRED",
                  "message":"Name the payor on the order of payment and receipt (demo rule)"},
                  {"id":"R2","name":"Collections described","field":"nature","check":"REQUIRED"}]}""", d.today());
        cfg.validationRules(maker, checker, "PURCHASE_ORDER", """
                {"rules":[{"id":"R1","name":"Place of delivery stated","field":"deliveryPlace","check":"PATTERN","text":"[A-Za-z0-9].{2,}",
                  "message":"State the place of delivery in words, at least 3 characters (demo rule)"}]}""", d.today());
        cfg.validationRules(maker, checker, "MODULE_JOURNAL", """
                {"rules":[{"id":"R1","name":"Journal described","field":"description","check":"MIN_LENGTH","number":5,
                  "message":"A journal posted from a document describes it in at least 5 characters (demo rule)"}]}""", d.today());
        cfg.validationRules(maker, checker, "FIXED_ASSET", """
                {"rules":[{"id":"R1","name":"Property described","field":"description","check":"MIN_LENGTH","number":3},
                  {"id":"R2","name":"Unit of measure","field":"unit","check":"REQUIRED"}]}""", d.today());
        cfg.validationRules(maker, checker, "FUND_TRANSFER", """
                {"rules":[{"id":"R1","name":"Purpose explained","field":"reason","check":"MIN_LENGTH","number":10,
                  "message":"Explain the purpose of the transfer in at least 10 characters (demo rule)"}]}""", d.today());
        new ConfigDemoSupport(d.ctx()).proposeRules(maker, "CUSTOMER", List.of(
                new ConfigDemoSupport.Rule("Customer TIN", "tin", "REQUIRED", null, "Give the customer's TIN for the BIR invoice (demo rule)")),
                d.today().withDayOfYear(1).plusYears(1), "Billing policy memorandum no. 2026-11 (demo)");
    }

    @Override
    public Map<String, Integer> expected() {
        return Map.of("cfg.config_version WHERE config_key IN ('validation.CASH_RECEIPT', 'validation.PURCHASE_ORDER', 'validation.MODULE_JOURNAL',"
                + " 'validation.FIXED_ASSET', 'validation.FUND_TRANSFER') AND status = 'APPROVED'", 5,
                "cfg.config_version WHERE config_key = 'validation.CUSTOMER' AND status = 'PENDING_APPROVAL'", 1);
    }
}
