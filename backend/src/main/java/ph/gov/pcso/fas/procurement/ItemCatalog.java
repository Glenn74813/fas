package ph.gov.pcso.fas.procurement;

import java.util.List;
import java.util.Optional;

/**
 * The standard item codes (TOR 22.3.2), offered to procurement by the module that keeps the item master (inventory).
 * Purchase requests that name an item code must use one from here, with its unit of measure, so the same code runs
 * through the request, the order, the receipt, the stock card and the property register.
 */
public interface ItemCatalog {

    record CatalogItem(String code, String name, String unit, boolean active, boolean stocked, String standardCode) {
    }

    Optional<CatalogItem> find(String code);

    /** Active items whose code, name or standard code contains {@code text}, by code; at most {@code limit}. */
    List<CatalogItem> search(String text, int limit);
}
