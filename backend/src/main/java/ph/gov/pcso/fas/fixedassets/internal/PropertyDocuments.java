package ph.gov.pcso.fas.fixedassets.internal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.accountsreceivable.EmployeeDirectory;
import ph.gov.pcso.fas.documents.ReportDocuments;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.security.OfficeFilter;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The COA property forms and registers (GAM Appendices 59–76 and Annexes A.1–A.7; TOR 22.9), printed through PCSO's
 * approved templates: the PAR, ICS and PTR of one document, the property card and PPE ledger card of one asset, the
 * physical count reports of one count, and the period reports and registers of the property office.
 */
@Component
class PropertyDocuments extends ReportDocuments {

    private final AccountabilityService accountabilities;
    private final TransferService transfers;
    private final RegisterService register;
    private final FaReports reports;
    private final PropertyForms forms;
    private final PropertyCountService counts;
    private final DepreciationService depreciation;
    private final DisposalService disposals;
    private final OrgDirectory org;
    private final EmployeeDirectory employees;
    private final JdbcClient jdbc;
    private final AccessGuard access;
    private final BusinessClock clock;
    private final PpeRollForward rollForward;
    private final GatePassService gatePasses;

    PropertyDocuments(AccountabilityService accountabilities, TransferService transfers, RegisterService register, FaReports reports, PropertyForms forms,
            PropertyCountService counts, DepreciationService depreciation, DisposalService disposals, OrgDirectory org, EmployeeDirectory employees, JdbcClient jdbc, AccessGuard access,
            BusinessClock clock, PpeRollForward rollForward, GatePassService gatePasses) {
        this.rollForward = rollForward;
        this.gatePasses = gatePasses;
        this.accountabilities = accountabilities;
        this.transfers = transfers;
        this.register = register;
        this.reports = reports;
        this.forms = forms;
        this.counts = counts;
        this.depreciation = depreciation;
        this.disposals = disposals;
        this.org = org;
        this.employees = employees;
        this.jdbc = jdbc;
        this.access = access;
        this.clock = clock;
    }

    private static final String PERIOD = "a period, from:to (e.g. 2026-01-01:2026-11-10)";
    private static final String AS_OF = "an as-of date (e.g. 2026-11-10)";
    private static final List<String> REGISTER = List.of("periodLabel", "count", "copyLabel", "printedBy", "printedAt");

    /** Readers of the property screens see the history of these documents (TOR 1.8); pseudo-types without a workflow show the audit trail. */
    @Override
    public Map<String, String> timelinePermissions() {
        return java.util.stream.Stream.of("FA_ADJUSTMENT", "FA_LEASE", "FA_CLASS", "FA_REGISTER", "FA_TRANSFER", "FA_DEPRECIATION", "FA_DISPOSAL", "FA_COUNT",
                "FA_IMPAIRMENT", "FA_ASSET").collect(java.util.stream.Collectors.toMap(t -> t, t -> Fa.READ));
    }

    @Override
    protected LocalDate today() {
        return clock.today();
    }

    @Override
    protected List<Report> reports() {
        return List.of(
                new Report("PROPERTY_ACKNOWLEDGMENT_RECEIPT", "Property Acknowledgment Receipt (PAR)", "the PAR's ID",
                        List.of("parNo", "date", "fundCluster", "receivedBy", "position", "office", "positionOffice", "status", "total",
                                "lines[quantity, unit, description, propertyNo, dateAcquired, amount]", "copyLabel", "printedBy", "printedAt"),
                        r -> accountability(r, "PAR")),
                new Report("INVENTORY_CUSTODIAN_SLIP", "Inventory Custodian Slip (ICS)", "the ICS's ID",
                        List.of("icsNo", "date", "fundCluster", "receivedBy", "position", "office", "positionOffice", "status", "total",
                                "lines[quantity, unit, unitCost, totalCost, description, itemNo, usefulLife]", "copyLabel", "printedBy", "printedAt"),
                        r -> accountability(r, "ICS")),
                new Report("PROPERTY_TRANSFER_REPORT", "Property Transfer Report (PTR)", "the transfer's ID",
                        List.of("ptrNo", "date", "fundCluster", "fromOfficer", "toOfficer", "isDonation", "isReassignment", "isRelocate", "isOthers", "othersLabel",
                                "reason", "status", "total", "lines[dateAcquired, propertyNo, description, amount, condition]", "copyLabel", "printedBy", "printedAt"),
                        this::transfer),
                new Report("INVENTORY_TRANSFER_REPORT", "Inventory Transfer Report (ITR) of semi-expendable property", "the transfer's ID",
                        List.of("ptrNo", "date", "fundCluster", "fromOfficer", "toOfficer", "isDonation", "isReassignment", "isRelocate", "isOthers", "othersLabel",
                                "reason", "status", "total", "lines[dateAcquired, propertyNo, icsNo, description, amount, condition]", "copyLabel", "printedBy",
                                "printedAt"),
                        this::transfer),
                new Report("RRSP", "Receipt of Returned Semi-expendable Property (RRSP)", "the return's ID",
                        List.of("rrspNo", "date", "returnedBy", "reason", "status", "lines[description, quantity, icsNo, endUser, remarks]", "copyLabel", "printedBy",
                                "printedAt"),
                        this::returned),
                new Report("PROPERTY_CARD", "Property Card", "the asset's ID",
                        List.of("propertyNo", "article", "description", "fundCluster", "usefulLife", "custodian", "condition", "accumulated", "bookValue",
                                "lines[date, reference, receiptQty, unitCost, totalCost, issueQty, officer, balanceQty, amount, remarks]", "copyLabel", "printedBy",
                                "printedAt"),
                        this::propertyCard),
                new Report("PPE_LEDGER_CARD", "Property, Plant and Equipment Ledger Card", "the asset's ID",
                        List.of("propertyNo", "article", "description", "fundCluster", "usefulLife", "rate", "custodian",
                                "lines[date, reference, receiptQty, unitCost, totalCost, accumulatedDepreciation, accumulatedImpairment, adjustment, adjustedCost, repairNature, repairAmount]",
                                "copyLabel", "printedBy", "printedAt"),
                        this::ledgerCard),
                new Report("RPCPPE", "Report on the Physical Count of Property, Plant and Equipment (RPCPPE)",
                        "the PPE count's ID; accountable=, designation=, assumed= the accountable officer, position and date of assumption",
                        List.of("countNo", "asOf", "fundCluster", "office", "committee", "status", "propertyType", "accountableOfficer", "designation", "assumedOn",
                                "rows[article, description, propertyNo, unit, unitValue, perCard, perCount, shortageQty, shortageValue, remarks]", "copyLabel", "printedBy",
                                "printedAt"),
                        r -> count(r, "PPE")),
                new Report("RPCSP", "Report on the Physical Count of Semi-expendable Property (RPCSP)",
                        "the semi-expendable count's ID; accountable=, designation=, assumed= the accountable officer, position and date of assumption",
                        List.of("countNo", "asOf", "fundCluster", "office", "committee", "status", "propertyType", "accountableOfficer", "designation", "assumedOn",
                                "rows[article, description, propertyNo, unit, unitValue, perCard, perCount, shortageQty, shortageValue, remarks]", "copyLabel", "printedBy",
                                "printedAt"),
                        r -> count(r, "SEMI_EXPENDABLE")),
                new Report("IIRUP", "Inventory and Inspection Report of Unserviceable Property (IIRUP/IIRUSP)", AS_OF + "; kind=PPE or SEMI_EXPENDABLE",
                        List.of("title", "asOf", "rows[acquired, description, propertyNo, quantity, unitCost, totalCost, accumulatedDepreciation, accumulatedImpairment, carryingAmount, remarks, isSale, isTransfer, isDestruction, others, disposalTotal, appraised, orNo, saleAmount]",
                                "totals.totalCost", "totals.carryingAmount", "copyLabel", "printedBy", "printedAt"),
                        this::unserviceable),
                new Report("IIRUSP", "Inventory and Inspection Report of Unserviceable Semi-expendable Property (IIRUSP)", AS_OF,
                        List.of("title", "asOf", "rows[acquired, description, propertyNo, quantity, unitCost, totalCost, accumulatedImpairment, carryingAmount, remarks, isSale, isTransfer, isDestruction, others, disposalTotal, appraised, orNo, saleAmount]",
                                "totals.totalCost", "totals.carryingAmount", "copyLabel", "printedBy", "printedAt"),
                        r -> unserviceable(new Request(r.ref(), with(r.params(), "kind", "SEMI_EXPENDABLE"), r.today()))),
                new Report("WASTE_MATERIALS_REPORT", "Waste Materials Report (WMR)", PERIOD,
                        List.of("periodLabel", "date", "rows[itemNo, quantity, unit, description, orNo, orDate, amount]", "total", "copyLabel", "printedBy", "printedAt"),
                        this::waste),
                new Report("RLSDDP", "Report of Lost, Stolen, Damaged or Destroyed Property (RLSDDP/RLSDDSP)", PERIOD + "; kind=PPE or SEMI_EXPENDABLE; propertyNo= for one item",
                        List.of("title", "rlsddpNo", "date", "office", "custodian", "isLost", "isStolen", "isDamaged", "isDestroyed", "circumstances",
                                "rows[propertyNo, description, cost]", "total", "copyLabel", "printedBy", "printedAt"),
                        this::loss),
                new Report("RLSDDSP", "Report of Lost, Stolen, Damaged or Destroyed Semi-expendable Property (RLSDDSP)", PERIOD + "; propertyNo= for one item",
                        List.of("title", "rlsddpNo", "date", "office", "custodian", "isLost", "isStolen", "isDamaged", "isDestroyed", "circumstances",
                                "rows[propertyNo, description, cost]", "total", "copyLabel", "printedBy", "printedAt"),
                        r -> loss(new Request(r.ref(), with(r.params(), "kind", "SEMI_EXPENDABLE"), r.today()))),
                new Report("RSPI", "Report of Semi-expendable Property Issued (RSPI)", PERIOD,
                        List.of("periodLabel", "date", "rows[icsNo, rcCode, propertyNo, description, unit, quantity, unitCost, amount]", "total", "copyLabel",
                                "printedBy", "printedAt"),
                        this::rspi),
                new Report("REGSPI", "Registry of Semi-expendable Property Issued (RegSPI)", PERIOD,
                        List.of("periodLabel", "rows[date, reference, propertyNo, description, usefulLife, issuedQty, issuedTo, returnedQty, returnedFrom, disposedQty, balanceQty, amount, remarks]",
                                "total", "copyLabel", "printedBy", "printedAt"),
                        this::regspi),
                new Report("SEMI_EXPENDABLE_PROPERTY_CARD", "Semi-expendable Property Card (SPC)", PERIOD + "; classCode= the semi-expendable class",
                        List.of("classCode", "className", "periodLabel",
                                "lines[date, reference, receiptQty, unitCost, receiptAmount, itemNo, issueQty, officer, issueAmount, balanceQty, balanceAmount, remarks]",
                                "openingQty", "openingAmount", "copyLabel", "printedBy", "printedAt"),
                        this::semiCard),
                new Report("SEMI_EXPENDABLE_LEDGER_CARD", "Semi-expendable Property Ledger Card (SPLC)", PERIOD + "; classCode= the semi-expendable class",
                        List.of("classCode", "className", "periodLabel",
                                "lines[date, reference, receiptQty, unitCost, receiptAmount, itemNo, issueQty, officer, issueAmount, balanceQty, balanceAmount, remarks]",
                                "openingQty", "openingAmount", "copyLabel", "printedBy", "printedAt"),
                        this::semiCard),
                new Report("LAPSING_SCHEDULE", "Schedule of Depreciation (Lapsing Schedule)",
                        AS_OF + "; classCode= to limit to a class; dimensionUnitId= (and dimensionAsOf=REPORT_DATE or CURRENT) for the offices under a sector, region, branch …",
                        List.of("asOf", "coverage", "groups[className, rows[propertyNo, description, acquired, cost, residual, lifeYears, monthly, annual, thisYear, accumulated, bookValue], subtotal.cost, subtotal.residual, subtotal.monthly, subtotal.annual, subtotal.thisYear, subtotal.accumulated, subtotal.bookValue]",
                                "total.cost", "total.accumulated", "total.bookValue", "copyLabel", "printedBy", "printedAt"),
                        this::lapsing),
                new Report("PPE_ROLL_FORWARD", "Property, plant and equipment: movements for the year (roll-forward)", AS_OF,
                        List.of("asOf", "year", "rows[account, costOpening, additions, deductions, costClosing, accumulatedOpening, accumulatedAdditions, accumulatedDeductions, accumulatedClosing, carrying, isTotal]",
                                "copyLabel", "printedBy", "printedAt"),
                        this::rollForward),
                new Report("PROPERTY_INVENTORY_FORM", "Property Inventory Form (per accountable officer)", "the employee's ID; asOf=",
                        List.of("officer", "employeeNo", "position", "asOf", "rows[propertyNo, description, docNo, acquired, cost, location, status]", "count", "total",
                                "copyLabel", "printedBy", "printedAt"),
                        this::inventoryForm),
                new Report("ASSET_MASTER_LIST", "Asset Master List",
                        AS_OF + "; classCode=, kind=, status=; dimensionUnitId= (and dimensionAsOf=REPORT_DATE or CURRENT) for the offices under a sector, region, branch …",
                        List.of("asOf", "coverage", "rows[propertyNo, description, article, kind, serialNo, model, acquired, cost, bookValue, lifeYears, custodian, office, location, docNo, status]",
                                "count", "total.cost", "total.bookValue", "copyLabel", "printedBy", "printedAt"),
                        this::masterList),
                new Report("PAR_REGISTER", "Property Acknowledgment Receipts (PAR) Issued", PERIOD,
                        with(REGISTER, "rows[docNo, date, propertyNo, description, custodian, office, quantity, unitCost, amount]", "total"), r -> accRegister(r, "PAR")),
                new Report("ICS_REGISTER", "Inventory Custodian Slips (ICS) Issued", PERIOD,
                        with(REGISTER, "rows[docNo, date, propertyNo, description, custodian, office, quantity, unitCost, amount]", "total"), r -> accRegister(r, "ICS")),
                new Report("PROPERTY_TRANSACTIONS", "Property Card Transactions", PERIOD,
                        with(REGISTER, "rows[date, propertyNo, description, transaction, reference, custodian, office, amount]"), this::transactions),
                new Report("RTA_REGISTER", "Transfers of Accountability", PERIOD,
                        with(REGISTER, "rows[reference, date, propertyNo, description, from, to, reason, status, cost]", "total"), this::transferRegister),
                new Report("DISPOSAL_REGISTER", "Unserviceable Property Inspected and Disposed (IIRUP/WMR register)", PERIOD,
                        with(REGISTER, "rows[docNo, date, propertyNo, description, mode, quantity, cost, bookValue, proceeds, reason]", "total.cost", "total.proceeds"),
                        this::disposalRegister),
                new Report("RLSDDP_REGISTER", "Lost, Stolen, Damaged or Destroyed Property (RLSDDP register)", PERIOD,
                        with(REGISTER, "rows[date, propertyNo, description, custodian, office, reportedAs, cost, carryingAmount]", "total"), this::lossRegister),
                new Report("PROPERTY_COUNTS", "Physical Counts of Property", PERIOD,
                        with(REGISTER, "rows[countNo, date, report, office, status, expected, found, missing, missingValue, committee]"), this::countRegister),
                new Report("GATE_PASS_REGISTER", "Gate Passes Issued", PERIOD + "; status= RELEASED or RETURNED",
                        with(REGISTER, "rows[passNo, released, propertyNo, description, carriedBy, purpose, expectedBack, returned, status]"), this::gatePassRegister),
                new Report("COS_UNDERTAKING", "Letter of Undertaking (Contract of Service Personnel)", "the employee's ID; asOf=",
                        List.of("date", "worker", "office", "position", "employmentLabel", "rows[no, docNo, description, quantity, amount, issued]", "count",
                                "total", "copyLabel", "printedBy", "printedAt"),
                        this::cosUndertaking));
    }

    private static List<String> with(List<String> base, String... more) {
        var out = new ArrayList<>(base);
        out.addAll(List.of(more));
        return out;
    }

    // --- one document ---

    private Map<String, Object> accountability(Request r, String type) {
        var a = accountabilities.get(r.id(type));
        if (!a.type().equals(type)) {
            throw new Errors.NotFound(type + " " + r.ref());
        }
        var lines = new ArrayList<Map<String, Object>>();
        for (var l : a.lines()) {
            var asset = register.line(l.assetId());
            lines.add(row("quantity", "1", "unit", l.unit(), "description", l.description() + (l.serialNo() == null ? "" : " (S/N: " + l.serialNo() + ")"),
                    "propertyNo", l.propertyNo(), "itemNo", l.propertyNo(), "dateAcquired", date(asset.acquisitionDate()), "amount", amount(l.cost()),
                    "unitCost", amount(l.cost()), "totalCost", amount(l.cost()), "usefulLife", life(asset.usefulLifeMonths())));
        }
        var m = new HashMap<String, Object>();
        m.put(type.equals("PAR") ? "parNo" : "icsNo", a.docNo() == null ? "(not yet numbered)" : a.docNo());
        m.put("date", date(a.issueDate()));
        m.put("fundCluster", text(a.fundCode()));
        m.put("receivedBy", text(a.employeeName()));
        m.put("position", text(a.position()));
        m.put("office", officeName(a.orgUnitCode()));
        m.put("positionOffice", String.join(", ", java.util.stream.Stream.of(text(a.position()), officeName(a.orgUnitCode())).filter(x -> x != null && !x.isBlank()).toList()));
        m.put("status", words(a.status()));
        m.put("total", amount(a.totalCost()));
        m.put("lines", padded(lines, 15));
        return trail(m, List.of(), a.id(), a.docNo());
    }

    private Map<String, Object> transfer(Request r) {
        var t = transfers.get(r.id("Transfer"));
        var lines = new ArrayList<Map<String, Object>>();
        for (var l : t.lines()) {
            var asset = register.line(l.assetId());
            lines.add(row("dateAcquired", date(asset.acquisitionDate()), "propertyNo", l.propertyNo(), "icsNo", icsOf(l.assetId()), "description", l.description(),
                    "amount", amount(l.cost()), "condition", words(l.condition())));
        }
        var m = new HashMap<String, Object>();
        m.put("ptrNo", t.docNo() == null ? "(not yet numbered)" : t.docNo());
        m.put("date", date(t.date()));
        m.put("fundCluster", "");
        m.put("fromOfficer", text(t.fromEmployee()));
        m.put("toOfficer", t.toEmployee() != null ? t.toEmployee() : "Property and Supply Office" + (t.toOrgUnitCode() == null ? "" : " (" + t.toOrgUnitCode() + ")"));
        var reassignment = "TRANSFER".equals(t.type());
        m.put("isDonation", false);
        m.put("isReassignment", reassignment);
        m.put("isRelocate", false);
        m.put("isOthers", !reassignment);
        m.put("othersLabel", reassignment ? "" : "Return to storage");
        m.put("reason", text(t.reason()));
        m.put("status", words(t.status()));
        m.put("total", amount(sum(t.lines().stream().map(TransferService.LineView::cost).toList())));
        m.put("lines", padded(lines, 15));
        return trail(m, List.of(Fa.TRANSFER_WORKFLOW), t.id(), t.docNo());
    }

    /** The receipt of semi-expendable property an end user returned to the property office (COA Circular 2022-004, Annex A.6). */
    private Map<String, Object> returned(Request r) {
        var t = transfers.get(r.id("Transfer"));
        if (!"RETURN".equals(t.type())) {
            throw new Errors.RuleViolation("NOT_A_RETURN", "A receipt of returned property is printed for a return to storage, not for a transfer");
        }
        var lines = new ArrayList<Map<String, Object>>();
        for (var l : t.lines()) {
            var note = String.join("; ", java.util.stream.Stream.of(words(l.condition()), text(t.reason())).filter(x -> x != null && !x.isBlank()).toList());
            lines.add(row("description", l.description() + " (" + l.propertyNo() + ")", "quantity", "1", "icsNo", icsOf(l.assetId()), "endUser",
                    text(t.fromEmployee()), "remarks", note));
        }
        var m = new HashMap<String, Object>();
        m.put("rrspNo", t.docNo() == null ? "(not yet numbered)" : t.docNo());
        m.put("date", date(t.date()));
        m.put("returnedBy", text(t.fromEmployee()));
        m.put("reason", text(t.reason()));
        m.put("status", words(t.status()));
        m.put("lines", padded(lines, 9));
        return trail(m, List.of(Fa.TRANSFER_WORKFLOW), t.id(), t.docNo());
    }

    private Map<String, Object> rollForward(Request r) {
        access.require(Fa.READ); // read from the entity's ledger: head office only (Inc 166)
        var keys = new String[] {"account", "costOpening", "additions", "deductions", "costClosing", "accumulatedOpening", "accumulatedAdditions",
            "accumulatedDeductions", "accumulatedClosing", "carrying"};
        var rows = new ArrayList<Map<String, Object>>();
        var all = rollForward.rows(r.asOf());
        for (int i = 0; i < all.size(); i++) {
            var m = new HashMap<String, Object>();
            for (int k = 0; k < keys.length; k++) {
                m.put(keys[k], all.get(i).get(k));
            }
            m.put("isTotal", i == all.size() - 1);
            rows.add(m);
        }
        var m = new HashMap<String, Object>();
        m.put("asOf", longDate(r.asOf()));
        m.put("year", String.valueOf(r.asOf().getYear()));
        m.put("rows", rows);
        return m;
    }

    /** The latest ICS an item was issued on, with its date ("ICS-2026-0005 / 03/02/2026"), for the ITR. */
    private String icsOf(java.util.UUID assetId) {
        return jdbc.sql("""
                SELECT TOP 1 a.doc_no + ' / ' + CONVERT(NVARCHAR(10), a.issue_date, 101) FROM fa.accountability a
                JOIN fa.accountability_line l ON l.accountability_id = a.id JOIN fa.asset s ON s.id = l.asset_id
                WHERE s.public_id = :id AND a.doc_type = 'ICS' AND a.doc_no IS NOT NULL ORDER BY a.issue_date DESC, a.id DESC""")
                .param("id", assetId).query(String.class).optional().orElse("");
    }

    private static Map<String, String> with(Map<String, String> params, String key, String value) {
        var m = new HashMap<>(params);
        m.put(key, value);
        return m;
    }

    private Map<String, Object> header(RegisterService.AssetView a) {
        var m = new HashMap<String, Object>();
        m.put("propertyNo", a.propertyNo());
        m.put("article", className(a.classCode()));
        m.put("description", a.description() + (a.model() == null ? "" : ", " + a.model()) + (a.serialNo() == null ? "" : " (S/N: " + a.serialNo() + ")"));
        m.put("fundCluster", text(a.fundCode()));
        m.put("usefulLife", life(a.usefulLifeMonths()));
        m.put("rate", a.usefulLifeMonths() == null || a.usefulLifeMonths() == 0 ? ""
                : BigDecimal.valueOf(1200).divide(BigDecimal.valueOf(a.usefulLifeMonths()), 2, RoundingMode.HALF_UP).toPlainString() + "% per year");
        m.put("custodian", a.custodianName() == null ? "—" : a.custodianName());
        m.put("condition", words(a.status()));
        m.put("accumulated", amount(a.accumulatedDepreciation()));
        m.put("bookValue", amount(a.bookValue()));
        return m;
    }

    private Map<String, Object> propertyCard(Request r) {
        var card = reports.card(r.id("Asset"));
        var a = card.asset();
        var lines = new ArrayList<Map<String, Object>>();
        var balance = 0;
        for (var l : card.lines()) {
            switch (l.event()) {
                case "ACQUIRED" -> {
                    balance = 1;
                    lines.add(row("date", date(l.date()), "reference", ref(l, "Acquisition"), "receiptQty", "1", "unitCost", amount(a.acquisitionCost()),
                            "totalCost", amount(a.acquisitionCost()), "balanceQty", "1", "amount", amount(a.acquisitionCost()), "remarks", text(l.remarks())));
                }
                case "ISSUED", "TRANSFERRED", "RETURNED" -> lines.add(row("date", date(l.date()), "reference", ref(l, ""), "issueQty", "1", "officer",
                        l.custodian() == null ? "Property office" : l.custodian(), "balanceQty", String.valueOf(balance), "amount", amount(a.acquisitionCost()),
                        "remarks", l.remarks() == null ? PropertyFeed.event(l.event()) : l.remarks()));
                case "DISPOSED" -> {
                    balance = 0;
                    lines.add(row("date", date(l.date()), "reference", ref(l, "Disposal"), "issueQty", "1", "balanceQty", "0", "amount", amount(BigDecimal.ZERO),
                            "remarks", l.remarks() == null ? "Disposed" : l.remarks()));
                }
                default -> {
                }
            }
        }
        var m = header(a);
        m.put("lines", padded(lines, 14));
        return m;
    }

    private Map<String, Object> ledgerCard(Request r) {
        var card = reports.card(r.id("Asset"));
        var a = card.asset();
        var lines = new ArrayList<Map<String, Object>>();
        var accumulated = BigDecimal.ZERO;
        var cost = a.acquisitionCost();
        for (var l : card.lines()) {
            if (l.accumulated() != null) {
                accumulated = l.accumulated();
            }
            var receipt = "ACQUIRED".equals(l.event());
            var disposed = "DISPOSED".equals(l.event());
            lines.add(row("date", date(l.date()), "reference", ref(l, PropertyFeed.event(l.event())), "receiptQty", receipt ? "1" : "",
                    "unitCost", receipt ? amount(cost) : "", "totalCost", receipt ? amount(cost) : "", "accumulatedDepreciation", amount(accumulated),
                    "accumulatedImpairment", amountOrBlank(a.accumulatedImpairment()),
                    "adjustment", receipt || "DEPRECIATED".equals(l.event()) ? "" : (l.remarks() == null ? PropertyFeed.event(l.event()) : l.remarks()),
                    "adjustedCost", amount(disposed ? BigDecimal.ZERO : cost.subtract(accumulated)), "repairNature", "", "repairAmount", ""));
        }
        var m = header(a);
        m.put("lines", padded(lines, 14));
        return m;
    }

    private Map<String, Object> count(Request r, String kind) {
        var c = counts.get(r.id("Count"));
        if (!c.kind().equals(kind)) {
            throw new Errors.NotFound(("PPE".equals(kind) ? "PPE" : "Semi-expendable") + " count " + r.ref());
        }
        var rows = new ArrayList<Map<String, Object>>();
        for (var x : c.rows()) {
            var article = x.assetId() == null ? "" : className(register.line(x.assetId()).classCode());
            var remarks = String.join(" / ", java.util.stream.Stream.of(x.condition(), x.result(), x.remarks()).filter(s -> s != null && !s.isBlank())
                    .map(s -> s.toLowerCase(Locale.ROOT).replace('_', ' ')).toList());
            rows.add(row("article", article, "description", x.description(), "propertyNo", x.propertyNo(), "unit", x.unit(), "unitValue", amount(x.unitValue()),
                    "perCard", String.valueOf(x.perCard()), "perCount", c.status().equals("OPEN") && x.perCount() == 0 ? "" : String.valueOf(x.perCount()),
                    "shortageQty", x.shortage() == 0 ? "" : String.valueOf(x.shortage()), "shortageValue", amountOrBlank(x.shortageValue()), "remarks", remarks));
        }
        var m = new HashMap<String, Object>();
        m.put("countNo", c.docNo());
        m.put("asOf", longDate(c.countDate()));
        m.put("fundCluster", text(c.fundCode()));
        m.put("office", officeName(c.orgUnitCode()));
        m.put("committee", text(c.committee()));
        m.put("status", words(c.status()));
        // the type of PPE counted is its classes; the accountable officer and assumption date are not held, so they come with the print request
        m.put("propertyType", rows.stream().map(x -> String.valueOf(x.get("article"))).filter(t -> !t.isBlank()).distinct().reduce((a, b) -> a + ", " + b)
                .orElse("PPE".equals(kind) ? "Property, Plant and Equipment" : "Semi-expendable Property"));
        m.put("accountableOfficer", r.param("accountable") == null ? "______________________" : r.param("accountable"));
        m.put("designation", r.param("designation") == null ? "______________________" : r.param("designation"));
        m.put("assumedOn", r.param("assumed") == null ? "______________" : r.param("assumed"));
        m.put("rows", padded(rows, 10));
        return trail(m, List.of(Fa.COUNT_WORKFLOW), c.id(), c.docNo());
    }

    // --- period forms ---

    private Map<String, Object> unserviceable(Request r) {
        var kind = r.param("kind") == null ? "PPE" : r.param("kind");
        var rep = forms.unserviceable(kind, r.asOf());
        var rows = new ArrayList<Map<String, Object>>();
        for (var x : rep.rows()) {
            var mode = x.disposalMode() == null ? "" : x.disposalMode().toUpperCase(Locale.ROOT);
            var sale = mode.contains("SALE") || mode.contains("AUCTION");
            var transfer = mode.contains("TRANSFER") || mode.contains("DONAT");
            var destruction = mode.contains("DESTR") || mode.contains("CONDEMN");
            rows.add(row("acquired", date(x.acquired()), "description", x.description(), "propertyNo", x.propertyNo(), "quantity", String.valueOf(x.quantity()),
                    "unitCost", amount(x.unitCost()), "totalCost", amount(x.totalCost()), "accumulatedDepreciation", amountOrBlank(x.accumulatedDepreciation()),
                    "accumulatedImpairment", amountOrBlank(x.accumulatedImpairment()), "carryingAmount", amount(x.carryingAmount()), "remarks", text(x.remarks()),
                    "isSale", sale, "isTransfer", transfer, "isDestruction", destruction,
                    "others", !mode.isEmpty() && !sale && !transfer && !destruction ? words(x.disposalMode()) : "",
                    "disposalTotal", x.disposalNo() == null ? "" : String.valueOf(x.quantity()), "appraised", "", "orNo", "", "saleAmount", amountOrBlank(x.proceeds())));
        }
        var m = new HashMap<String, Object>();
        m.put("title", rep.title());
        m.put("asOf", longDate(r.asOf()));
        m.put("rows", padded(rows, 8));
        m.put("totals", Map.of("totalCost", amount(rep.totals().cost()), "carryingAmount", amount(rep.totals().carryingAmount())));
        return m;
    }

    private Map<String, Object> waste(Request r) {
        var p = r.period();
        var rep = forms.wasteMaterials(p[0], p[1]);
        var rows = new ArrayList<Map<String, Object>>();
        var i = 1;
        for (var x : rep.rows()) {
            rows.add(row("itemNo", String.valueOf(i++), "quantity", String.valueOf(x.quantity()), "unit", x.unit(),
                    "description", x.description() + " (" + x.propertyNo() + "; " + text(x.disposalNo()) + ", " + text(x.mode()).toLowerCase(Locale.ROOT) + ")",
                    "orNo", "", "orDate", x.proceeds() == null || x.proceeds().signum() == 0 ? "" : date(x.disposalDate()), "amount", amountOrBlank(x.proceeds())));
        }
        var m = new HashMap<String, Object>();
        m.put("periodLabel", periodLabel(p));
        m.put("date", longDate(p[1]));
        while (rows.size() < 10) { // the form numbers its ten lines
            rows.add(row("itemNo", String.valueOf(i++), "quantity", "", "unit", "", "description", "", "orNo", "", "orDate", "", "amount", ""));
        }
        m.put("rows", rows);
        m.put("total", amountOrBlank(rep.totals().proceeds()));
        return m;
    }

    private Map<String, Object> loss(Request r) {
        var p = r.period();
        var kind = r.param("kind") == null ? "PPE" : r.param("kind");
        var rep = forms.losses(kind, p[0], p[1]);
        var one = r.param("propertyNo");
        var picked = rep.rows().stream().filter(x -> one == null || x.propertyNo().equalsIgnoreCase(one)).toList();
        var statuses = picked.stream().map(PropertyForms.LossRow::status).collect(Collectors.toSet());
        var m = new HashMap<String, Object>();
        m.put("title", rep.title());
        m.put("rlsddpNo", one == null ? "" : one);
        m.put("date", picked.isEmpty() ? date(p[1]) : date(picked.get(picked.size() - 1).reported()));
        m.put("office", String.join(", ", picked.stream().map(x -> officeName(x.orgUnitCode())).distinct().toList()));
        m.put("custodian", String.join(", ", picked.stream().map(x -> text(x.custodian())).filter(s -> !s.isEmpty()).distinct().toList()));
        m.put("isLost", statuses.contains("LOST"));
        m.put("isStolen", statuses.contains("STOLEN"));
        m.put("isDamaged", statuses.contains("DAMAGED"));
        m.put("isDestroyed", statuses.contains("DESTROYED"));
        m.put("circumstances", String.join(" ", picked.stream().map(x -> text(x.circumstances())).filter(s -> !s.isEmpty()).distinct().toList()));
        m.put("rows", padded(picked.stream().map(x -> row("propertyNo", x.propertyNo(), "description", x.description(), "cost", amount(x.cost()))).toList(), 6));
        m.put("total", amount(sum(picked.stream().map(PropertyForms.LossRow::cost).toList())));
        return m;
    }

    private Map<String, Object> rspi(Request r) {
        var p = r.period();
        var rep = forms.semiExpendableIssued(p[0], p[1]);
        var m = new HashMap<String, Object>();
        m.put("periodLabel", periodLabel(p));
        m.put("date", date(p[1]));
        m.put("rows", padded(rep.rows().stream().map(x -> row("icsNo", x.icsNo(), "rcCode", x.orgUnitCode(), "propertyNo", x.propertyNo(), "description",
                x.description(), "unit", x.unit(), "quantity", String.valueOf(x.quantity()), "unitCost", amount(x.unitCost()), "amount", amount(x.amount()))).toList(), 15));
        m.put("total", amount(sum(rep.rows().stream().map(PropertyForms.IssuedRow::amount).toList())));
        return m;
    }

    private Map<String, Object> regspi(Request r) {
        var p = r.period();
        var issued = forms.semiExpendableIssued(p[0], p[1]);
        var returned = forms.returned("SEMI_EXPENDABLE", p[0], p[1]);
        var rows = new ArrayList<Object[]>();
        // the estimated useful life of each item (COA Circular 2022-004 Annex A.4)
        var lives = new HashMap<String, Integer>();
        jdbc.sql("SELECT property_no, useful_life_months FROM fa.asset WHERE property_no IS NOT NULL AND useful_life_months IS NOT NULL")
                .query((rs, n) -> Map.entry(rs.getString(1), rs.getInt(2))).list().forEach(e -> lives.put(e.getKey(), e.getValue()));
        for (var x : issued.rows()) {
            var life = lives.get(x.propertyNo());
            rows.add(new Object[] {x.issued(), row("date", date(x.issued()), "reference", x.icsNo(), "propertyNo", x.propertyNo(), "description", x.description(),
                    "usefulLife", life == null ? "" : life % 12 == 0 ? life / 12 + " years" : life + " months", "issuedQty", String.valueOf(x.quantity()), "issuedTo", text(x.orgUnitCode()) + " / " + text(x.custodian()),
                    "balanceQty", String.valueOf(x.quantity()), "amount", amount(x.amount()))});
        }
        for (var x : returned.rows()) {
            rows.add(new Object[] {x.returned(), row("date", date(x.returned()), "reference", x.ptrNo(), "propertyNo", x.propertyNo(), "description", x.description(),
                    "returnedQty", "1", "returnedFrom", text(x.orgUnitCode()) + " / " + text(x.returnedBy()), "balanceQty", "0", "amount", amount(x.cost()),
                    "remarks", text(x.reason()))});
        }
        rows.sort(Comparator.comparing(o -> (LocalDate) o[0]));
        var m = new HashMap<String, Object>();
        m.put("periodLabel", periodLabel(p));
        @SuppressWarnings("unchecked")
        var lines = rows.stream().map(o -> (Map<String, Object>) o[1]).toList();
        m.put("rows", padded(lines, 15));
        m.put("total", amount(sum(issued.rows().stream().map(PropertyForms.IssuedRow::amount).toList())));
        return m;
    }

    private Map<String, Object> semiCard(Request r) {
        var p = r.period();
        var cls = r.param("classCode");
        if (cls == null) {
            throw new Errors.RuleViolation("REQUIRED", "Choose the semi-expendable class");
        }
        var card = forms.ledgerCard(cls, p[0], p[1]);
        var lines = new ArrayList<Map<String, Object>>();
        for (var l : card.lines()) {
            var unitCost = l.receiptQty() > 0 ? l.receiptAmount().divide(BigDecimal.valueOf(l.receiptQty()), 2, RoundingMode.HALF_UP) : null;
            lines.add(row("date", date(l.date()), "reference", l.reference(), "receiptQty", l.receiptQty() == 0 ? "" : String.valueOf(l.receiptQty()),
                    "unitCost", amount(unitCost), "receiptAmount", l.receiptQty() == 0 ? "" : amount(l.receiptAmount()),
                    "itemNo", l.issueQty() == 0 ? "" : l.propertyNo(), "issueQty", l.issueQty() == 0 ? "" : String.valueOf(l.issueQty()), "officer", text(l.party()),
                    "issueAmount", l.issueQty() == 0 ? "" : amount(l.issueAmount()), "balanceQty", String.valueOf(l.balanceQty()), "balanceAmount",
                    amount(l.balanceAmount()), "remarks", l.propertyNo() + " " + l.description()));
        }
        var m = new HashMap<String, Object>();
        m.put("classCode", card.classCode());
        m.put("className", card.className());
        m.put("periodLabel", periodLabel(p));
        m.put("openingQty", String.valueOf(card.openingQty()));
        m.put("openingAmount", amount(card.openingAmount()));
        m.put("lines", padded(lines, 15));
        return m;
    }

    private Map<String, Object> lapsing(Request r) {
        var asOf = r.asOf();
        var lap = depreciation.lapsing(r.param("classCode"), null, null, null, null, ph.gov.pcso.fas.organization.ReportingDimensions.By.of(r.param("dimensionUnitId"), r.param("dimensionAsOf")), asOf);
        var groups = new LinkedHashMap<String, List<DepreciationService.LapsingRow>>();
        lap.rows().forEach(x -> groups.computeIfAbsent(x.classCode(), k -> new ArrayList<>()).add(x));
        var yearStart = asOf.withDayOfYear(1);
        var out = new ArrayList<Map<String, Object>>();
        var totalCost = BigDecimal.ZERO;
        var totalAcc = BigDecimal.ZERO;
        var totalBook = BigDecimal.ZERO;
        for (var g : groups.entrySet()) {
            var rows = new ArrayList<Map<String, Object>>();
            BigDecimal cost = BigDecimal.ZERO, residual = BigDecimal.ZERO, monthly = BigDecimal.ZERO, annual = BigDecimal.ZERO, thisYear = BigDecimal.ZERO,
                    acc = BigDecimal.ZERO, book = BigDecimal.ZERO;
            for (var x : g.getValue()) {
                var m = x.monthly() == null ? BigDecimal.ZERO : x.monthly();
                var a = m.multiply(BigDecimal.valueOf(12));
                var ty = BigDecimal.ZERO;
                if (x.depreciatedThrough() != null && !x.depreciatedThrough().isBefore(yearStart)) {
                    var start = x.acquisitionDate().plusMonths(1).withDayOfMonth(1);
                    var from = start.isAfter(yearStart) ? start : yearStart;
                    var months = ChronoUnit.MONTHS.between(from.withDayOfMonth(1), x.depreciatedThrough().withDayOfMonth(1)) + 1;
                    ty = m.multiply(BigDecimal.valueOf(Math.max(0, months))).min(x.accumulated());
                }
                rows.add(row("propertyNo", x.propertyNo(), "description", x.description(), "acquired", date(x.acquisitionDate()), "cost", amount(x.cost()),
                        "residual", amount(x.residualValue()), "lifeYears", life(x.usefulLifeMonths()), "monthly", amount(m), "annual", amount(a),
                        "thisYear", amount(ty), "accumulated", amount(x.accumulated()), "bookValue", amount(x.bookValue())));
                cost = cost.add(x.cost());
                residual = residual.add(x.residualValue() == null ? BigDecimal.ZERO : x.residualValue());
                monthly = monthly.add(m);
                annual = annual.add(a);
                thisYear = thisYear.add(ty);
                acc = acc.add(x.accumulated());
                book = book.add(x.bookValue());
            }
            out.add(Map.of("className", className(g.getKey()), "rows", rows, "subtotal", Map.of("cost", amount(cost), "residual", amount(residual), "monthly",
                    amount(monthly), "annual", amount(annual), "thisYear", amount(thisYear), "accumulated", amount(acc), "bookValue", amount(book))));
            totalCost = totalCost.add(cost);
            totalAcc = totalAcc.add(acc);
            totalBook = totalBook.add(book);
        }
        var m = new HashMap<String, Object>();
        // the heading names the reporting dimension covered (TOR 1.2)
        m.put("asOf", lap.coverage().isEmpty() ? date(asOf) : date(asOf) + " · " + lap.coverage());
        m.put("coverage", lap.coverage());
        m.put("groups", out);
        m.put("total", Map.of("cost", amount(totalCost), "accumulated", amount(totalAcc), "bookValue", amount(totalBook)));
        return m;
    }

    private Map<String, Object> inventoryForm(Request r) {
        var asOf = r.param("asOf") == null ? today() : LocalDate.parse(r.param("asOf"));
        var e = reports.employee(r.id("Employee"), asOf);
        var assets = assetsByNo();
        var rows = e.held().stream().map(i -> {
            var a = assets.get(i.propertyNo());
            return row("propertyNo", i.propertyNo(), "description", i.description(), "docNo", i.docNo(), "acquired", a == null ? "" : date(a.acquisitionDate()),
                    "cost", amount(i.cost()), "location", a == null ? "" : text(a.location()), "status", words(i.status()));
        }).toList();
        var m = new HashMap<String, Object>();
        m.put("officer", e.name());
        m.put("employeeNo", e.employeeNo());
        m.put("position", text(e.position()));
        m.put("asOf", date(e.asOf()));
        m.put("rows", rows);
        m.put("count", String.valueOf(rows.size()));
        m.put("total", amount(e.heldCost()));
        return m;
    }

    private Map<String, Object> masterList(Request r) {
        var list = reports.masterList(r.param("status"), r.param("classCode"), r.param("kind"), null, null, ph.gov.pcso.fas.organization.ReportingDimensions.By.of(r.param("dimensionUnitId"), r.param("dimensionAsOf")), r.asOf());
        var docs = new HashMap<UUID, String>();
        for (var a : accountabilities.list(null, null)) {
            if (a.status().equals("ISSUED") || a.status().equals("ACKNOWLEDGED")) {
                a.lines().stream().filter(l -> l.releasedOn() == null).forEach(l -> docs.put(l.assetId(), a.docNo()));
            }
        }
        var rows = list.rows().stream().map(a -> row("propertyNo", a.propertyNo(), "description", a.description(), "article", className(a.classCode()),
                "kind", "PPE".equals(a.kind()) ? "PPE" : "Semi-expendable", "serialNo", a.serialNo(), "model", a.model(), "acquired", date(a.acquisitionDate()),
                "cost", amount(a.acquisitionCost()), "bookValue", amount(a.bookValue()), "lifeYears", life(a.usefulLifeMonths()), "custodian", a.custodianName(),
                "office", a.orgUnitCode(), "location", a.location(), "docNo", docs.get(a.id()), "status", words(a.status()))).toList();
        var m = new HashMap<String, Object>();
        // the heading names the reporting dimension covered (TOR 1.2)
        m.put("asOf", list.coverage().isEmpty() ? date(r.asOf()) : date(r.asOf()) + " · " + list.coverage());
        m.put("coverage", list.coverage());
        m.put("rows", rows);
        m.put("count", String.valueOf(rows.size()));
        m.put("total", Map.of("cost", amount(list.cost()), "bookValue", amount(list.bookValue())));
        return m;
    }

    // --- registers ---

    private Map<String, Object> registerOf(LocalDate[] p, List<Map<String, Object>> rows) {
        var m = new HashMap<String, Object>();
        m.put("periodLabel", periodLabel(p));
        m.put("rows", rows);
        m.put("count", String.valueOf(rows.size()));
        return m;
    }

    private Map<String, Object> accRegister(Request r, String type) {
        var p = r.period();
        var rows = new ArrayList<Map<String, Object>>();
        var total = BigDecimal.ZERO;
        var docs = accountabilities.list(type, null).stream().filter(a -> a.docNo() != null && a.issueDate() != null && within(a.issueDate(), p)
                && !List.of("DRAFT", "CANCELLED").contains(a.status())).sorted(Comparator.comparing(AccountabilityService.AccView::issueDate)
                        .thenComparing(AccountabilityService.AccView::docNo)).toList();
        for (var a : docs) {
            for (var l : a.lines()) {
                rows.add(row("docNo", a.docNo(), "date", date(a.issueDate()), "propertyNo", l.propertyNo(), "description", l.description(), "custodian",
                        a.employeeName(), "office", a.orgUnitCode(), "quantity", "1", "unitCost", amount(l.cost()), "amount", amount(l.cost())));
                total = total.add(l.cost() == null ? BigDecimal.ZERO : l.cost());
            }
        }
        var m = registerOf(p, rows);
        m.put("total", amount(total));
        return m;
    }

    private Map<String, Object> transactions(Request r) {
        var f = OfficeFilter.of(access.requireAny(Fa.READ), "a.org_unit_id", "a.fund_code", "sc");
        var p = r.period();
        var names = new HashMap<Long, String>();
        var rows = jdbc.sql("""
                SELECT e.event_date, a.property_no, a.description, e.event_type, e.doc_type, e.doc_no, e.custodian_id, u.code, COALESCE(e.amount, a.acquisition_cost)
                FROM fa.asset_event e JOIN fa.asset a ON a.id = e.asset_id LEFT JOIN org.v_unit u ON u.id = e.org_unit_id
                WHERE e.event_date BETWEEN :from AND :to AND e.event_type <> 'DEPRECIATED' AND\s""" + f.sql()
                + " ORDER BY e.event_date, a.property_no, e.id").param("from", p[0]).param("to", p[1]).params(f.params()).query((rs, n) -> row("date",
                        date(rs.getObject(1, LocalDate.class)), "propertyNo", rs.getString(2), "description", rs.getString(3), "transaction",
                        PropertyFeed.event(rs.getString(4)), "reference", rs.getString(6) == null ? text(rs.getString(5)) : rs.getString(6), "custodian",
                        custodian(names, rs.getObject(7, Long.class)), "office", rs.getString(8), "amount", amount(rs.getBigDecimal(9)))).list();
        return registerOf(p, rows);
    }

    private Map<String, Object> transferRegister(Request r) {
        var p = r.period();
        var rows = new ArrayList<Map<String, Object>>();
        var total = BigDecimal.ZERO;
        for (var t : transfers.list(null).stream().filter(t -> t.date() != null && within(t.date(), p) && !"DRAFT".equals(t.status()))
                .sorted(Comparator.comparing(TransferService.TransferView::date)).toList()) {
            for (var l : t.lines()) {
                rows.add(row("reference", t.docNo(), "date", date(t.date()), "propertyNo", l.propertyNo(), "description", l.description(), "from", t.fromEmployee(),
                        "to", t.toEmployee() != null ? t.toEmployee() : "Property office", "reason", t.reason(), "status", words(t.status()), "cost", amount(l.cost())));
                total = total.add(l.cost());
            }
        }
        var m = registerOf(p, rows);
        m.put("total", amount(total));
        return m;
    }

    private Map<String, Object> disposalRegister(Request r) {
        var p = r.period();
        var rows = new ArrayList<Map<String, Object>>();
        var cost = BigDecimal.ZERO;
        var proceeds = BigDecimal.ZERO;
        for (var d : disposals.list(null).stream().filter(d -> d.date() != null && within(d.date(), p) && !"DRAFT".equals(d.status()) && !"CANCELLED".equals(d.status()))
                .sorted(Comparator.comparing(DisposalService.DisposalView::date)).toList()) {
            for (var l : d.lines()) {
                rows.add(row("docNo", d.docNo(), "date", date(d.date()), "propertyNo", l.propertyNo(), "description", l.description(), "mode", d.modeName(),
                        "quantity", "1", "cost", amount(l.cost()), "bookValue", amount(l.bookValue()), "proceeds", amountOrBlank(l.proceeds()),
                        "reason", text(d.reason()) + ("APPROVED".equals(d.status()) ? "" : " (" + words(d.status()).toLowerCase(Locale.ROOT) + ")")));
                cost = cost.add(l.cost() == null ? BigDecimal.ZERO : l.cost());
                proceeds = proceeds.add(l.proceeds() == null ? BigDecimal.ZERO : l.proceeds());
            }
        }
        var m = registerOf(p, rows);
        m.put("total", Map.of("cost", amount(cost), "proceeds", amount(proceeds)));
        return m;
    }

    private Map<String, Object> lossRegister(Request r) {
        var p = r.period();
        var rows = new ArrayList<Map<String, Object>>();
        var total = BigDecimal.ZERO;
        for (var kind : List.of("PPE", "SEMI_EXPENDABLE")) {
            for (var x : forms.losses(kind, p[0], p[1]).rows()) {
                rows.add(row("date", date(x.reported()), "propertyNo", x.propertyNo(), "description", x.description(), "custodian", x.custodian(), "office",
                        x.orgUnitCode(), "reportedAs", words(x.status()), "cost", amount(x.cost()), "carryingAmount", amount(x.carryingAmount())));
                total = total.add(x.cost() == null ? BigDecimal.ZERO : x.cost());
            }
        }
        var m = registerOf(p, rows);
        m.put("total", amount(total));
        return m;
    }

    private Map<String, Object> countRegister(Request r) {
        var p = r.period();
        var rows = counts.list(null).stream().filter(c -> within(c.countDate(), p)).sorted(Comparator.comparing(PropertyCountService.CountView::countDate))
                .map(c -> row("countNo", c.docNo(), "date", date(c.countDate()), "report", c.report(), "office", c.orgUnitCode(), "status", words(c.status()),
                        "expected", String.valueOf(c.expected()), "found", String.valueOf(c.found()), "missing", String.valueOf(c.missing()),
                        "missingValue", amount(c.missingValue()), "committee", c.committee()))
                .toList();
        return registerOf(p, rows);
    }

    private Map<String, Object> gatePassRegister(Request r) {
        var p = r.period();
        var rows = gatePasses.list(p[0], p[1], r.param("status")).stream()
                .map(g -> row("passNo", g.passNo(), "released", date(g.releasedOn()), "propertyNo", g.propertyNo(), "description", g.description(),
                        "carriedBy", g.carriedBy(), "purpose", g.purpose(), "expectedBack", date(g.expectedBack()), "returned", date(g.returnedOn()),
                        "status", g.overdue() ? "Overdue" : words(g.status())))
                .toList();
        return registerOf(p, rows);
    }

    /**
     * The letter of undertaking of a contract-of-service or job-order worker for the property issued to them: they are not
     * plantilla employees, so not regular accountable officers (COA Circular 2022-004).
     */
    private Map<String, Object> cosUndertaking(Request r) {
        var asOf = r.param("asOf") == null ? today() : LocalDate.parse(r.param("asOf"));
        var ref = employees.find(r.id("Employee")).orElseThrow(() -> new Errors.NotFound("Employee " + r.ref()));
        if (!ref.contractual()) {
            throw new Errors.RuleViolation("NOT_CONTRACTUAL", ref.name() + " is a plantilla employee; the letter of undertaking is for contract-of-service "
                    + "and job-order workers (a plantilla employee signs the PAR or ICS as accountable officer)");
        }
        var e = reports.employee(ref.publicId(), asOf);
        var rows = new ArrayList<Map<String, Object>>();
        for (var i : e.held()) {
            rows.add(row("no", String.valueOf(rows.size() + 1), "docNo", i.propertyNo() + " / " + text(i.docNo()), "description", i.description(),
                    "quantity", "1", "amount", amount(i.cost()), "issued", date(i.issued())));
        }
        if (rows.isEmpty()) {
            rows.add(row("description", "No property is currently issued to this person."));
        }
        var m = new HashMap<String, Object>();
        m.put("date", date(asOf));
        m.put("worker", ref.name());
        m.put("office", org.unit(ref.orgUnitId()).map(OrgDirectory.UnitRef::name).orElse(""));
        m.put("position", text(ref.position()));
        m.put("employmentLabel", "JOB_ORDER".equals(ref.employmentType()) ? "Job Order" : "Contract of Service");
        m.put("rows", rows);
        m.put("count", String.valueOf(e.held().size()));
        m.put("total", amount(e.heldCost()));
        return m;
    }

    // --- helpers ---

    private static boolean within(LocalDate d, LocalDate[] p) {
        return !d.isBefore(p[0]) && !d.isAfter(p[1]);
    }

    private static String ref(FaReports.CardLine l, String fallback) {
        return l.docNo() != null ? l.docNo() : l.docType() != null ? l.docType() : fallback;
    }

    private static String life(Integer months) {
        if (months == null || months == 0) {
            return "";
        }
        return months % 12 == 0 ? months / 12 + " yrs" : months + " months";
    }

    private static String longDate(LocalDate d) {
        return ph.gov.pcso.fas.documents.DocumentFormat.longDate(d);
    }

    /** Class names, read once per printed report (classes are few). */
    private final ThreadLocal<Map<String, String>> classNames = new ThreadLocal<>();

    @Override
    public Map<String, Object> data(String documentType, String ref, Map<String, String> params) {
        classNames.set(register.classes().stream().collect(Collectors.toMap(RegisterService.ClassView::code, RegisterService.ClassView::name, (a, b) -> a)));
        try {
            return super.data(documentType, ref, params);
        } finally {
            classNames.remove();
        }
    }

    private String className(String code) {
        var names = classNames.get();
        return code == null ? "" : names == null ? code : names.getOrDefault(code, code);
    }

    private String officeName(String code) {
        if (code == null) {
            return "";
        }
        return org.unitByCodeOn(code, today()).map(OrgDirectory.UnitRef::name).orElse(code);
    }

    private Map<String, RegisterService.AssetView> assetsByNo() {
        var out = new HashMap<String, RegisterService.AssetView>();
        reports.masterList("", null, null, null, null).rows().forEach(a -> out.put(a.propertyNo(), a));
        return out;
    }

    private String custodian(Map<Long, String> names, Long id) {
        return id == null ? "" : names.computeIfAbsent(id, k -> employees.findById(k).map(EmployeeDirectory.EmployeeRef::name).orElse(""));
    }
}
