package ph.gov.pcso.fas.accountsreceivable.internal;

import static ph.gov.pcso.fas.systemconfiguration.ConfigSchema.*;

import java.util.List;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ConfigSchema;
import ph.gov.pcso.fas.systemconfiguration.ConfigSchemaContributor;

/**
 * Form of the write-off policy on Settings (Increment 161 for Increment 160's {@code ar.writeoff-policy}), checked by
 * {@link ArConfigValidator} ({@link WriteOffPolicy#parse}). Its own contributor, so Increment 160 may replace it without touching the other AR
 * forms; the registry keeps the first form of a key and the completeness test reports a second one.
 */
@Component
class WriteOffPolicySchema implements ConfigSchemaContributor {

    private static final String[] TYPES = {"AGENT=Lotto agents", "EMPLOYEE=Officers and employees", "CUSTOMER=Billing customers", "OTHER=Other debtors"};
    private static final String[] GROUNDS = {"PRESCRIBED=Claim has prescribed", "DECEASED=Debtor died leaving no estate", "INSOLVENT=Debtor insolvent",
        "CANNOT_LOCATE=Debtor cannot be located", "NO_DOCUMENTS=Records cannot be found", "UNECONOMICAL=Collection would cost more than the amount"};

    @Override
    public List<ConfigSchema> schemas() {
        return List.of(new ConfigSchema("ar.writeoff-policy", Group.AR, "Write-off policy for receivables",
                "When a receivable may be written off: per kind of debtor the minimum age, years without movement, grounds and accounts; the documents "
                        + "each ground needs; the amount bands with the approving authority and PCSO's approval levels; and whether the write-off is "
                        + "charged to the allowance or directly to expense.",
                "COA Circular No. 2016-005 as amended by COA Circular No. 2023-008; recovery per COA Circular No. 2022-001 (demo values for PCSO to confirm)",
                WriteOffPolicy.PLACEHOLDER,
                object(
                        longText("basis", "Basis").req(),
                        choice("method", "Charged to", "ALLOWANCE=Allowance for impairment", "DIRECT=Directly to expense").req(),
                        number("residualLimit", "Residual balance written off without this policy").range(0, null).unit("pesos")
                                .help("Small leftover balances; empty keeps the older write-off threshold setting"),
                        table("documentKinds", "Supporting documents",
                                text("code", "Code").req().distinct().maxLength(20),
                                text("name", "Document").req().maxLength(200)).req(),
                        table("grounds", "Grounds",
                                choice("code", "Ground", GROUNDS).req().distinct(),
                                text("name", "Name shown"),
                                list("documents", "Documents needed (codes above)", text("", "Document code").distinct()),
                                number("maxAmount", "Amount limit").range(0, null).unit("pesos").help("Required for \"collection would cost more\"")).req(),
                        table("types", "Rules per kind of debtor",
                                choice("type", "Kind of debtor", TYPES).req().distinct(),
                                bool("enabled", "Write-offs allowed"),
                                integer("minAgeYears", "Minimum age").range(0, 100).unit("years"),
                                integer("minAgeDays", "and days").range(0, 3660).unit("days"),
                                integer("dormantYears", "Years without movement").range(0, 100).unit("years"),
                                list("grounds", "Grounds allowed", choice("", "Ground", GROUNDS).distinct()),
                                list("accounts", "Receivable accounts", pick("", "Account", Picker.ACCOUNT).distinct())).req(),
                        table("bands", "Amount bands (smallest first; the last has no upper limit)",
                                number("upTo", "Up to").range(0, null).unit("pesos"),
                                text("authority", "Approving authority").req(),
                                bool("external", "Decided by COA (outside PCSO)"),
                                list("steps", "PCSO approval levels", text("", "Level")).req()).req())));
    }
}
