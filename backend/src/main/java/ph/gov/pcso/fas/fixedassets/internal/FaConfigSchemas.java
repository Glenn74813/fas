package ph.gov.pcso.fas.fixedassets.internal;

import static ph.gov.pcso.fas.systemconfiguration.ConfigSchema.*;

import java.util.List;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ConfigSchema;
import ph.gov.pcso.fas.systemconfiguration.ConfigSchemaContributor;

/** Forms of the property settings (Increment 161), checked by FaConfigValidator. Listed under the general ledger. */
@Component
class FaConfigSchemas implements ConfigSchemaContributor {

    @Override
    public List<ConfigSchema> schemas() {
        return List.of(
                new ConfigSchema("fa.asset-images", Group.GL, "Limits on property photos",
                        "How many photos an item of property may have, how large each may be, and how long a removed photo is kept.",
                        "PCSO policy (demo limits); RA 9470 for retention", "{\"maxPerAsset\":6,\"maxMegabytes\":5,\"retainYears\":10}",
                        object(
                                integer("maxPerAsset", "Photos per item").req().range(1, 100),
                                integer("maxMegabytes", "Size of one photo (MB)").req().range(1, 25),
                                integer("retainYears", "Keep a removed photo for").req().range(0, 50).unit("years"))),
                new ConfigSchema("fa.depreciation-policy", Group.GL, "Start of depreciation",
                        "The first month newly acquired property is depreciated (straight line over the class's useful life, to its residual value).",
                        "COA Circular 2017-004; PAS 16 ¶55", "{\"start\":\"NEXT_MONTH\"}",
                        object(choice("start", "Depreciation starts", "SAME_MONTH=In the month of acquisition", "NEXT_MONTH=In the month after acquisition",
                                "MID_MONTH=Same month if acquired by the 15th, else the next").req())),
                new ConfigSchema("fa.disposal-modes", Group.GL, "Modes of disposal",
                        "The approved ways property may be disposed of, and whether each can bring proceeds.",
                        "COA Circular 89-296 (disposal of government property)",
                        "[{\"code\":\"PUBLIC_AUCTION\",\"name\":\"Public auction\",\"proceeds\":true},{\"code\":\"DESTRUCTION\",\"name\":\"Destruction\",\"proceeds\":false}]",
                        table("", "Modes",
                                text("code", "Code").req().distinct().pattern("^[A-Z][A-Z0-9_]{0,29}$"),
                                text("name", "Name").req(),
                                bool("proceeds", "Can bring proceeds")).req()),
                new ConfigSchema("fa.tag-fields", Group.GL, "Fields in the property tag's code",
                        "What the 2D code on each property tag carries besides the tag number.",
                        "PCSO choice (property tags, TOR 22)", "[\"PROPERTY_NO\",\"DESCRIPTION\",\"SERIAL_NO\",\"OFFICE\"]",
                        list("", "Fields", choice("", "Field", "PROPERTY_NO=Property no.", "DESCRIPTION=Description", "CLASS=Class", "SERIAL_NO=Serial no.",
                                "MODEL=Model", "FUND=Fund", "OFFICE=Office", "ACQUISITION_DATE=Date acquired", "ACQUISITION_COST=Cost",
                                "CUSTODIAN=Custodian", "LOCATION=Location").distinct())));
    }
}
