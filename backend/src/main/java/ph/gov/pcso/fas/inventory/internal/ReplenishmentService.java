package ph.gov.pcso.fas.inventory.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.procurement.PurchaseRequestApi;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Procurement demand from the reorder list (MP 11-08; TOR 23.17): the supply officer chooses items and quantities, and a
 * draft purchase request is saved in procurement for the warehouse's office, each line at the given estimate or else the
 * item's average cost in the warehouse and charged to the item category's inventory account ({@code INVENTORY/STOCK}). The draft
 * is then reviewed, priced and submitted in procurement as usual.
 */
@Service
class ReplenishmentService {

    private final ItemRepository items;
    private final ItemCategoryRepository categories;
    private final WarehouseRepository warehouses;
    private final StockBalanceRepository balances;
    private final AccountDetermination rules;
    private final PurchaseRequestApi requests;
    private final OrgDirectory org;
    private final AccessGuard access;
    private final BusinessClock clock;
    private final AuditTrail audit;

    ReplenishmentService(ItemRepository items, ItemCategoryRepository categories, WarehouseRepository warehouses, StockBalanceRepository balances,
            AccountDetermination rules, PurchaseRequestApi requests, OrgDirectory org, AccessGuard access, BusinessClock clock, AuditTrail audit) {
        this.items = items;
        this.categories = categories;
        this.warehouses = warehouses;
        this.balances = balances;
        this.rules = rules;
        this.requests = requests;
        this.org = org;
        this.access = access;
        this.clock = clock;
        this.audit = audit;
    }

    /** @param unitCost the estimate; when blank, the item's average cost in the warehouse */
    record LineInput(String itemCode, BigDecimal quantity, BigDecimal unitCost) {

        LineInput(String itemCode, BigDecimal quantity) {
            this(itemCode, quantity, null);
        }
    }

    record Request(UUID warehouseId, String fundCode, String category, String purpose, LocalDate requiredBy, List<LineInput> lines) {
    }

    @Transactional
    public PurchaseRequestApi.Drafted draft(Request in) {
        access.requireAny(MasterDataService.READ);
        var wh = in.warehouseId() == null ? null : warehouses.findByPublicId(in.warehouseId()).orElse(null);
        if (wh == null || !wh.isActive()) {
            throw new Errors.RuleViolation("UNKNOWN_WAREHOUSE", "Choose an active warehouse");
        }
        var fund = in.fundCode() == null ? "" : in.fundCode().trim().toUpperCase(Locale.ROOT);
        // the warehouse's office and fund; the PR itself is checked against proc:pr:create there (Inc 166)
        access.require(MasterDataService.READ, AccessGuard.Scope.of(wh.getOrgUnitId(), fund));
        var input = in.lines() == null ? List.<LineInput>of() : in.lines();
        if (input.isEmpty() || input.size() > 200) {
            throw new Errors.RuleViolation("REQUIRED", "Choose 1 to 200 items to request");
        }
        var today = clock.today();
        var lines = new ArrayList<PurchaseRequestApi.DraftLine>();
        for (int i = 0; i < input.size(); i++) {
            var l = input.get(i);
            var item = l.itemCode() == null ? null : items.findByItemCode(l.itemCode().trim().toUpperCase(Locale.ROOT)).orElse(null);
            if (item == null || !item.isActive()) {
                throw new Errors.RuleViolation("UNKNOWN_ITEM", "Line " + (i + 1) + ": an active item from the item master");
            }
            if (l.quantity() == null || l.quantity().signum() <= 0) {
                throw new Errors.RuleViolation("INVALID_QUANTITY", item.getItemCode() + ": a positive quantity");
            }
            var cat = categories.findById(item.getCategoryId()).orElseThrow().getCode();
            var b = balances.findByItemId(item.getId()).stream().filter(x -> x.getWarehouseId() == wh.getId() && x.getFundCode().equals(fund)
                    && x.getQuantity().signum() > 0).findFirst();
            var unitCost = l.unitCost() != null && l.unitCost().signum() > 0 ? l.unitCost().setScale(2, RoundingMode.HALF_UP)
                    : b.map(x -> x.getTotalCost().divide(x.getQuantity(), 2, RoundingMode.HALF_UP)).orElse(BigDecimal.ZERO);
            if (unitCost.signum() <= 0) {
                throw new Errors.RuleViolation("UNIT_COST_REQUIRED", item.getItemCode() + ": there is no stock to take an average cost from; give an estimated unit cost");
            }
            lines.add(new PurchaseRequestApi.DraftLine(item.getItemCode(), item.getName(), item.getUnit(), l.quantity(), unitCost,
                    rules.account("INVENTORY", "STOCK", fund, cat, today)));
        }
        var office = org.unit(wh.getOrgUnitId()).orElseThrow();
        var purpose = in.purpose() == null || in.purpose().isBlank() ? "Replenishment of " + wh.getCode() + " stock at or below the reorder point" : in.purpose().trim();
        var drafted = requests.draft(new PurchaseRequestApi.Draft(fund, office.publicId(), in.category(), purpose, in.requiredBy(), lines));
        audit.record(AuditEntry.of(MasterDataService.MODULE, "replenishment", "REPLENISHMENT_PR_DRAFTED").object("PurchaseRequest", drafted.id())
                .transactionRef(wh.getCode()).after(Map.of("items", lines.size())).build());
        return drafted;
    }
}
