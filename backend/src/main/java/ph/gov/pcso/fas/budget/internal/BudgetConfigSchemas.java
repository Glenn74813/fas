package ph.gov.pcso.fas.budget.internal;

import static ph.gov.pcso.fas.systemconfiguration.ConfigSchema.*;

import java.util.List;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ConfigSchema;
import ph.gov.pcso.fas.systemconfiguration.ConfigSchemaContributor;

/** Form of the budget expense classes (Increment 161), checked by ExpenseClassesValidator. */
@Component
class BudgetConfigSchemas implements ConfigSchemaContributor {

    @Override
    public List<ConfigSchema> schemas() {
        return List.of(new ConfigSchema("bud.expense-classes", Group.BUDGET, "Expense classes of the budget registries",
                "Which accounts belong to Personnel Services, MOOE and Capital Outlays (and any other class). An account takes the class of its "
                        + "longest matching account prefix.",
                "DBM UACS object codes; COA-DBM Joint Circular 2014-1 (registries of budget, utilization and disbursements)",
                "{\"PS\":[\"501\"],\"MOOE\":[\"502\"],\"CO\":[\"106\"]}",
                map("", "Classes", text("", "Class").pattern("[A-Z][A-Z0-9_]{0,19}"),
                        list("", "Account prefixes", pick("", "Account or group", Picker.ACCOUNT_PREFIX))).req()));
    }
}
