package ph.gov.pcso.fas.integration.internal;

import static ph.gov.pcso.fas.systemconfiguration.ConfigSchema.*;

import java.util.List;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ConfigSchema;
import ph.gov.pcso.fas.systemconfiguration.ConfigSchemaContributor;

/** Forms of the integration settings (Increment 161); event subscriptions are checked by SubscriptionValidator. */
@Component
class IntegrationConfigSchemas implements ConfigSchemaContributor {

    @Override
    public List<ConfigSchema> schemas() {
        return List.of(
                new ConfigSchema("intg.event-subscriptions", Group.INTEGRATIONS, "Events sent to other PCSO systems",
                        "Which completed approvals are sent to which outbound channel, optionally only for some document kinds and outcomes.",
                        "TOR 27 (integration); PCSO interface agreements (demo)",
                        "[{\"event\":\"WORKFLOW_COMPLETED\",\"channel\":\"HRIS\",\"documentTypes\":[],\"outcomes\":[\"APPROVED\"]}]",
                        table("", "Subscriptions",
                                choice("event", "Event", "WORKFLOW_COMPLETED=An approval is completed").req(),
                                text("channel", "Channel").req().pattern("[A-Za-z0-9]{1,30}").help("The name of a configured outbound channel"),
                                list("documentTypes", "Document kinds (empty: all)", pick("", "Document kind", Picker.DOCUMENT_KIND).distinct()),
                                list("outcomes", "Outcomes (empty: all)", choice("", "Outcome", "APPROVED=Approved", "REJECTED=Rejected",
                                        "RETURNED=Returned for correction", "CANCELLED=Cancelled").distinct()))),
                new ConfigSchema("intg.feeds.accounts", Group.INTEGRATIONS, "Accounts the PCSO system feeds post to",
                        "The funds and accounts used when the charity (CSIS) and payroll (HRIS) feeds are posted. A field left empty takes the "
                                + "built-in demo account.",
                        "COA Circular 2020-001 (Revised Chart of Accounts); demo accounts until PCSO confirms",
                        "{\"csisFund\":\"CHARITY\",\"payrollFund\":\"OPERATING\"}",
                        object(
                                pick("csisFund", "Fund of charity assistance", Picker.FUND),
                                pick("csisCharge", "Charity assistance expense", Picker.ACCOUNT),
                                pick("payrollFund", "Fund of the payroll", Picker.FUND),
                                pick("salaries", "Salaries and wages", Picker.ACCOUNT),
                                pick("pera", "PERA", Picker.ACCOUNT),
                                pick("dueBir", "Due to BIR", Picker.ACCOUNT),
                                pick("dueGsis", "Due to GSIS", Picker.ACCOUNT),
                                pick("duePagibig", "Due to Pag-IBIG", Picker.ACCOUNT),
                                pick("duePhilhealth", "Due to PhilHealth", Picker.ACCOUNT),
                                pick("netPay", "Net pay payable", Picker.ACCOUNT),
                                pick("cashInBank", "Cash in bank", Picker.ACCOUNT))));
    }
}
