package ph.gov.pcso.fas.inventory.internal;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.procurement.ItemCatalog;

/** The item master as the standard item codes of procurement (TOR 22.3.2). No access check: codes and names are not sensitive. */
@Component
class ItemCatalogAdapter implements ItemCatalog {

    private final ItemRepository items;

    ItemCatalogAdapter(ItemRepository items) {
        this.items = items;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<CatalogItem> find(String code) {
        return code == null ? Optional.empty() : items.findByItemCode(code.trim().toUpperCase(Locale.ROOT)).map(ItemCatalogAdapter::of);
    }

    @Override
    @Transactional(readOnly = true)
    public List<CatalogItem> search(String text, int limit) {
        var t = text == null ? "" : text.trim().toLowerCase(Locale.ROOT);
        return items.findAllByOrderByItemCodeAsc().stream().filter(Item::isActive)
                .filter(i -> t.isEmpty() || i.getItemCode().toLowerCase(Locale.ROOT).contains(t) || i.getName().toLowerCase(Locale.ROOT).contains(t)
                        || (i.getStandardCode() != null && i.getStandardCode().toLowerCase(Locale.ROOT).contains(t)))
                .limit(Math.max(1, Math.min(limit, 50))).map(ItemCatalogAdapter::of).toList();
    }

    private static CatalogItem of(Item i) {
        return new CatalogItem(i.getItemCode(), i.getName(), i.getUnit(), i.isActive(), i.isStocked(), i.getStandardCode());
    }
}
