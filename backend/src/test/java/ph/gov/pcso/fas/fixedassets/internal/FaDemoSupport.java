package ph.gov.pcso.fas.fixedassets.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Property steps one at a time for the local demo portal, so its records can stop at any status: registrations,
 * PAR/ICS, transfers, repairs, status reports, disposals, depreciation, impairments and physical counts. Each step
 * runs as the given user; approvals go through the workflow.
 */
public final class FaDemoSupport {

    private final ApplicationContext ctx;
    private final WorkflowFixtures wf;

    public FaDemoSupport(ApplicationContext ctx) {
        this.ctx = ctx;
        this.wf = new WorkflowFixtures(ctx);
    }

    private <T> T bean(Class<T> type) {
        return ctx.getBean(type);
    }

    // --- register ---

    /** Opening property (held before the system) waiting for the property approver; returns its ID. */
    public UUID pendingOpening(long propertyOfficer, String classCode, String description, String model, String serialNo, String cost, LocalDate acquired,
            String fund, UUID office, String location) {
        return Actors.as(propertyOfficer, () -> bean(RegisterService.class).registerOpening(new RegisterService.OpeningInput(classCode, description, model,
                serialNo, "unit", new BigDecimal(cost), acquired, null, null, fund, office, location, null, "Opening inventory (demo)"))).id();
    }

    /**
     * Opening property approved by the property approver; returns its ID. PPE acquired before this year comes with the
     * straight-line depreciation recorded up to last December, as the old books would have it, so this year's runs
     * charge only this year's months.
     */
    public UUID approvedOpening(long propertyOfficer, long propertyApprover, String classCode, String description, String model, String serialNo, String cost,
            LocalDate acquired, String fund, UUID office, String location) {
        var register = bean(RegisterService.class);
        var amount = new BigDecimal(cost);
        var cls = bean(AssetClassRepository.class).findByCode(classCode).orElseThrow();
        BigDecimal accumulated = null;
        LocalDate through = null;
        var lastDecember = YearMonth.of(bean(ph.gov.pcso.fas.shared.time.BusinessClock.class).today().getYear() - 1, 12);
        if (cls.ppe()) {
            var first = Depreciation.firstMonth(acquired, bean(FaSettings.class).policy(acquired).start());
            var charge = Depreciation.through(amount, Depreciation.residual(amount, cls.getResidualPercent()), cls.getUsefulLifeMonths(), first, null,
                    BigDecimal.ZERO, BigDecimal.ZERO, lastDecember);
            if (charge.months() > 0) {
                accumulated = charge.amount();
                through = lastDecember.atEndOfMonth();
            }
        }
        var acc = accumulated;
        var upTo = through;
        var a = Actors.as(propertyOfficer, () -> register.registerOpening(new RegisterService.OpeningInput(classCode, description, model, serialNo, "unit",
                amount, acquired, acc, upTo, fund, office, location, null, "Opening inventory (demo)")));
        wf.approve(Fa.REGISTER_WORKFLOW, a.id(), propertyApprover);
        return a.id();
    }

    /** The carrying amount (cost less accumulated depreciation and impairment). */
    public BigDecimal bookValue(long user, UUID assetId) {
        return Actors.as(user, () -> bean(RegisterService.class).get(assetId)).bookValue();
    }

    public String propertyNo(long user, UUID assetId) {
        return Actors.as(user, () -> bean(RegisterService.class).get(assetId)).propertyNo();
    }

    /** Reports the asset FOR_REPAIR, UNSERVICEABLE, LOST, STOLEN, DAMAGED or DESTROYED. */
    public void report(long propertyOfficer, UUID assetId, String status, String reason) {
        Actors.as(propertyOfficer, () -> bean(RegisterService.class).changeStatus(assetId, status, reason));
    }

    // --- accountability (PAR / ICS) ---

    /** A PAR (PPE) or ICS (semi-expendables) for the employee; issued when {@code issue}, else left a draft. Returns its ID. */
    public UUID accountability(long propertyOfficer, UUID employee, LocalDate date, String remarks, List<UUID> assets, boolean issue) {
        var acc = bean(AccountabilityService.class);
        var doc = Actors.as(propertyOfficer, () -> acc.create(new AccountabilityService.AccInput(employee, date, remarks, assets)));
        if (issue) {
            Actors.as(propertyOfficer, () -> acc.issue(doc.id()));
        }
        return doc.id();
    }

    /** The end user's signed acceptance of an issued PAR/ICS. */
    public void acknowledge(long propertyOfficer, UUID docId, String receivedBy, LocalDate on) {
        Actors.as(propertyOfficer, () -> bean(AccountabilityService.class).acknowledge(docId, receivedBy, on));
    }

    // --- transfers and returns (PTR / ITR) ---

    /** A TRANSFER to another employee, or (toEmployee null) a RETURN to storage; submitted when {@code submit}. Returns its ID. */
    public UUID transfer(long propertyOfficer, UUID fromEmployee, UUID toEmployee, LocalDate date, String reason, List<UUID> assets, boolean submit) {
        var svc = bean(TransferService.class);
        var t = Actors.as(propertyOfficer, () -> svc.create(new TransferService.TransferInput(toEmployee == null ? "RETURN" : "TRANSFER", fromEmployee,
                toEmployee, null, date, reason, assets.stream().map(a -> new TransferService.LineInput(a, "Serviceable")).toList())));
        if (submit) {
            Actors.as(propertyOfficer, () -> svc.submit(t.id()));
        }
        return t.id();
    }

    public void approveTransfer(UUID transferId, long approver) {
        wf.approve(Fa.TRANSFER_WORKFLOW, transferId, approver);
    }

    // --- repairs ---

    public UUID sendForRepair(long propertyOfficer, UUID assetId, LocalDate sent, String repairer, String problem, String reference, String estimate) {
        return Actors.as(propertyOfficer, () -> bean(RepairService.class).send(new RepairService.SendInput(assetId, sent, repairer, null, problem, reference,
                estimate == null ? null : new BigDecimal(estimate)))).id();
    }

    /** Closes a repair: REPAIRED (back in service) or BEYOND_REPAIR (unserviceable). */
    public void closeRepair(long propertyOfficer, UUID repairId, LocalDate returned, String outcome, String actualCost, String remarks) {
        Actors.as(propertyOfficer, () -> bean(RepairService.class).close(repairId, new RepairService.ReturnInput(returned, outcome,
                actualCost == null ? null : new BigDecimal(actualCost), remarks)));
    }

    // --- gate passes ---

    /** Property taken out on a gate pass ({@code carriedBy} null: its accountable officer); returns the pass's ID. */
    public UUID gatePass(long propertyOfficer, UUID assetId, LocalDate released, String carriedBy, String purpose, LocalDate expectedBack) {
        return Actors.as(propertyOfficer, () -> bean(GatePassService.class).release(new GatePassService.ReleaseInput(assetId, released, carriedBy, purpose,
                expectedBack, null))).id();
    }

    public void gatePassReturned(long propertyOfficer, UUID passId, LocalDate returned) {
        Actors.as(propertyOfficer, () -> bean(GatePassService.class).returned(passId, new GatePassService.ReturnInput(returned, null)));
    }

    // --- disposals ---

    /** A disposal of the assets by the mode (proceeds per asset, "0" for none); submitted when {@code submit}. Returns its ID. */
    public UUID disposal(long propertyOfficer, String mode, LocalDate date, String reason, List<UUID> assets, String proceeds, boolean submit) {
        var svc = bean(DisposalService.class);
        var d = Actors.as(propertyOfficer, () -> svc.create(new DisposalService.DisposalInput(mode, date, reason,
                assets.stream().map(a -> new DisposalService.LineInput(a, new BigDecimal(proceeds))).toList())));
        if (submit) {
            Actors.as(propertyOfficer, () -> svc.submit(d.id()));
        }
        return d.id();
    }

    public void approveDisposal(UUID disposalId, long approver) {
        wf.approve(Fa.DISPOSAL_WORKFLOW, disposalId, approver);
    }

    // --- depreciation and impairment ---

    /** Prepares, submits and has the chief accountant approve (post) the depreciation of the month ("YYYY-MM"). */
    public void postedDepreciation(long propertyOfficer, long chiefAccountant, String month) {
        var svc = bean(DepreciationService.class);
        var run = Actors.as(propertyOfficer, () -> svc.prepare(month));
        Actors.as(propertyOfficer, () -> svc.submit(run.id()));
        wf.approve(Fa.DEPRECIATION_WORKFLOW, run.id(), chiefAccountant);
    }

    /** Requests the impairment of an asset to its recoverable amount (waiting for the chief accountant); returns its ID. */
    public UUID impairment(long accountant, UUID assetId, LocalDate date, String recoverable, String basis) {
        return Actors.as(accountant, () -> bean(ImpairmentService.class).request(new ImpairmentService.Request(assetId, date, new BigDecimal(recoverable),
                basis))).id();
    }

    public void approveImpairment(UUID impairmentId, long chiefAccountant) {
        wf.approve(Fa.IMPAIRMENT_WORKFLOW, impairmentId, chiefAccountant);
    }

    public void rejectImpairment(UUID impairmentId, long chiefAccountant, String reason) {
        wf.reject(Fa.IMPAIRMENT_WORKFLOW, impairmentId, chiefAccountant, reason);
    }

    // --- physical counts ---

    /**
     * Opens a count of the office's PPE or SEMI_EXPENDABLE property and scans every item expected, except those whose
     * description contains {@code notFound} (null: none) and, when {@code scanLimit} is not null, all after the first
     * {@code scanLimit} (a count still in progress). Submitted when {@code submit}. Returns its ID.
     */
    public UUID count(long propertyOfficer, String kind, String fund, UUID office, LocalDate date, String committee, String notFound, Integer scanLimit,
            boolean submit) {
        var svc = bean(PropertyCountService.class);
        var c = Actors.as(propertyOfficer, () -> svc.open(new PropertyCountService.OpenInput(kind, fund, office, date, committee)));
        var seen = c.rows().stream().filter(r -> notFound == null || !r.description().contains(notFound)).map(PropertyCountService.CountRow::propertyNo)
                .limit(scanLimit == null ? Long.MAX_VALUE : scanLimit).toList();
        for (var no : seen) {
            Actors.as(propertyOfficer, () -> svc.scan(c.id(), new PropertyCountService.ScanInput(no, "Serviceable", null, null)));
        }
        if (submit) {
            Actors.as(propertyOfficer, () -> svc.submit(c.id()));
        }
        return c.id();
    }

    public void approveCount(UUID countId, long approver) {
        wf.approve(Fa.COUNT_WORKFLOW, countId, approver);
    }
}
