package ph.gov.pcso.fas.procurement.internal;

import static ph.gov.pcso.fas.systemconfiguration.ConfigSchema.*;

import java.util.List;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ConfigSchema;
import ph.gov.pcso.fas.systemconfiguration.ConfigSchemaContributor;

/** Form of the purchase request categories (Increment 161), checked by ProcConfigValidator. */
@Component
class ProcConfigSchemas implements ConfigSchemaContributor {

    @Override
    public List<ConfigSchema> schemas() {
        return List.of(new ConfigSchema("proc.pr-categories", Group.AP, "Purchase request categories",
                "Categories purchase requests are reported by. Once a list is approved every purchase request uses one of them.",
                "TOR 24.1.4; PCSO policy (demo categories)",
                "[{\"code\":\"SUPPLIES\",\"name\":\"Office supplies\"},{\"code\":\"EQUIPMENT\",\"name\":\"Equipment\"}]",
                table("", "Categories", text("code", "Code").req().distinct(), text("name", "Name").req())));
    }
}
