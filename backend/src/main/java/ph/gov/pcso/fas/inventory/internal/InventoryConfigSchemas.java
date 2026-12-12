package ph.gov.pcso.fas.inventory.internal;

import static ph.gov.pcso.fas.systemconfiguration.ConfigSchema.*;

import java.util.List;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ConfigSchema;
import ph.gov.pcso.fas.systemconfiguration.ConfigSchemaContributor;

/** Form of the requisition budget control (Increment 161), checked by RisBudgetControlValidator. */
@Component
class InventoryConfigSchemas implements ConfigSchemaContributor {

    @Override
    public List<ConfigSchema> schemas() {
        return List.of(new ConfigSchema("inv.ris-budget-control", Group.BUDGET, "Funds whose requisitions are charged to the office budget",
                "Requisitions (RIS) of these funds are checked and charged against the requesting office's budget item by item. Leave empty for none.",
                "GAM for GCs Vol. I ch. 8 (RIS); PCSO budget policy", "[\"OPERATING\"]",
                list("", "Funds", pick("", "Fund", Picker.FUND).distinct())));
    }
}
