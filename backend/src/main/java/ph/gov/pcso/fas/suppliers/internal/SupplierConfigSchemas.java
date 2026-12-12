package ph.gov.pcso.fas.suppliers.internal;

import static ph.gov.pcso.fas.systemconfiguration.ConfigSchema.*;

import java.util.List;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ConfigSchema;
import ph.gov.pcso.fas.systemconfiguration.ConfigSchemaContributor;

/** Form of the supplier account groups (Increment 161), checked by SupplierAccountGroupsValidator. */
@Component
class SupplierConfigSchemas implements ConfigSchemaContributor {

    @Override
    public List<ConfigSchema> schemas() {
        return List.of(new ConfigSchema("sup.account-groups", Group.AP, "Supplier and claimant account groups",
                "Groups of suppliers and claimants: how their codes are numbered, their control account, the fields each must have and limits "
                        + "such as one-time suppliers. A group that suppliers use cannot be removed.",
                "TOR 12.2-12.4, 12.9; PCSO policy (demo groups)",
                "[{\"code\":\"REGULAR\",\"name\":\"Regular suppliers\",\"kind\":\"SUPPLIER\",\"oneTime\":false,\"series\":\"SUPPLIER_REGULAR\","
                        + "\"requiredFields\":[\"address\",\"tin\"],\"confidential\":false,\"manualCode\":true,\"active\":true}]",
                table("", "Groups",
                        text("code", "Code").req().distinct().pattern("[A-Z0-9_]{2,20}"),
                        text("name", "Name").req(),
                        choice("kind", "Kind", "SUPPLIER=Suppliers", "CLAIMANT=Claimants").req(),
                        bool("oneTime", "One-time"),
                        pick("series", "Numbering series of codes", Picker.SERIES).help("Needed unless codes are entered by hand"),
                        pick("reconciliationAccount", "Control account", Picker.ACCOUNT),
                        list("requiredFields", "Required fields", choice("", "Field", "address=Address", "tin=TIN", "contactPerson=Contact person",
                                "phoneOrFax=Phone or fax", "phone=Phone", "fax=Fax", "email=E-mail", "paymentTermsDays=Payment terms",
                                "tradeName=Trade name", "philgepsNo=PhilGEPS no.", "taxCategory=Tax category").distinct()),
                        integer("maxVouchers", "Most vouchers (empty: no limit)").range(1, null),
                        bool("confidential", "Confidential"),
                        bool("manualCode", "Codes entered by hand"),
                        bool("active", "Active")).req()));
    }
}
