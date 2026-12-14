package ph.gov.pcso.fas.fixedassets.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.documents.DocumentFormat;
import ph.gov.pcso.fas.accounting.AccountDetermination;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.accountsreceivable.EmployeeDirectory;
import ph.gov.pcso.fas.audit.AuditEntry;
import ph.gov.pcso.fas.audit.AuditTrail;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.inventory.ReceiptApi;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.procurement.PurchaseOrderApi;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.suppliers.SupplierDirectory;
import ph.gov.pcso.fas.systemconfiguration.NumberingApi;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * Asset classes and the property register (TOR 22.1, 22.4.2–22.4.4, 22.4.13, 22.8).
 * <ul>
 * <li><b>Classes</b> carry the kind (PPE or semi-expendable), and for PPE the useful life and residual value that PCSO
 * approves ({@value Fa#CLASS_WORKFLOW}); their code is the subtype of the {@code FA/…} posting rules.</li>
 * <li><b>Registration from an IAR</b>: accepted deliveries charged to an account (not stock items) become one asset
 * per unit, numbered from {@value Fa#PROPERTY_SERIES}. The class's {@code FA/ASSET} account must be the account the
 * delivery was charged to, so the register and the GL agree. Cost is the delivery's value at the PO price, split by
 * unit to the centavo. No entry is posted: the IAR already debited the asset account.</li>
 * <li><b>Opening registration</b> of property held before the system, with the depreciation already recorded,
 * approved by the property approver ({@value Fa#REGISTER_WORKFLOW}); the GL balances come from the opening journal.</li>
 * </ul>
 */
@Service
class RegisterService {

    private static final Set<Asset.Status> REPORTABLE = EnumSet.of(Asset.Status.FOR_REPAIR, Asset.Status.UNSERVICEABLE, Asset.Status.LOST, Asset.Status.STOLEN,
            Asset.Status.DAMAGED, Asset.Status.DESTROYED);

    private final AssetClassRepository classes;
    private final AssetRepository assets;
    private final AssetHistory history;
    private final ReceiptApi receipts;
    private final PurchaseOrderApi orders;
    private final SupplierDirectory suppliers;
    private final EmployeeDirectory employees;
    private final AccountDetermination rules;
    private final PostingApi posting;
    private final NumberingApi numbering;
    private final OrgDirectory org;
    private final FaSettings settings;
    private final WorkflowApi workflow;
    private final AccessGuard access;
    private final CurrentUser currentUser;
    private final BusinessClock clock;
    private final AuditTrail audit;

    private final ph.gov.pcso.fas.systemconfiguration.DataValidation validation;

    RegisterService(ph.gov.pcso.fas.systemconfiguration.DataValidation validation, AssetClassRepository classes, AssetRepository assets, AssetHistory history, ReceiptApi receipts, PurchaseOrderApi orders,
            SupplierDirectory suppliers, EmployeeDirectory employees, AccountDetermination rules, NumberingApi numbering, OrgDirectory org, FaSettings settings, WorkflowApi workflow,
            AccessGuard access, CurrentUser currentUser, BusinessClock clock, AuditTrail audit, PostingApi posting) {
        this.validation = validation;
        this.posting = posting;
        this.classes = classes;
        this.assets = assets;
        this.history = history;
        this.receipts = receipts;
        this.orders = orders;
        this.suppliers = suppliers;
        this.employees = employees;
        this.rules = rules;
        this.numbering = numbering;
        this.org = org;
        this.settings = settings;
        this.workflow = workflow;
        this.access = access;
        this.currentUser = currentUser;
        this.clock = clock;
        this.audit = audit;
    }

    // --- classes ---

    /** {@code depreciable}: false for PPE that is not depreciated, such as land or construction in progress (null = true). */
    record ClassInput(String code, String name, String kind, Integer usefulLifeMonths, BigDecimal residualPercent, Boolean depreciable) {
        ClassInput(String code, String name, String kind, Integer usefulLifeMonths, BigDecimal residualPercent) {
            this(code, name, kind, usefulLifeMonths, residualPercent, null);
        }
    }

    record ClassView(UUID id, String code, String name, String kind, Integer usefulLifeMonths, BigDecimal residualPercent, String status, String decisionReason,
            boolean depreciable, String measurement) {
    }

    @Transactional
    public ClassView requestClass(ClassInput in) {
        access.require(Fa.MANAGE); // classes are entity-wide reference data: head office (Inc 166)
        var code = in.code() == null ? "" : in.code().trim().toUpperCase(Locale.ROOT);
        if (!code.matches("^[A-Z0-9][A-Z0-9_-]{0,29}$")) {
            throw new Errors.RuleViolation("INVALID_CODE", "A class code of up to 30 letters, digits, '_' or '-' (it can appear in property numbers)");
        }
        if (classes.findByCode(code).isPresent()) {
            throw new Errors.Conflict("DUPLICATE_CLASS", "Class " + code + " exists");
        }
        if (in.name() == null || in.name().isBlank() || in.name().length() > 200) {
            throw new Errors.RuleViolation("REQUIRED", "A class name of up to 200 characters");
        }
        AssetClass.Kind kind;
        try {
            kind = AssetClass.Kind.valueOf(in.kind() == null ? "" : in.kind().trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new Errors.RuleViolation("INVALID_KIND", "The kind is PPE, SEMI_EXPENDABLE, INTANGIBLE or INVESTMENT_PROP (investment property, PAS 40)");
        }
        var depreciable = !Boolean.FALSE.equals(in.depreciable());
        if (!depreciable && kind != AssetClass.Kind.PPE && kind != AssetClass.Kind.INVESTMENT_PROP) {
            throw new Errors.RuleViolation("NOT_PPE", "Only a PPE or investment property class (land, construction in progress) can be non-depreciable");
        }
        if (kind != AssetClass.Kind.SEMI_EXPENDABLE && depreciable && (in.usefulLifeMonths() == null || in.usefulLifeMonths() <= 0 || in.residualPercent() == null
                || in.residualPercent().signum() < 0 || in.residualPercent().compareTo(BigDecimal.valueOf(100)) >= 0)) {
            throw new Errors.RuleViolation("PPE_TERMS", "PPE needs its approved useful life in months and residual value as a percentage of cost (0 to under 100)");
        }
        // the agency sets each semi-expendable's estimated useful life (COA Circular 2022-004 §4.12-4.13); it ends low-valued accountability
        if (kind == AssetClass.Kind.SEMI_EXPENDABLE && (in.usefulLifeMonths() == null || in.usefulLifeMonths() <= 0)) {
            throw new Errors.RuleViolation("USEFUL_LIFE_REQUIRED", "Give the estimated useful life in months of this semi-expendable class (COA Circular 2022-004 §4.12)");
        }
        var cls = new AssetClass(code, in.name().trim(), kind, depreciable ? in.usefulLifeMonths() : null,
                kind != AssetClass.Kind.SEMI_EXPENDABLE && depreciable ? in.residualPercent() : null, currentUser.requireId(), clock.now());
        if (!depreciable) {
            cls.notDepreciated();
        }
        var c = classes.save(cls);
        workflow.start(new WorkflowApi.StartRequest(Fa.CLASS_WORKFLOW, c.getPublicId().toString(), "Asset class " + code + " · " + c.getName()
                + (c.ppe() && c.depreciable() ? " · " + c.getUsefulLifeMonths() + " months, residual " + c.getResidualPercent().stripTrailingZeros().toPlainString() + "%"
                        : c.ppe() ? " · not depreciated" : ""),
                null, null, null, null, Set.of()));
        audit.record(AuditEntry.of(Fa.MODULE, "classes", "CLASS_REQUESTED").object("AssetClass", code).build());
        return view(c);
    }

    @Transactional
    void completeClass(WorkflowEvents.InstanceCompleted e) {
        var c = classes.findByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        switch (e.outcome()) {
            case APPROVED -> c.decided(true, e.actorUserId(), e.reason());
            case REJECTED, RETURNED, CANCELLED -> c.decided(false, e.actorUserId(), e.reason());
        }
        audit.record(AuditEntry.of(Fa.MODULE, "classes", "CLASS_" + e.outcome().name()).object("AssetClass", c.getCode()).reason(e.reason()).build());
    }

    @Transactional(readOnly = true)
    public List<ClassView> classes() {
        access.requireAny(Fa.READ); // shared reference data (Inc 166)
        return classes.findAllByOrderByCodeAsc().stream().map(RegisterService::view).toList();
    }

    static ClassView view(AssetClass c) {
        return new ClassView(c.getPublicId(), c.getCode(), c.getName(), c.getKind().name(), c.getUsefulLifeMonths(), c.getResidualPercent(), c.getStatus().name(),
                c.getDecisionReason(), c.depreciable(), c.getMeasurement());
    }

    AssetClass activeClass(String code) {
        var c = code == null ? null : classes.findByCode(code.trim().toUpperCase(Locale.ROOT)).orElse(null);
        if (c == null || c.getStatus() != AssetClass.Status.ACTIVE) {
            throw new Errors.RuleViolation("UNKNOWN_CLASS", "Choose an approved asset class");
        }
        return c;
    }

    // --- registration from an IAR ---

    /** An accepted delivery charged to an account, with how many of its units are already registered. */
    record Registrable(long iarLineId, String iarNo, String poNo, String drNo, String supplierName, LocalDate deliveryDate, String description, String unit,
            BigDecimal quantity, long registered, BigDecimal unitCost, BigDecimal amount, String fundCode, String accountCode) {
    }

    @Transactional(readOnly = true)
    public List<Registrable> registrable() {
        var visible = access.requireAny(Fa.READ);
        var out = new ArrayList<Registrable>();
        var pos = new java.util.HashMap<UUID, PurchaseOrderApi.Order>();
        for (var r : receipts.accepted()) {
            if (r.stockItem()) {
                continue;
            }
            var po = pos.computeIfAbsent(r.poId(), p -> orders.find(p).orElseThrow());
            if (!visible.allows(po.orgUnitId(), r.fundCode())) { // the ordering office's deliveries (Inc 166)
                continue;
            }
            var done = assets.countByIarLine(r.iarLineId());
            if (BigDecimal.valueOf(done).compareTo(r.quantity()) >= 0) {
                continue;
            }
            var account = po.lines().stream().filter(l -> l.id() == r.poLineId()).findFirst().map(PurchaseOrderApi.Line::accountCode).orElse(null);
            out.add(new Registrable(r.iarLineId(), r.iarNo(), r.poNo(), r.drNo(), suppliers.findById(r.supplierId()).map(SupplierDirectory.SupplierRef::name)
                    .orElse(null), r.deliveryDate(), r.description(), r.unit(), r.quantity(), done, r.unitCost(), r.amount(), r.fundCode(), account));
        }
        return out;
    }

    /** One unit to register: its own serial and model, where it is kept. */
    record UnitInput(String serialNo, String model, String location) {
    }

    record IarRegistration(long iarLineId, String classCode, UUID orgUnitId, String description, String warrantyUntil, List<UnitInput> units) {
    }

    @Transactional
    public List<AssetView> registerFromIar(IarRegistration in) {
        access.requireAny(Fa.MANAGE);
        var receipt = receipts.accepted().stream().filter(r -> r.iarLineId() == in.iarLineId()).findFirst()
                .orElseThrow(() -> new Errors.NotFound("Accepted delivery"));
        if (receipt.stockItem()) {
            throw new Errors.RuleViolation("STOCK_ITEM", "This delivery went into stock; issue it from inventory instead");
        }
        if (receipt.quantity().stripTrailingZeros().scale() > 0) {
            throw new Errors.RuleViolation("WHOLE_UNITS", "Property is registered by whole units; this delivery has " + DocumentFormat.quantity(receipt.quantity()));
        }
        var cls = activeClass(in.classCode());
        var units = in.units() == null ? List.<UnitInput>of() : in.units();
        var total = receipt.quantity().intValueExact();
        var done = (int) assets.countByIarLine(receipt.iarLineId());
        if (units.isEmpty() || done + units.size() > total) {
            throw new Errors.RuleViolation("INVALID_QUANTITY", "Register between 1 and " + (total - done) + " unit(s) of this delivery");
        }
        var po = orders.find(receipt.poId()).orElseThrow();
        var pl = po.lines().stream().filter(l -> l.id() == receipt.poLineId()).findFirst().orElseThrow();
        var assetAccount = rules.account(Fa.EVENT, "ASSET", receipt.fundCode(), cls.getCode(), receipt.deliveryDate());
        if (!assetAccount.equals(pl.accountCode())) {
            throw new Errors.RuleViolation("ACCOUNT_MISMATCH", "The delivery was charged to " + pl.accountCode() + " but class " + cls.getCode()
                    + " is kept in " + assetAccount + "; choose the class for that account");
        }
        checkThreshold(cls, receipt.unitCost(), receipt.deliveryDate());
        var unit = in.orgUnitId() == null ? org.unit(po.orgUnitId()) : org.unitOn(in.orgUnitId(), clock.today());
        if (unit.isEmpty()) {
            throw new Errors.RuleViolation("UNKNOWN_ORG_UNIT", "Choose the office accountable for the property");
        }
        access.require(Fa.MANAGE, AccessGuard.Scope.of(unit.get().id(), receipt.fundCode()));
        var start = cls.ppe() && cls.depreciable() ? Depreciation.firstMonth(receipt.deliveryDate(), settings.policy(receipt.deliveryDate()).start()) : null;
        var registeredCost = assets.costByIarLine(receipt.iarLineId());
        var each = receipt.amount().divide(receipt.quantity(), 2, RoundingMode.HALF_UP);
        var out = new ArrayList<AssetView>();
        for (int i = 0; i < units.size(); i++) {
            var u = units.get(i);
            var last = done + i + 1 == total;
            var cost = last ? receipt.amount().subtract(registeredCost) : each;
            registeredCost = registeredCost.add(cost);
            var description = blank(in.description()) == null ? receipt.description() : in.description().trim();
            var a = new Asset(new Asset.Acquisition(cls.getId(), receipt.unit(), cost, receipt.deliveryDate(),
                    cls.ppe() && cls.depreciable() ? Depreciation.residual(cost, cls.getResidualPercent()) : BigDecimal.ZERO, cls.getUsefulLifeMonths(),
                    start == null ? null : start.atEndOfMonth(), receipt.fundCode(), unit.get().id(), receipt.supplierId(), receipt.poNo(), receipt.iarNo(),
                    receipt.iarLineId(), receipt.drNo(), Asset.Source.IAR),
                    new Asset.Details(description, blank(u.model()), blank(u.serialNo()), blank(u.location()), receipt.siNo(), date(in.warrantyUntil()), null,
                            null, null, null, null), currentUser.requireId(), clock.now());
            a.itemCode(pl.itemCode());
            // TOR 1.11, 1.12: the user-defined rules for property records
            validation.enforce(AssetValidationTarget.CODE, receipt.deliveryDate(), AssetValidationTarget.subject(a, cls.getCode(), unit.get().code()),
                    "property record (unit " + (i + 1) + ")");
            assets.saveAndFlush(a);
            number(a, cls, unit.get());
            history.record(a, receipt.deliveryDate(), "ACQUIRED", "IAR", receipt.iarNo(), cost, "Registered from " + receipt.iarNo() + " (PO " + receipt.poNo()
                    + ", DR " + receipt.drNo() + ")", currentUser.requireId());
            out.add(view(a));
        }
        audit.record(AuditEntry.of(Fa.MODULE, "register", "ASSETS_REGISTERED").transactionRef(receipt.iarNo())
                .after(Map.of("units", units.size(), "class", cls.getCode())).build());
        return out;
    }

    private void number(Asset a, AssetClass cls, OrgDirectory.UnitRef unit) {
        var no = numbering.allocate(Fa.PROPERTY_SERIES, Map.of("FUND", a.getFundCode(), "ORG_UNIT", unit.code(), "CLASS", cls.getCode()), a.getAcquisitionDate(),
                Fa.PROPERTY_SERIES, a.getPublicId().toString());
        a.numbered(no.number(), no.id());
    }

    private void checkThreshold(AssetClass cls, BigDecimal unitCost, LocalDate date) {
        settings.threshold(date).ifPresent(t -> {
            if (cls.ppe() && unitCost.compareTo(t) < 0) {
                throw new Errors.RuleViolation("BELOW_THRESHOLD", "A unit cost of " + DocumentFormat.amount(unitCost) + " is below the capitalisation threshold of "
                        + DocumentFormat.amount(t) + "; choose a semi-expendable class");
            }
            if (!cls.ppe() && unitCost.compareTo(t) >= 0) {
                throw new Errors.RuleViolation("ABOVE_THRESHOLD", "A unit cost of " + DocumentFormat.amount(unitCost) + " reaches the capitalisation threshold of "
                        + DocumentFormat.amount(t) + "; choose a PPE class");
            }
        });
    }

    // --- opening registration (property held before the system) ---

    /**
     * {@code source}: OPENING (held before the system; nothing is posted), or property acquired other than by purchase
     * (GAM Vol. I ch. 10), posted when approved: DONATION (at fair value, Cr {@code FA/DONATION_SOURCE}), TRANSFER_IN from
     * another agency (at its carrying amount, with the accumulated depreciation, Cr {@code FA/TRANSFER_IN_SOURCE}) or
     * CONSTRUCTION completed (Cr {@code FA/CONSTRUCTION_IN_PROGRESS}).
     */
    record OpeningInput(String classCode, String description, String model, String serialNo, String unit, BigDecimal cost, LocalDate acquisitionDate,
            BigDecimal accumulatedDepreciation, LocalDate depreciatedThrough, String fundCode, UUID orgUnitId, String location, UUID supplierId, String reference,
            String source) {
        OpeningInput(String classCode, String description, String model, String serialNo, String unit, BigDecimal cost, LocalDate acquisitionDate,
                BigDecimal accumulatedDepreciation, LocalDate depreciatedThrough, String fundCode, UUID orgUnitId, String location, UUID supplierId, String reference) {
            this(classCode, description, model, serialNo, unit, cost, acquisitionDate, accumulatedDepreciation, depreciatedThrough, fundCode, orgUnitId, location,
                    supplierId, reference, null);
        }
    }

    private static final Map<Asset.Source, String> SOURCE_LABEL = Map.of(Asset.Source.OPENING, "Opening registration", Asset.Source.DONATION,
            "Donated property", Asset.Source.TRANSFER_IN, "Property transferred in", Asset.Source.CONSTRUCTION, "Completed construction");

    private static final Map<Asset.Source, String> SOURCE_ROLE = Map.of(Asset.Source.DONATION, "DONATION_SOURCE", Asset.Source.TRANSFER_IN,
            "TRANSFER_IN_SOURCE", Asset.Source.CONSTRUCTION, "CONSTRUCTION_IN_PROGRESS");

    @Transactional
    public AssetView registerOpening(OpeningInput in) {
        access.requireAny(Fa.MANAGE);
        var cls = activeClass(in.classCode());
        if (in.cost() == null || in.cost().signum() <= 0 || in.cost().stripTrailingZeros().scale() > 2 || in.acquisitionDate() == null
                || in.acquisitionDate().isAfter(clock.today())) {
            throw new Errors.RuleViolation("INVALID_ASSET", "The acquisition cost (centavos) and a past acquisition date are required");
        }
        if (in.description() == null || in.description().isBlank() || in.unit() == null || in.unit().isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", "Describe the property and its unit");
        }
        var fund = in.fundCode() == null ? "" : in.fundCode().trim().toUpperCase(Locale.ROOT);
        if (!org.fundIsActive(fund)) {
            throw new Errors.RuleViolation("UNKNOWN_FUND", "Choose an active fund");
        }
        var unit = in.orgUnitId() == null ? Optional.<OrgDirectory.UnitRef>empty() : org.unitOn(in.orgUnitId(), clock.today());
        if (unit.isEmpty()) {
            throw new Errors.RuleViolation("UNKNOWN_ORG_UNIT", "Choose the office accountable for the property");
        }
        access.require(Fa.MANAGE, AccessGuard.Scope.of(unit.get().id(), fund));
        if (in.reference() != null && in.reference().trim().length() > 60) {
            throw new Errors.RuleViolation("REFERENCE_TOO_LONG", "The reference (invoice, deed or transfer report number) has up to 60 characters");
        }
        Asset.Source source;
        try {
            source = in.source() == null || in.source().isBlank() ? Asset.Source.OPENING : Asset.Source.valueOf(in.source().trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new Errors.RuleViolation("INVALID_SOURCE", "The property is OPENING, DONATION, TRANSFER_IN or CONSTRUCTION");
        }
        if (source == Asset.Source.IAR) {
            throw new Errors.RuleViolation("INVALID_SOURCE", "Property received on an IAR is registered from the IAR");
        }
        if ((source == Asset.Source.DONATION || source == Asset.Source.CONSTRUCTION) && in.accumulatedDepreciation() != null
                && in.accumulatedDepreciation().signum() > 0) {
            throw new Errors.RuleViolation("INVALID_DEPRECIATION", "Donated or newly built property has no depreciation yet");
        }
                checkThreshold(cls, in.cost(), in.acquisitionDate());
        var residual = cls.ppe() && cls.depreciable() ? Depreciation.residual(in.cost(), cls.getResidualPercent()) : BigDecimal.ZERO;
        var accumulated = in.accumulatedDepreciation() == null ? BigDecimal.ZERO : in.accumulatedDepreciation();
        if (accumulated.signum() < 0 || accumulated.compareTo(in.cost().subtract(residual)) > 0 || (!cls.ppe() && accumulated.signum() > 0)) {
            throw new Errors.RuleViolation("INVALID_DEPRECIATION", "Accumulated depreciation must be between 0 and cost less residual value (PPE only)");
        }
        if (accumulated.signum() > 0 && in.depreciatedThrough() == null) {
            throw new Errors.RuleViolation("INVALID_DEPRECIATION", "Give the month end up to which the depreciation was recorded");
        }
        var start = cls.ppe() && cls.depreciable() ? Depreciation.firstMonth(in.acquisitionDate(), settings.policy(in.acquisitionDate()).start()) : null;
        var supplier = in.supplierId() == null ? null : suppliers.find(in.supplierId()).map(SupplierDirectory.SupplierRef::id).orElse(null);
        var a = new Asset(new Asset.Acquisition(cls.getId(), in.unit().trim(), in.cost(), in.acquisitionDate(), residual, cls.getUsefulLifeMonths(),
                start == null ? null : start.atEndOfMonth(), fund, unit.get().id(), supplier, null, null, null, null, source),
                new Asset.Details(in.description().trim(), blank(in.model()), blank(in.serialNo()), blank(in.location()), blank(in.reference()), null, null, null,
                        null, null, null), currentUser.requireId(), clock.now());
        if (accumulated.signum() > 0) {
            a.openingDepreciation(accumulated, YearMonth.from(in.depreciatedThrough()).atEndOfMonth());
        }
        validation.enforce(AssetValidationTarget.CODE, in.acquisitionDate(), AssetValidationTarget.subject(a, cls.getCode(), unit.get().code()),
                "property record");
        assets.saveAndFlush(a);
        workflow.start(new WorkflowApi.StartRequest(Fa.REGISTER_WORKFLOW, a.getPublicId().toString(), SOURCE_LABEL.get(source) + " · " + cls.getCode() + " · "
                + abbreviate(a.getDescription()), in.cost(), "PHP", fund, unit.get().id(), Set.of()));
        audit.record(AuditEntry.of(Fa.MODULE, "register", "OPENING_REGISTRATION_REQUESTED").object("Asset", a.getPublicId())
                .after(Map.of("cost", in.cost().toPlainString(), "accumulated", accumulated.toPlainString())).build());
        return view(a);
    }

    @Transactional
    void completeRegistration(WorkflowEvents.InstanceCompleted e) {
        var a = assets.findByPublicId(UUID.fromString(e.documentRef())).orElseThrow();
        var approved = e.outcome() == WorkflowEvents.Outcome.APPROVED;
        a.registrationDecided(approved, e.actorUserId());
        if (approved) {
            var cls = classes.findById(a.getClassId()).orElseThrow();
            var office = org.unit(a.getOrgUnitId()).orElseThrow();
            number(a, cls, office);
            var role = SOURCE_ROLE.get(a.getSource());
            if (role != null) {
                postAcquisition(a, cls, office, role);
            }
            history.record(a, a.getAcquisitionDate(), "ACQUIRED", a.getSource().name(), a.getInvoiceNo(), a.getAcquisitionCost(),
                    SOURCE_LABEL.get(a.getSource()) + (a.getAccumulatedDepreciation().signum() > 0 ? "; depreciation recorded before: "
                            + DocumentFormat.amount(a.getAccumulatedDepreciation()) : ""), e.actorUserId());
        }
        audit.record(AuditEntry.of(Fa.MODULE, "register", "OPENING_REGISTRATION_" + e.outcome().name()).object("Asset", a.getPublicId()).reason(e.reason())
                .build());
    }

    /** Dr the asset at cost; Cr any accumulated depreciation brought in and the source for the rest (GAM Vol. I ch. 10). */
    private void postAcquisition(Asset a, AssetClass cls, OrgDirectory.UnitRef office, String role) {
        var date = clock.today(); // posted when approved; the document keeps the acquisition date
        var fund = a.getFundCode();
        var text = SOURCE_LABEL.get(a.getSource()) + " " + a.getPropertyNo();
        var cost = a.getAcquisitionCost();
        var accumulated = a.getAccumulatedDepreciation();
        var lines = new java.util.ArrayList<PostingApi.Line>();
        lines.add(new PostingApi.Line(rules.account(Fa.EVENT, "ASSET", fund, cls.getCode(), date), fund, office.publicId(), cost, null, text, null, null));
        if (accumulated.signum() > 0) {
            lines.add(new PostingApi.Line(rules.account(Fa.EVENT, "ACCUMULATED_DEPRECIATION", fund, cls.getCode(), date), fund, office.publicId(), null, accumulated,
                    text, null, null));
        }
        lines.add(new PostingApi.Line(rules.account(Fa.EVENT, role, fund, cls.getCode(), date), fund, office.publicId(), null, cost.subtract(accumulated), text,
                null, null));
        posting.post(new PostingApi.PostingRequest(Fa.MODULE, "ASSET_ACQUISITION", a.getPropertyNo(), "ACQUIRED", "fa-acq:" + a.getPublicId(), a.getAcquisitionDate(), date,
                false, text, lines));
    }

    // --- details and status (TOR 22.4.4, 22.4.12, 22.8.1) ---

    @Transactional
    public AssetView updateDetails(UUID id, Asset.Details d) {
        access.requireAny(Fa.MANAGE);
        var a = assets.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Asset"));
        access.requireRecord(Fa.MANAGE, a.getOrgUnitId(), a.getFundCode(), "Asset");
        if (a.getStatus() == Asset.Status.DISPOSED || a.getStatus() == Asset.Status.REJECTED) {
            throw new Errors.Conflict("ASSET_STATUS", a.getPropertyNo() + " is " + a.getStatus());
        }
        if (d.description() == null || d.description().isBlank()) {
            throw new Errors.RuleViolation("REQUIRED", "The description is required");
        }
        a.edit(d);
        validation.enforce(AssetValidationTarget.CODE, clock.today(), AssetValidationTarget.subject(a, classes.findById(a.getClassId())
                .map(AssetClass::getCode).orElse(null), org.unit(a.getOrgUnitId()).map(OrgDirectory.UnitRef::code).orElse(null)), "property record");
        history.record(a, clock.today(), "UPDATED", null, null, null, "Details updated", currentUser.requireId());
        return view(a);
    }

    /**
     * Reports an asset for repair, unserviceable, lost, stolen, damaged or destroyed (TOR 22.4.12; RLSDDP, IIRUP), or
     * back in service. Lost or destroyed property stays on its custodian's accountability until it is disposed.
     */
    @Transactional
    public AssetView changeStatus(UUID id, String status, String reason) {
        access.requireAny(Fa.MANAGE);
        var a = assets.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Asset"));
        access.requireRecord(Fa.MANAGE, a.getOrgUnitId(), a.getFundCode(), "Asset");
        if (reason == null || reason.isBlank()) {
            throw new Errors.RuleViolation("REASON_REQUIRED", "State what happened and the report it is based on");
        }
        Asset.Status to;
        if ("IN_SERVICE".equalsIgnoreCase(status)) {
            if (a.getStatus() != Asset.Status.FOR_REPAIR) {
                throw new Errors.Conflict("ASSET_STATUS", "Only property under repair can be put back in service");
            }
            to = a.getCustodianId() == null ? Asset.Status.IN_STORAGE : Asset.Status.ISSUED;
        } else {
            try {
                to = Asset.Status.valueOf(status == null ? "" : status.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw new Errors.RuleViolation("INVALID_STATUS", "Report FOR_REPAIR, UNSERVICEABLE, LOST, STOLEN, DAMAGED, DESTROYED or IN_SERVICE");
            }
            if (!REPORTABLE.contains(to) || (a.getStatus() != Asset.Status.IN_STORAGE && a.getStatus() != Asset.Status.ISSUED
                    && a.getStatus() != Asset.Status.FOR_REPAIR)) {
                throw new Errors.Conflict("ASSET_STATUS", a.getPropertyNo() + " is " + a.getStatus() + "; it cannot be reported " + to);
            }
        }
        a.status(to);
        history.record(a, clock.today(), "STATUS", null, null, null, reason.trim(), currentUser.requireId());
        audit.record(AuditEntry.of(Fa.MODULE, "register", "ASSET_STATUS_CHANGED").object("Asset", a.getPropertyNo()).severity(AuditEntry.Severity.MEDIUM)
                .after(Map.of("status", to.name())).reason(reason).build());
        return view(a);
    }

    // --- views ---

    record AssetView(UUID id, String propertyNo, String classCode, String kind, String description, String model, String serialNo, String unit,
            BigDecimal acquisitionCost, LocalDate acquisitionDate, BigDecimal residualValue, Integer usefulLifeMonths, LocalDate depreciationStart,
            BigDecimal accumulatedDepreciation, BigDecimal accumulatedImpairment, LocalDate depreciatedThrough, BigDecimal bookValue, String fundCode, String orgUnitCode, String location,
            String supplierName, String poNo, String iarNo, String drNo, String invoiceNo, LocalDate warrantyUntil, String insurancePolicyNo,
            String insuranceCompany, BigDecimal insuranceAmount, LocalDate insuranceFrom, LocalDate insuranceTo, String source, String status,
            String custodianNo, String custodianName, boolean expensed, String itemCode, boolean heldForSale, BigDecimal revaluationSurplus) {
    }

    @Transactional(readOnly = true)
    public AssetView get(UUID id) {
        access.requireAny(Fa.READ);
        var a = assets.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Asset"));
        access.requireRecord(Fa.READ, a.getOrgUnitId(), a.getFundCode(), "Asset");
        return view(a);
    }

    /** An item on a document the caller was already allowed to see (child rows go through their parent, Inc 166). */
    AssetView line(UUID id) {
        return view(assets.findByPublicId(id).orElseThrow(() -> new Errors.NotFound("Asset")));
    }

    @Transactional(readOnly = true)
    public List<AssetView> pending() {
        var visible = access.requireAny(Fa.READ);
        return assets.findByStatusOrderByPropertyNoAsc(Asset.Status.PENDING).stream().filter(a -> visible.allows(a.getOrgUnitId(), a.getFundCode()))
                .map(this::view).toList();
    }

    AssetView view(Asset a) {
        var cls = classes.findById(a.getClassId()).orElseThrow();
        var custodian = a.getCustodianId() == null ? Optional.<EmployeeDirectory.EmployeeRef>empty() : employees.findById(a.getCustodianId());
        return new AssetView(a.getPublicId(), a.getPropertyNo(), cls.getCode(), cls.getKind().name(), a.getDescription(), a.getModel(), a.getSerialNo(),
                a.getUnit(), a.getAcquisitionCost(), a.getAcquisitionDate(), a.getResidualValue(), a.getUsefulLifeMonths(), a.getDepreciationStart(),
                a.getAccumulatedDepreciation(), a.getAccumulatedImpairment(), a.getDepreciatedThrough(), a.bookValue(), a.getFundCode(), org.unit(a.getOrgUnitId()).map(OrgDirectory.UnitRef::code)
                        .orElse(null), a.getLocation(), a.getSupplierId() == null ? null : suppliers.findById(a.getSupplierId()).map(SupplierDirectory.SupplierRef::name)
                        .orElse(null), a.getPoNo(), a.getIarNo(), a.getDrNo(), a.getInvoiceNo(), a.getWarrantyUntil(), a.getInsurancePolicyNo(),
                a.getInsuranceCompany(), a.getInsuranceAmount(), a.getInsuranceFrom(), a.getInsuranceTo(), a.getSource().name(), a.getStatus().name(),
                custodian.map(EmployeeDirectory.EmployeeRef::employeeNo).orElse(null), custodian.map(EmployeeDirectory.EmployeeRef::name).orElse(null),
                a.isExpensed(), a.getItemCode(), a.isHeldForSale(), a.getRevaluationSurplus());
    }

    private static LocalDate date(String s) {
        return s == null || s.isBlank() ? null : LocalDate.parse(s.trim());
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String abbreviate(String s) {
        return s.length() <= 60 ? s : s.substring(0, 57) + "...";
    }
}
