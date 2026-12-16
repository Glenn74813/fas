package localportal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationContext;
import org.springframework.context.event.EventListener;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.support.Actors;

/**
 * Synthetic demo data for {@link LocalPortal}: people in the main roles (so maker-checker can be tried with two
 * users), one office, a small illustrative chart, the current fiscal year open, and a few postings. None of it is
 * PCSO's chart, rules or figures.
 */
class DemoData {

    private static final Logger log = LoggerFactory.getLogger(DemoData.class);

    /**
     * A demo user. {@code office} is the code of the office (and the offices below it) the user's roles are limited to,
     * or null for head office (unscoped) access. The branches are created by the areas, after the users, so an
     * office-limited user's grants are made by {@link BranchScopeDemo} once its office exists.
     */
    record DemoUser(String name, String description, List<String> roles, String office) {
        DemoUser(String name, String description, List<String> roles) {
            this(name, description, roles, null);
        }
    }

    /** Stands for every role in the role table: the demo account below holds them all. */
    static final List<String> ALL_ROLES = List.of("*");

    /** The records behind each part of the menu, in this order (approvals for the all-roles account come last). */
    static final List<DemoArea> AREAS = List.of(new TreasuryPayablesDemo(), new ReceivablesDemo(), new SupplyPropertyDemo(), new AccountingAdminDemo(), new BirDemo(),
            new ComplianceDemo(), new PfrsDemo(), new PfrsMeasurementDemo(), new DimensionsDemo(), new RetentionDemo(), new IntegrityDemo(), new ForeignCurrencyDemo(),
            new WorkflowDemo(), new ValidationRulesDemo(), new TemplatesDemo(), new UploadTransferGatewayDemo(), new GlInquiryDemo(), new JournalEntryDemo(),
            new ChartControlDemo(), new CostAllocationDemo(), new GlControlsDemo(), new FundUtilizationDemo(), new ManagementToolsDemo(),
            new NotificationsDemo(), new DataIntegrationDemo(), new CollectionsDepositsDemo(), new CashManagementGeneralDemo(), new SupplierMasterDemo(), new TaxComplianceDemo(), new PaymentProcessingDemo(), new BillWordingDemo(), new CheckLifeCycleDemo(), new CashPositionForecastDemo(), new CheckPreparationDemo(), new CheckLifeCycleGapsDemo(), new ApLedgerConfirmationDemo(), new BillingTemplatesDemo(), new AccountStatementsDemo(), new PettyCashMatchingDemo(), new PcsoRulesDemo(), new PcsoDecisionsDemo(), new PcsoFeedsDemo(), new BankReconDailyDemo(), new RevenueAllocationDemo(), new BranchScopeDemo(), new SettingsFormsDemo(), new WriteOffPolicyDemo(), new FloatNotOnUsDemo(), new ClosingDemo()); // closing (TOR 5.x) last: it closes last year after the others have posted

    static final List<DemoUser> USERS = List.of(
            new DemoUser("Demo All Roles", "Demo only: holds every role, so every menu and action is open."
                    + " A document still needs a different user to approve it", ALL_ROLES),
            new DemoUser("Ana Administrator", "Security, org structure, workflow admin, auditor; super administrator (AI assistant)",
                    List.of("SECURITY_ADMIN", "ORG_STRUCTURE_ADMIN", "WORKFLOW_ADMIN", "AUDITOR", "SUPER_ADMIN")),
            new DemoUser("Ben Accountant", "Prepares journals, requests chart changes; budget override requests",
                    List.of("ACCOUNTANT")),
            new DemoUser("Carla Chief Accountant", "Approves journals, manages periods, statement layouts, posting rules",
                    List.of("CHIEF_ACCOUNTANT")),
            new DemoUser("Dante Controller", "Approves chart changes, reopenings, year-end, rules and layouts",
                    List.of("CONTROLLER")),
            new DemoUser("Ella Budget Officer", "Loads budgets and requests amendments", List.of("BUDGET_OFFICER")),
            new DemoUser("Fe Budget Approver", "Approves budgets, amendments and overrides", List.of("BUDGET_APPROVER")),
            new DemoUser("Gio Supplier Admin", "Maintains the supplier master", List.of("SUPPLIER_ADMIN")),
            new DemoUser("Hana Supplier Approver", "Approves supplier changes", List.of("SUPPLIER_APPROVER")),
            new DemoUser("Kim Collecting Officer", "Issues orders of payment", List.of("COLLECTING_OFFICER")),
            new DemoUser("Leo Cashier", "Collects payments, issues receipts, records deposits", List.of("CASHIER")),
            new DemoUser("Rod Cashier", "Second cashier at the Head Office, on a receipt series of his own (C02)", List.of("CASHIER")),
            new DemoUser("Mia Treasury Officer", "Opens bank accounts, requests fund transfers", List.of("TREASURY_OFFICER")),
            new DemoUser("Noel Treasurer", "Approves bank accounts, receipt cancellations and transfers", List.of("TREASURER")),
            new DemoUser("Olga AP Clerk", "Prepares disbursement vouchers, enters and matches supplier invoices", List.of("AP_CLERK")),
            new DemoUser("Dina Department Manager", "Approves matched supplier invoices (AP clearing entries)", List.of("AP_DEPARTMENT_MANAGER")),
            new DemoUser("Pia Check Preparer", "Prepares checks, registers booklets", List.of("CHECK_PREPARER")),
            new DemoUser("Quin Countersignatory", "First signature on checks", List.of("CHECK_SIGNATORY_1")),
            new DemoUser("Rosa Principal Signatory", "Principal signature on checks", List.of("CHECK_SIGNATORY_2")),
            new DemoUser("Sam Disbursing Officer", "Releases signed checks", List.of("DISBURSING_OFFICER")),
            new DemoUser("Tess Bank Reconciler", "Uploads bank statements, reconciles bank accounts", List.of("BANK_RECONCILER")),
            new DemoUser("Uma Petty Cash Custodian", "Issues petty cash vouchers, requests replenishment", List.of("PETTY_CASH_CUSTODIAN")),
            new DemoUser("Vic Revenue Accountant", "Uploads sales, keeps games, recognizes drawn advance sales", List.of("REVENUE_ACCOUNTANT")),
            new DemoUser("Wes AR Accountant", "Keeps agents, uploads and applies remittances, requests write-offs and transfers",
                    List.of("AR_ACCOUNTANT")),
            new DemoUser("Xia AR Supervisor", "Approves sales, agent and remittance uploads and write-offs", List.of("AR_SUPERVISOR")),
            new DemoUser("Yul Legal Officer", "Records garnishment and endorses accounts for legal action", List.of("LEGAL_COLLECTION_OFFICER")),
            new DemoUser("Ria Requisitioner", "Prepares purchase requests", List.of("REQUISITIONER")),
            new DemoUser("Ken Procurement Officer", "Canvasses, awards and prepares purchase orders", List.of("PROCUREMENT_OFFICER")),
            new DemoUser("Lou Procurement Approver", "Approves purchase requests and orders", List.of("PROCUREMENT_APPROVER")),
            new DemoUser("Sol Supply Officer", "Keeps items and warehouses, receives deliveries, issues stock", List.of("SUPPLY_OFFICER")),
            new DemoUser("Ike Inspection Officer", "Inspects and accepts deliveries", List.of("INSPECTION_OFFICER")),
            new DemoUser("Ina Inventory Approver", "Approves requisitions", List.of("INVENTORY_APPROVER")),
            new DemoUser("Pat Property Officer", "Registers property, issues PAR/ICS, prepares transfers, depreciation and disposals", List.of("PROPERTY_OFFICER")),
            new DemoUser("Ray Property Approver", "Approves property registrations, transfers and disposals", List.of("PROPERTY_APPROVER")),
            new DemoUser("Bea Billing Officer", "Keeps customers, prepares bills, records payments, issues e-invoices and e-receipts", List.of("BILLING_OFFICER")),
            new DemoUser("Bo Billing Supervisor", "Approves billing templates, cancellations and penalty or fee adjustments; watches the BIR EIS queue", List.of("BILLING_SUPERVISOR")),
            new DemoUser("Ivan Config Maker", "Proposes settings and number formats", List.of("CONFIG_MAKER")),
            new DemoUser("Joy Config Approver", "Approves settings and number formats", List.of("CONFIG_APPROVER")),
            new DemoUser("Yna Records Clerk", "Staff with no system roles: sees her own property accountability", List.of()),
            new DemoUser("Iris Integration Admin", "Watches outbound integrations; releases held or failed messages", List.of("INTEGRATION_ADMIN")),
            new DemoUser("Sid System Admin", "Watches the error and transaction logs; acknowledges and resolves errors", List.of("SYSTEM_ADMIN")),
            new DemoUser("Rhea Records Officer", "Keeps the records retention schedule, archives records, prepares disposal requests", List.of("RECORDS_OFFICER")),
            new DemoUser("Rex Records Approver", "Approves the retention schedule and records disposals", List.of("RECORDS_APPROVER")),
            new DemoUser("Wally Workflow Approver", "Approves routing changes, holidays and office hours", List.of("WORKFLOW_APPROVER")),
            new DemoUser("Agnes AGM Corporate", "AGM, Corporate Services: approval level above the Finance Head", List.of("AGM_CORPORATE")),
            new DemoUser("Gil General Manager", "General Manager: last approval level of the largest amounts", List.of("GENERAL_MANAGER")),
            new DemoUser("Tito Third Signatory", "Third signature on checks above the amount PCSO sets", List.of("CHECK_SIGNATORY_3")),
            // Branch users (TOR 1.6, 27.2.10): their roles are limited to one office and the offices below it, so they
            // see and act on that office's records only; another office's record opens as "not found".
            new DemoUser("Cebu Branch Cashier", "Cebu Branch only: collects orders of payment, issues receipts, deposits to Cebu's bank account."
                    + " Sees no other office's receipts or bank accounts", List.of("CASHIER"), BranchScopeDemo.CEBU),
            new DemoUser("Cebu Branch Accountant", "Cebu Branch only: prepares Cebu's journals and disbursement vouchers, reads its reports."
                    + " Sees no other office's vouchers or journals", List.of("ACCOUNTANT", "AP_CLERK"), BranchScopeDemo.CEBU),
            new DemoUser("Davao Branch Cashier", "Davao Branch only: collects, issues receipts and deposits for Davao; sees nothing of Cebu",
                    List.of("CASHIER"), BranchScopeDemo.DAVAO),
            new DemoUser("NCR Region Head", "NCR region only (read-only): every NCR branch's records and reports, nothing of the other regions",
                    List.of("AUDITOR"), BranchScopeDemo.NCR),
            // A second account with every role, for the automated screen checks: one user is signed in at one terminal
            // only, so a check that signed in as Demo All Roles would sign out the person using it.
            new DemoUser("Screen Check (all roles)", "Demo only: used by the automated screen checks, so they do not sign Demo All Roles out", ALL_ROLES));

    private final ApplicationContext ctx;

    DemoData(ApplicationContext ctx) {
        this.ctx = ctx;
    }

    @EventListener(ApplicationReadyEvent.class)
    void load() {
        var ids = new IdentityFixtures(ctx);
        var userIds = new java.util.HashMap<String, Long>();
        for (var u : USERS) {
            var id = ids.user(u.name());
            userIds.put(u.name(), id);
            if (u.office() != null) {
                continue; // granted by BranchScopeDemo once the office exists
            }
            var roles = u.roles() == ALL_ROLES
                    ? ctx.getBean(org.springframework.jdbc.core.simple.JdbcClient.class)
                            .sql("SELECT code FROM iam.role ORDER BY code").query(String.class).list()
                    : u.roles();
            roles.forEach(r -> ids.activeGrant(id, r));
            userIds.put(u.name(), id);
        }
        long chief = userIds.get("Carla Chief Accountant");
        long controller = userIds.get("Dante Controller");
        var acct = new AccountingFixtures(ctx);
        var today = ctx.getBean(BusinessClock.class).today();
        var year = today.getYear();
        acct.year(chief, year);
        acct.openYear(chief, year);
        var ho = new OrgFixtures(ctx).named(userIds.get("Ana Administrator"), "HO", "Head Office (demo)", "HEAD_OFFICE", null, AccountingFixtures.EPOCH);

        // The COA chart for government corporations (COA Circular 2020-002, updated 2019), as the ACCOUNTS import would load it.
        acct.chart(controller, "/localportal/chart-of-accounts-2019.csv");

        // Demo posting rules and number formats, approved by a second person as the real flow requires.
        acct.rule(chief, controller, "COLLECTION", "UNDEPOSITED", null, null, "10101010");
        acct.rule(chief, controller, "COLLECTION", "REVENUE", null, "BID_DOCUMENTS", "40201990");
        acct.rule(chief, controller, "COLLECTION", "REVENUE", null, "RENTAL", "40202050");
        acct.rule(chief, controller, "FUND_TRANSFER", "TRANSFER_OUT", null, null, "50214090");
        acct.rule(chief, controller, "FUND_TRANSFER", "TRANSFER_IN", null, null, "40301050");
        // dishonored checks and cash overages and shortages (GAM Vol. I ch. 5 §34, 36)
        acct.rule(chief, controller, "COLLECTION", "DISHONORED_CHECK", null, null, "10399990");
        acct.rule(chief, controller, "COLLECTION", "OFFICER_SHORTAGE", null, null, "10399020");
        acct.rule(chief, controller, "COLLECTION", "OVERAGE", null, null, "40699990");
        acct.rule(chief, controller, "COLLECTION", "REVENUE", null, "DISHONORED_CHECK", "10399990");      // a dishonored check paid again
        acct.rule(chief, controller, "COLLECTION", "REVENUE", null, "SHORTAGE_RESTITUTION", "10399020");  // a shortage restituted
        var cfg = new ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport(ctx);
        long maker = userIds.get("Ivan Config Maker");
        long checker = userIds.get("Joy Config Approver");
        cfg.series(maker, checker, "ORDER_OF_PAYMENT", "Orders of payment (demo)", "ORDER_OF_PAYMENT", "OP-{YYYY}-{SEQ:6}", AccountingFixtures.EPOCH);
        cfg.series(maker, checker, "CASH_RECEIPT", "Receipts (demo)", "CASH_RECEIPT", "AR-{YYYY}-{SEQ:6}", AccountingFixtures.EPOCH);
        cfg.series(maker, checker, "DEPOSIT_SLIP", "Deposit slips (demo)", "DEPOSIT_SLIP", "DS-{YYYY}-{SEQ:6}", AccountingFixtures.EPOCH);
        cfg.series(maker, checker, "DISHONORED_CHECK", "Notices of dishonored checks (demo)", "DISHONORED_CHECK", "NDC-{YYYY}-{SEQ:4}", AccountingFixtures.EPOCH);
        var cash = new ph.gov.pcso.fas.cashmanagement.internal.CashFixtures(ctx);
        cash.bankAccount(userIds.get("Mia Treasury Officer"), userIds.get("Noel Treasurer"), "HO-OPR-01", "Demo Bank", "000111222333",
                "OPERATING", ho, "10102020");
        cash.bankAccount(userIds.get("Mia Treasury Officer"), userIds.get("Noel Treasurer"), "HO-CHR-01", "Demo Bank", "000444555666",
                "CHARITY", ho, "10102030");

        var posting = ctx.getBean(PostingApi.class);
        var tx = new TransactionTemplate(ctx.getBean(PlatformTransactionManager.class));
        var first = today.withDayOfMonth(1);
        // the operating account funds the demo investments placed four to two months ago (PfrsMeasurementDemo,
        // ComplianceDemo), so it is funded first, on the day of the earliest placement: without this its book cash ran
        // below zero, which a government bank account never shows. Kept apart from "Demo opening balance", which the
        // browser tests count.
        post(tx, posting, chief, "DEMO-0", first.minusMonths(4), "Demo funding of the operating account before its investment placements",
                ho, "10102020", "30101020", "5000000.00");
        post(tx, posting, chief, "DEMO-1", first, "Demo opening balance", ho, "10102020", "30101020", "1000000.00");
        post(tx, posting, chief, "DEMO-2", first.plusDays(2), "Demo collection", ho, "10101030", "40201990", "125000.00");
        post(tx, posting, chief, "DEMO-3", first.plusDays(5), "Demo office supplies", ho, "50203010", "10102020", "18500.50");
        // a demo cash flow statement over the demo cash accounts (10102020 and 10101030)
        var cfg0 = new ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport(ctx);
        cfg0.approved(userIds.get("Ivan Config Maker"), userIds.get("Joy Config Approver"), "fr.cash-accounts", "[\"10102020\",\"10101030\"]", AccountingFixtures.EPOCH);
        new ph.gov.pcso.fas.financialreporting.internal.StatementTestSupport(ctx).demoCashFlow(chief, controller, AccountingFixtures.EPOCH, "4", "5", "3",
                List.of("10102020", "10101030"));
        loadPayables(userIds, acct, cfg, chief, controller, ho, year);
        loadReceivables(userIds, acct, cfg, chief, controller, ho, today);
        loadBudgetPlanning(userIds, ho, today);
        loadForeignCurrency(userIds, acct, chief, controller, ho, today);
        loadCostAllocation(userIds, acct, tx, chief, controller, ho, today);
        // the sample COA-format templates (docs/samples/coa-templates), approved by a second person as the real flow requires
        new ph.gov.pcso.fas.documents.internal.DocumentFixtures(ctx).approveSamples(userIds.get("Ivan Config Maker"), userIds.get("Joy Config Approver"));
        // a bank statement for HO-OPR-01 (opening funds and a service charge) for Tess to match and reconcile
        upload(userIds.get("Tess Bank Reconciler"), userIds.get("Noel Treasurer"), "BANK_STATEMENT", "IMPORT_BANK_STATEMENT", "demo-statement.csv",
                "bank_account_code,txn_date,bank_ref,description,reference,debit,credit,balance,opening_balance,closing_balance\n"
                        + "HO-OPR-01," + today.withDayOfMonth(1) + ",DEMO-ST-1,Opening funds (demo),,,1000000.00,1000000.00,0.00,999750.00\n"
                        + "HO-OPR-01," + today + ",DEMO-ST-2,Service charge (demo),,250.00,,999750.00,,\n");
        // the lease register: a canteen space PCSO leases out, and a warehouse it rents
        var fa = new ph.gov.pcso.fas.fixedassets.internal.FaTestSupport(ctx);
        fa.lease(userIds.get("Pat Property Officer"), "LESSOR", "Canteen space, ground floor (demo)", "Head office", "Demo Caterer Inc.", "LC-DEMO-01",
                today.minusMonths(6), today.plusMonths(18), "15000.00", ho);
        fa.lease(userIds.get("Pat Property Officer"), "LESSEE", "Warehouse, 400 sq m (demo)", "Quezon City", "Demo Realty Corp.", "LW-DEMO-01",
                today.minusMonths(20), today.plusDays(45), "80000.00", ho);
        // one synthetic error, so the error log has something to acknowledge and resolve (it alerts Sid)
        ctx.getBean(ph.gov.pcso.fas.shared.error.ErrorRecorder.class).record(new ph.gov.pcso.fas.shared.error.ErrorRecorder.Failure(
                ph.gov.pcso.fas.shared.error.ErrorRecorder.Severity.ERROR, "DEMO_ERROR", "Synthetic error for the demo portal", "demo-data",
                "Demo data load", "None: a demonstration entry", new IllegalStateException("Synthetic error for the demo portal")));
        var demo = new DemoContext(ctx, java.util.Map.copyOf(userIds), ho, today);
        for (var area : AREAS) {
            log.info("Loading demo records: {}", area.getClass().getSimpleName());
            area.load(demo);
        }
        PcsoRulesDemo.afterAllAreas(demo); // increment 101: kinds of claim, DST and LGU tables once every area has its vouchers and games
        // the COA Circular 2022-004 low-valued limit, set once the demo property is loaded so new ICSs are low- or high-valued
        new ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport(ctx).approved(userIds.get("Ivan Config Maker"), userIds.get("Joy Config Approver"),
                "fa.semi-expendable-low-value-limit", "5000.00", AccountingFixtures.EPOCH);
        log.info("Local portal ready: open the frontend dev server and choose a demo user");
    }

    /** Demo tax table, voucher series, posting rules, a supplier, a budget and a check booklet (all synthetic). */
    private void loadPayables(java.util.Map<String, Long> u, AccountingFixtures acct,
            ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport cfg, long chief, long controller, java.util.UUID ho, int year) {
        long maker = u.get("Ivan Config Maker");
        long checker = u.get("Joy Config Approver");
        cfg.approved(maker, checker, "ap.withholding-taxes", """
                [{"code":"DEMO_WT1","name":"Demo withholding 1% (not a BIR rate)","rate":0.01,"base":"NET_OF_VAT","vatRate":0.12,
                  "rounding":"HALF_UP","categories":["DEMO_GOODS"],"atc":"WC-DEMO"},
                 {"code":"DEMO_FT1","name":"Demo final tax 20% on rentals (not a BIR rate)","rate":0.20,"base":"GROSS","vatRate":0.12,
                  "rounding":"HALF_UP","categories":["DEMO_FINAL"],"atc":"WF-DEMO","section":"FINAL"}]""", AccountingFixtures.EPOCH);
        cfg.approved(maker, checker, "ap.withholding-agent", """
                {"tin":"000000000000","name":"Philippine Charity Sweepstakes Office","address":"Sun Plaza Building, 571 Shaw Blvd. (corner Princeton St.), Mandaluyong City, Metro Manila",
                 "zip":"1552","signatoryName":"Carla Chief Accountant","signatoryTin":"000000000000","signatoryTitle":"Chief Accountant (demo)"}""",
                AccountingFixtures.EPOCH);
        cfg.approved(maker, checker, "checks.stale-after-days", "180", AccountingFixtures.EPOCH);
        cfg.series(maker, checker, "DISBURSEMENT_VOUCHER", "Disbursement vouchers (demo)", "DISBURSEMENT_VOUCHER", List.of("FUND"),
                "DV-{FUND}-{YYYY}-{SEQ:5}", AccountingFixtures.EPOCH);
        acct.rule(chief, controller, "AP_VOUCHER", "WITHHOLDING", null, "DEMO_WT1", "20201010");
        acct.rule(chief, controller, "AP_VOUCHER", "WITHHOLDING", null, "DEMO_FT1", "20201010");
        // increment 131: the stale-checks account is a placeholder posting rule, Other Payables per the GAM, until PCSO approves its own
        acct.rule(chief, controller, "CHECK", "STALE", null, null, "29999990", "PLACEHOLDER: stale checks to Other Payables (GAM) until PCSO "
                + "approves its own account (TOR 15.8)", "Placeholder in force until PCSO decides (pcso-decisions row 7); replace by approving a new rule");
        var officeSupplier = new ph.gov.pcso.fas.suppliers.internal.SupplierFixtures(ctx).supplier(u.get("Gio Supplier Admin"), u.get("Hana Supplier Approver"),
                "SUP-0001", "Demo Office Supplies Corp.", "123456789-00000", "DEMO_GOODS", "20101010");
        var csv = "year,fund_code,org_unit_code,account_code,amount\n" + year + ",OPERATING,HO,50203010,500000.00\n" + year
                + ",OPERATING,HO,50215030,250000.00\n";
        var job = ph.gov.pcso.fas.support.Actors.as(u.get("Ella Budget Officer"), () -> ph.gov.pcso.fas.imports.internal.ImportTestSupport
                .upload(ctx, "BUDGET_LINES", "demo-budget.csv", new java.io.ByteArrayInputStream(csv.getBytes(java.nio.charset.StandardCharsets.UTF_8))));
        ph.gov.pcso.fas.support.Actors.as(u.get("Ella Budget Officer"), () -> ph.gov.pcso.fas.imports.internal.ImportTestSupport.submit(ctx, job.id()));
        new ph.gov.pcso.fas.workflow.internal.WorkflowFixtures(ctx).approve("IMPORT_BUDGET_LINES", job.id(), u.get("Fe Budget Approver"));
        var bank = ctx.getBean(org.springframework.jdbc.core.simple.JdbcClient.class)
                .sql("SELECT public_id FROM cash.bank_account WHERE code = 'HO-OPR-01'").query(java.util.UUID.class).single();
        new ph.gov.pcso.fas.checkmanagement.internal.CheckTestSupport(ctx).booklet(u.get("Pia Check Preparer"), bank, 1001, 1100, 7);
        // cash on hand for vouchers paid in cash by the disbursing officer
        acct.rule(chief, controller, "CASH_DISBURSEMENT", "CASH", "OPERATING", null, "19901030");
        var today = ctx.getBean(BusinessClock.class).today();
        post(new TransactionTemplate(ctx.getBean(PlatformTransactionManager.class)), ctx.getBean(PostingApi.class), chief, "DEMO-CASH", today, "Demo cash on hand", ho, "19901030", "30101020",
                "20000.00");
        // approved vouchers waiting for payment: two for a batch of checks, one to pay in cash
        var ap = new ph.gov.pcso.fas.accountspayable.internal.ApTestSupport(ctx);
        for (var v : List.of(new String[] {"Bond paper and toner (demo)", "SI-D-0001", "5600.00"}, new String[] {"Printer ink (demo)", "SI-D-0002", "3360.00"},
                new String[] {"Courier services (demo)", "SI-D-0003", "1120.00"})) {
            var dv = ap.draft(u.get("Olga AP Clerk"), "OPERATING", ho, officeSupplier, today, v[0], v[1], "50203010", v[2]);
            ap.submit(u.get("Olga AP Clerk"), dv, null);
            new ph.gov.pcso.fas.workflow.internal.WorkflowFixtures(ctx).approve("AP_DV", dv, chief);
        }

        // Petty cash: a fund of 10,000 held by Uma, funded from the bank by a demo journal.
        cfg.series(maker, checker, "PETTY_CASH_VOUCHER", "Petty cash vouchers (demo)", "PETTY_CASH_VOUCHER", List.of("FUND"),
                "PCV-{FUND}-{YYYY}-{SEQ:5}", AccountingFixtures.EPOCH);
        var custodianPayee = new ph.gov.pcso.fas.suppliers.internal.SupplierFixtures(ctx).supplier(u.get("Gio Supplier Admin"),
                u.get("Hana Supplier Approver"), "SUP-0002", "Uma Petty Cash Custodian (payee)", "987654321-00000", null, "20101010");
        new ph.gov.pcso.fas.cashmanagement.internal.CashTestSupport(ctx).pettyCashFund(u.get("Noel Treasurer"), u.get("Dante Controller"), "PCF-HO-01", ho,
                u.get("Uma Petty Cash Custodian"), custodianPayee, "10101020", "10000.00");
        post(new TransactionTemplate(ctx.getBean(PlatformTransactionManager.class)), ctx.getBean(PostingApi.class), chief, "DEMO-4",
                ctx.getBean(BusinessClock.class).today().withDayOfMonth(1).plusDays(1), "Demo petty cash fund established", ho,
                "10101020", "10102020", "10000.00");

        // Requests for Payment are numbered per fund; a year's insurance paid in advance is expensed month by month.
        cfg.series(maker, checker, "PAYMENT_REQUEST", "Requests for Payment (demo)", "PAYMENT_REQUEST", List.of("FUND"),
                "RFP-{FUND}-{YYYY}-{SEQ:5}", AccountingFixtures.EPOCH);
        var clock = ctx.getBean(BusinessClock.class).today();
        ap.approvedPrepaid(u.get("Ben Accountant"), chief, "OPERATING", ho, "Fire insurance of the head office (demo)", "19902050", "50215030", "12000.00",
                clock.withDayOfYear(1), 12, clock);
    }

    /**
     * Revenue allocation and AR: an area / region / branch, accounts and posting rules, one game with illustrative
     * ratios (not PCSO's), two agents and a day of sales. The rule for short and excess remittances is approved as a demo
     * version in {@code ReceivablesDemo} (Increment 182). Sample upload files with today's
     * dates are written to backend/target/demo-samples.
     */
    private void loadReceivables(java.util.Map<String, Long> u, AccountingFixtures acct,
            ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport cfg, long chief, long controller, java.util.UUID ho, LocalDate today) {
        long admin = u.get("Ana Administrator");
        var org = new OrgFixtures(ctx);
        var luzon = org.named(admin, "LUZON", "Luzon Area (demo)", "AREA", ho, AccountingFixtures.EPOCH);
        var ncr = org.named(admin, "NCR", "National Capital Region (demo)", "REGION", luzon, AccountingFixtures.EPOCH);
        var branch = org.named(admin, "NCR-01", "NCR Branch 1 (demo)", "BRANCH", ncr, AccountingFixtures.EPOCH);
        // inter-branch: the reciprocal accounts, the head office's fund to NCR-01, and supplies it sent that the branch has not booked yet
        cfg.approved(u.get("Ivan Config Maker"), u.get("Joy Config Approver"), "acct.reciprocal-accounts",
                "{\"dueFromBranches\":\"10304070\",\"dueToHeadOffice\":\"20301060\",\"branchTypes\":[\"BRANCH\"]}", AccountingFixtures.EPOCH);
        acct.interBranch(u.get("Ben Accountant"), today.withDayOfMonth(1), ho, branch, "10102020", "10101030", "50000.00", "HO_TO_BRANCH",
                "Revolving fund of the NCR-01 branch (demo)");
        var transit = "Supplies sent to NCR-01, not yet booked by the branch (demo)";
        Actors.as(chief, () -> new TransactionTemplate(ctx.getBean(PlatformTransactionManager.class)).execute(s -> ctx.getBean(PostingApi.class).post(
                new PostingApi.PostingRequest("demo", "DEMO", "DEMO-IB-TRANSIT", "POSTED", "demo:DEMO-IB-TRANSIT", today.withDayOfMonth(1), today.withDayOfMonth(1),
                        false, transit, List.of(new PostingApi.Line("10304070", "OPERATING", ho, new BigDecimal("2000.00"), null, transit, "BRANCH", "NCR-01"),
                                new PostingApi.Line("50203010", "OPERATING", ho, null, new BigDecimal("2000.00"), transit, null, null))))));
        acct.rule(chief, controller, "SALES", "RECEIVABLE", null, null, "10301260");
        acct.rule(chief, controller, "SALES", "REVENUE", null, null, "40202300");
        acct.rule(chief, controller, "SALES", "ADVANCE", null, null, "20502990");
        acct.rule(chief, controller, "SALES", "DEDUCTION", null, null, "50299150");
        acct.rule(chief, controller, "REMITTANCE", "UNTRANSFERRED", null, null, "10105050");
        acct.rule(chief, controller, "REMITTANCE", "AGENT_CREDIT", null, null, "29999040");
        acct.rule(chief, controller, "REMITTANCE", "AGENT_REFUND", null, null, "20401050"); // Inc 182: excess refundable to an inactive agent
        acct.rule(chief, controller, "AR_WRITE_OFF", "EXPENSE", null, null, "50503020");
        var cash = new ph.gov.pcso.fas.cashmanagement.internal.CashFixtures(ctx);
        cash.bankAccount(u.get("Mia Treasury Officer"), u.get("Noel Treasurer"), "NCR-COL-01", "Demo Bank", "000777888999", "OPERATING", branch, "10105050");

        new ph.gov.pcso.fas.revenueallocation.internal.RevTestSupport(ctx).game(u.get("Vic Revenue Accountant"), "DEMO_LOTTO");
        long maker = u.get("Ivan Config Maker");
        long checker = u.get("Joy Config Approver");
        cfg.approved(maker, checker, "rev.allocation-rules", """
                [{"game":"DEMO_LOTTO","rounding":"HALF_UP","deductionsBorneBy":"OPERATING/OPERATING","shares":[
                  {"fund":"PRIZE","category":"PRIZE","rate":0.55},{"fund":"CHARITY","category":"CHARITY","rate":0.30},
                  {"fund":"OPERATING","category":"OPERATING","rate":0.12},{"fund":"OPERATING","category":"PRINTING_COST","rate":0.03}]}]""",
                AccountingFixtures.EPOCH);
        cfg.approved(maker, checker, "ar.writeoff-threshold", "1.00", AccountingFixtures.EPOCH);
        var ar = new ph.gov.pcso.fas.accountsreceivable.internal.ArTestSupport(ctx);
        ar.agent(u.get("Wes AR Accountant"), "AG-0001", "Demo Lotto Outlet One", "NCR-01", today);
        ar.agent(u.get("Wes AR Accountant"), "AG-0002", "Demo Lotto Outlet Two", "NCR-01", today);

        var d = today.minusDays(1);
        var sales = "business_date,draw_date,game_code,agency_code,gross_sales,deductions,net_due\n"
                + d + "," + d + ",DEMO_LOTTO,AG-0001,20000.00,2000.00,18000.00\n"
                + d + "," + today + ",DEMO_LOTTO,AG-0001,5000.00,,\n"
                + d + "," + d + ",DEMO_LOTTO,AG-0002,10000.00,,\n";
        long vic = u.get("Vic Revenue Accountant");
        var job = Actors.as(vic, () -> ph.gov.pcso.fas.imports.internal.ImportTestSupport.upload(ctx, "SALES", "demo-sales.csv",
                new java.io.ByteArrayInputStream(sales.getBytes(java.nio.charset.StandardCharsets.UTF_8))));
        Actors.as(vic, () -> ph.gov.pcso.fas.imports.internal.ImportTestSupport.submit(ctx, job.id()));
        new ph.gov.pcso.fas.workflow.internal.WorkflowFixtures(ctx).approve("IMPORT_SALES", job.id(), u.get("Xia AR Supervisor"));
        // corrected ratios approved after yesterday's sales were allocated, effective yesterday: the sales can be recalculated
        cfg.approved(maker, checker, "rev.allocation-rules", """
                [{"game":"DEMO_LOTTO","rounding":"HALF_UP","deductionsBorneBy":"OPERATING/OPERATING","shares":[
                  {"fund":"PRIZE","category":"PRIZE","rate":0.50},{"fund":"CHARITY","category":"CHARITY","rate":0.35},
                  {"fund":"OPERATING","category":"OPERATING","rate":0.12},{"fund":"OPERATING","category":"PRINTING_COST","rate":0.03}]}]""", d);

        loadCollections(u, acct, cfg, chief, controller, ho, today);
        loadProcurement(u, cfg, ho, today);
        loadInventory(u, acct, cfg, chief, controller, ho, today);
        loadProperty(u, acct, cfg, chief, controller, ho, today);
        loadBilling(u, acct, cfg, chief, controller);

        // Files for trying the uploads by hand: AG-0001 pays exactly, AG-0002 is 0.50 short (applied by the demo rule), one agency is unknown.
        var remittances = "bank_account_code,remittance_date,bank_ref,agency_code,agency_name,branch_code,payment_mode,amount,sales_date_to\n"
                + "NCR-COL-01," + today + ",DEMO-R1,AG-0001,Demo Lotto Outlet One,NCR-01,ONCOLL,23000.00," + d + "\n"
                + "NCR-COL-01," + today + ",DEMO-R2,AG-0002,Demo Lotto Outlet Two,NCR-01,EPAY,9999.50," + d + "\n"
                + "NCR-COL-01," + today + ",DEMO-R3,AG-9999,Unknown Outlet,NCR-01,ONCOLL,500.00,\n";
        var moreSales = "business_date,draw_date,game_code,agency_code,gross_sales,deductions,net_due\n"
                + today + "," + today + ",DEMO_LOTTO,AG-0002,4000.00,400.00,3600.00\n";
        try {
            var dir = java.nio.file.Path.of("target", "demo-samples");
            java.nio.file.Files.createDirectories(dir);
            java.nio.file.Files.writeString(dir.resolve("remittances.csv"), remittances);
            java.nio.file.Files.writeString(dir.resolve("sales.csv"), moreSales);
            log.info("Demo upload files: {}", dir.toAbsolutePath());
        } catch (java.io.IOException e) {
            log.warn("Could not write the demo upload files", e);
        }
    }

    /**
     * Penalties, letters, collections, employee receivables and forfeitures, with illustrative rules and templates (not
     * PCSO's): an old sale of AG-0002 so penalties and dunning have something to show, an employee who can receive a
     * cash advance, and prizes of which one is past the demo claim period.
     */
    private void loadCollections(java.util.Map<String, Long> u, AccountingFixtures acct,
            ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport cfg, long chief, long controller, java.util.UUID ho, LocalDate today) {
        long maker = u.get("Ivan Config Maker");
        long checker = u.get("Joy Config Approver");
        acct.rule(chief, controller, "AR_PENALTY", "INCOME", null, null, "40202230");
        acct.rule(chief, controller, "AR_FEE", "INCOME", null, null, "40201130");
        acct.rule(chief, controller, "CASH_ADVANCE", "RECEIVABLE", null, null, "19901040");
        acct.rule(chief, controller, "CASH_ADVANCE", "REFUND", null, null, "10101010");
        cfg.approved(maker, checker, "ar.penalty-rules", """
                [{"code":"LATE","name":"Late remittance penalty (demo)","kind":"OVERDUE","graceDays":30,"method":"PERCENT_OF_OPEN","rate":0.02,
                  "rounding":"HALF_UP","fund":"OPERATING","category":"PENALTY"},
                 {"code":"BOUNCE","name":"Returned check fee (demo)","kind":"MANUAL","method":"FIXED","amount":500,"fund":"OPERATING","category":"FEES"}]""",
                AccountingFixtures.EPOCH);
        cfg.approved(maker, checker, "ar.letter-templates", """
                [{"code":"D30","name":"First notice (demo)","kind":"DUNNING","debtorType":"AGENT","minDays":30,"subject":"Notice of unpaid account {letterNo}",
                  "body":"Dear {debtorName},\\n\\nOur records show {amountDue} unpaid since {oldestDate} ({daysOverdue} days as of {asOf}). Please remit it within seven days.\\n\\nLetter {letterNo}"},
                 {"code":"D60","name":"Second notice (demo)","kind":"DUNNING","debtorType":"AGENT","minDays":60,"subject":"Second notice {letterNo}",
                  "body":"Dear {debtorName},\\n\\n{amountDue} remains unpaid since {oldestDate}.\\n\\nLetter {letterNo}"},
                 {"code":"DEMAND","name":"Demand letter (demo)","kind":"DEMAND","debtorType":"AGENT","subject":"Final demand {letterNo}",
                  "body":"Dear {debtorName},\\n\\nDemand is made for {amountDue}, unpaid since {oldestDate}.\\n\\nLetter {letterNo}"},
                 {"code":"E-LIQ","name":"Unliquidated advance (demo)","kind":"DUNNING","debtorType":"EMPLOYEE","minDays":1,"subject":"Liquidate your cash advance {letterNo}",
                  "body":"Dear {debtorName},\\n\\nYour cash advance of {amountDue} was due for liquidation on {oldestDate}.\\n\\nLetter {letterNo}"}]""",
                AccountingFixtures.EPOCH);
        cfg.approved(maker, checker, "ap.budget-exempt-accounts", "[\"19901040\"]", AccountingFixtures.EPOCH);
        cfg.approved(maker, checker, "rev.prize-claim-days", "30", AccountingFixtures.EPOCH);
        cfg.series(maker, checker, "CASH_ADVANCE", "Cash advances (demo)", "CASH_ADVANCE", List.of(), "CA-{YYYY}-{SEQ:5}", AccountingFixtures.EPOCH);
        cfg.series(maker, checker, "AR_LETTER", "Collection letters (demo)", "AR_LETTER", List.of(), "LTR-{YYYY}-{SEQ:6}", AccountingFixtures.EPOCH);

        var payee = new ph.gov.pcso.fas.suppliers.internal.SupplierFixtures(ctx).supplier(u.get("Gio Supplier Admin"), u.get("Hana Supplier Approver"),
                "SUP-0003", "Zed Field Officer (payee)", "555666777-00000", null, "20101010");
        new ph.gov.pcso.fas.accountsreceivable.internal.ArTestSupport(ctx).employee(u.get("Wes AR Accountant"), "EMP-0001", "Zed Field Officer", ho, payee);

        var old = today.minusDays(45);
        long vic = u.get("Vic Revenue Accountant");
        upload(vic, u.get("Xia AR Supervisor"), "SALES", "IMPORT_SALES", "demo-old-sales.csv",
                "business_date,draw_date,game_code,agency_code,gross_sales,deductions,net_due\n" + old + "," + old + ",DEMO_LOTTO,AG-0002,8000.00,,\n");
        upload(vic, u.get("Xia AR Supervisor"), "PRIZES", "IMPORT_PRIZES", "demo-prizes.csv", "prize_ref,draw_date,game_code,tier,amount,branch_code\n"
                + "DEMO-PZ-1," + old + ",DEMO_LOTTO,second prize,5000.00,NCR-01\n" + "DEMO-PZ-2," + today.minusDays(5) + ",DEMO_LOTTO,third prize,800.00,NCR-01\n");
    }

    /** Procurement: number series, illustrative PR categories, a second supplier and one approved PR to canvass (all synthetic). */
    private void loadProcurement(java.util.Map<String, Long> u, ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport cfg, java.util.UUID ho,
            LocalDate today) {
        long maker = u.get("Ivan Config Maker");
        long checker = u.get("Joy Config Approver");
        cfg.series(maker, checker, "PURCHASE_REQUEST", "Purchase requests (demo)", "PURCHASE_REQUEST", List.of("FUND"), "PR-{FUND}-{YYYY}-{SEQ:5}",
                AccountingFixtures.EPOCH);
        cfg.series(maker, checker, "PURCHASE_ORDER", "Purchase orders (demo)", "PURCHASE_ORDER", List.of("FUND"), "PO-{FUND}-{YYYY}-{SEQ:5}",
                AccountingFixtures.EPOCH);
        cfg.approved(maker, checker, "proc.pr-categories", """
                [{"code":"SUPPLIES","name":"Office supplies (demo)"},{"code":"EQUIPMENT","name":"Equipment (demo)"},{"code":"SERVICES","name":"Services (demo)"}]""",
                AccountingFixtures.EPOCH);
        cfg.approved(maker, checker, "budget.control-mode", "OPERATING", "SOFT", AccountingFixtures.EPOCH);
        paperSupplier = new ph.gov.pcso.fas.suppliers.internal.SupplierFixtures(ctx).supplier(u.get("Gio Supplier Admin"), u.get("Hana Supplier Approver"),
                "SUP-0004", "Demo Paper Trading", "222333444-00000", null, "20101010");
        new ph.gov.pcso.fas.inventory.internal.InvTestSupport(ctx).catalogue(u.get("Sol Supply Officer")); // the item master names the PR's codes
        new ph.gov.pcso.fas.procurement.internal.ProcTestSupport(ctx).approvedPr(u.get("Ria Requisitioner"), u.get("Lou Procurement Approver"), "OPERATING",
                ho, "SUPPLIES", "Office supplies for the fourth quarter (demo)", today.plusDays(21), List.of(
                        new ph.gov.pcso.fas.procurement.internal.ProcTestSupport.Item(ho, "50203010", "PEN-BLK", "Ballpen, black, 12 per box", "box", "50", "120.00"),
                        new ph.gov.pcso.fas.procurement.internal.ProcTestSupport.Item(ho, "50203010", "PAPER-A4", "Bond paper, A4, 500 sheets", "ream", "100", "250.00")));
    }

    private java.util.UUID paperSupplier;

    /**
     * Inventory: accounts and posting rules, IAR and RIS series, two categories (one FIFO, one weighted average), the demo
     * PR's items, a supply room, and one approved PO ready to receive (all synthetic).
     */
    private void loadInventory(java.util.Map<String, Long> u, AccountingFixtures acct, ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport cfg,
            long chief, long controller, java.util.UUID ho, LocalDate today) {
        long maker = u.get("Ivan Config Maker");
        long checker = u.get("Joy Config Approver");
        acct.rule(chief, controller, "INVENTORY", "STOCK", null, null, "10404010");
        acct.rule(chief, controller, "INVENTORY", "EXPENSE", null, null, "50203990");
        acct.rule(chief, controller, "IAR", "SUSPENSE", null, null, "29999990");
        acct.rule(chief, controller, "AP_MATCH", "CLEARING", null, null, "29999030");
        acct.rule(chief, controller, "AP_MATCH", "PRICE_VARIANCE", null, null, "50504990");
        acct.rule(chief, controller, "AP_MATCH", "DISCOUNT", null, null, "40699990");
        acct.rule(chief, controller, "INVENTORY", "ADJUSTMENT_GAIN", null, null, "40501990");
        acct.rule(chief, controller, "INVENTORY", "ADJUSTMENT_LOSS", null, null, "50504090");
        for (var s : List.of(new String[] {"STOCK_TRANSFER", "Stock transfers (demo)", "ST"}, new String[] {"STOCK_ADJUSTMENT", "Stock adjustments (demo)", "SA"},
                new String[] {"PURCHASE_RETURN", "Purchase returns (demo)", "RTS"}, new String[] {"PHYSICAL_COUNT", "Physical counts (demo)", "PC"})) {
            cfg.series(maker, checker, s[0], s[1], s[0], List.of("FUND"), s[2] + "-{FUND}-{YYYY}-{SEQ:5}", AccountingFixtures.EPOCH);
        }
        cfg.series(maker, checker, "IAR", "Inspection and acceptance reports (demo)", "IAR", List.of("FUND"), "IAR-{FUND}-{YYYY}-{SEQ:5}", AccountingFixtures.EPOCH);
        cfg.series(maker, checker, "RIS", "Requisition and issue slips (demo)", "RIS", List.of("FUND"), "RIS-{FUND}-{YYYY}-{SEQ:5}", AccountingFixtures.EPOCH);
        var invSetup = new ph.gov.pcso.fas.inventory.internal.InvTestSupport(ctx);
        invSetup.setUp(u.get("Sol Supply Officer"), ho);
        var wh2 = invSetup.warehouse(u.get("Sol Supply Officer"), "HO-WH2", ho);
        var supplies = new ph.gov.pcso.fas.procurement.internal.ProcTestSupport(ctx).approvedPo(u.get("Ria Requisitioner"), u.get("Ken Procurement Officer"),
                u.get("Lou Procurement Approver"), "OPERATING", ho, List.of(
                        new ph.gov.pcso.fas.procurement.internal.ProcTestSupport.Item(ho, "50203010", "PEN-BLK", "Ballpen, black, 12 per box", "box", "40", "120.00"),
                        new ph.gov.pcso.fas.procurement.internal.ProcTestSupport.Item(ho, "50203010", "FORM-DV", "Disbursement voucher forms, 100 per pad", "pad", "30",
                                "85.00")), paperSupplier, List.of("112.00", "80.00"), today.plusDays(7));
        // part of the ballpens delivered and accepted, so the valuation and reconciliation have stock (the rest stays to receive)
        var penLine = ctx.getBean(ph.gov.pcso.fas.procurement.PurchaseOrderApi.class).find(supplies).orElseThrow().lines().stream()
                .filter(l -> "PEN-BLK".equals(l.itemCode())).findFirst().orElseThrow().id();
        invSetup.acceptedIar(u.get("Sol Supply Officer"), u.get("Ike Inspection Officer"), supplies, wh2, today, "DR-DEMO-PEN1",
                List.of(new ph.gov.pcso.fas.inventory.internal.InvTestSupport.Delivered(penLine, "25", null)));
    }

    /**
     * Property: demo PPE and semi-expendable classes, accounts and rules, number series, an illustrative depreciation
     * start and disposal modes (not PCSO's), a second employee, and an approved PO of laptops and chairs to receive.
     */
    private void loadProperty(java.util.Map<String, Long> u, AccountingFixtures acct, ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport cfg,
            long chief, long controller, java.util.UUID ho, LocalDate today) {
        long maker = u.get("Ivan Config Maker");
        long checker = u.get("Joy Config Approver");
        acct.rule(chief, controller, "FA", "ASSET", null, "ICT", "10605030");
        acct.rule(chief, controller, "FA", "ASSET", null, "FURN", "10406010");
        acct.rule(chief, controller, "FA", "ACCUMULATED_DEPRECIATION", null, null, "10605031");
        acct.rule(chief, controller, "FA", "DEPRECIATION_EXPENSE", null, null, "50501050");
        acct.rule(chief, controller, "FA", "SEMI_EXPENSE", null, null, "50203220");
        acct.rule(chief, controller, "FA", "DISPOSAL_PROCEEDS", null, null, "10399990");
        acct.rule(chief, controller, "FA", "DISPOSAL_GAIN", null, null, "40501040");
        acct.rule(chief, controller, "FA", "DISPOSAL_LOSS", null, null, "50504040");
        acct.rule(chief, controller, "FA", "ACCUMULATED_IMPAIRMENT", null, null, "10605032");
        acct.rule(chief, controller, "FA", "IMPAIRMENT_LOSS", null, null, "50503090");
        acct.rule(chief, controller, "FA", "IMPROVEMENT_SOURCE", null, null, "10698030");
        // charges for lost property, reversed when relief is granted (COA Circular 2022-004 §4.18-4.19)
        acct.rule(chief, controller, "FA", "DUE_FROM_OFFICERS", null, null, "10399020");
        acct.rule(chief, controller, "FA", "OTHER_DEFERRED_CREDITS", null, null, "20501990");
        cfg.series(maker, checker, "PROPERTY_NUMBER", "Property numbers (demo)", "PROPERTY_NUMBER", List.of("FUND", "CLASS"), "{YYYY}-{CLASS}-{FUND}-{SEQ:6}",
                AccountingFixtures.EPOCH);
        for (var s : List.of(new String[] {"PAR", "PAR"}, new String[] {"ICS", "ICS"}, new String[] {"PROPERTY_TRANSFER", "PTR"},
                new String[] {"PROPERTY_DISPOSAL", "DSP"}, new String[] {"PROPERTY_COUNT", "CNT"}, new String[] {"GATE_PASS", "GP"})) {
            cfg.series(maker, checker, s[0], s[0] + " (demo)", s[0], List.of("FUND"), s[1] + "-{FUND}-{YYYY}-{SEQ:5}", AccountingFixtures.EPOCH);
        }
        cfg.approved(maker, checker, "fa.depreciation-policy", "{\"start\":\"NEXT_MONTH\"}", AccountingFixtures.EPOCH);
        cfg.approved(maker, checker, "fa.disposal-modes", "[{\"code\":\"PUBLIC_AUCTION\",\"name\":\"Public auction (demo)\",\"proceeds\":true},"
                + "{\"code\":\"DESTRUCTION\",\"name\":\"Destruction (demo)\",\"proceeds\":false},"
                + "{\"code\":\"DONATION\",\"name\":\"Donation (demo)\",\"proceeds\":false}]", AccountingFixtures.EPOCH);
        cfg.approved(maker, checker, "fa.tag-fields", "[\"PROPERTY_NO\",\"DESCRIPTION\",\"SERIAL_NO\",\"OFFICE\"]", AccountingFixtures.EPOCH);
        cfg.approved(maker, checker, "fa.asset-images", "{\"maxPerAsset\":6,\"maxMegabytes\":5,\"retainYears\":10}", AccountingFixtures.EPOCH);
        var register = new ph.gov.pcso.fas.fixedassets.internal.FaTestSupport(ctx);
        register.approvedClass(u.get("Pat Property Officer"), chief, "ICT", "ICT equipment (demo: 60 months, 5%)", "PPE", 60, "5");
        register.approvedClass(u.get("Pat Property Officer"), chief, "FURN", "Furniture, semi-expendable (demo: 60 months)", "SEMI_EXPENDABLE", 60, null);
        var yna = new ph.gov.pcso.fas.accountsreceivable.internal.ArTestSupport(ctx).employee(u.get("Wes AR Accountant"), "EMP-0002", "Yna Records Clerk", ho, null,
                new IdentityFixtures(ctx).publicId(u.get("Yna Records Clerk")));
        // property held before the system, so the register, tags and counts have something to show
        var pat = u.get("Pat Property Officer");
        var ray = u.get("Ray Property Approver");
        var projector = register.approvedOpening(pat, ray, "ICT", "Projector, 4000 lumens (demo)", "PJ-0001", "45000.00", today.minusYears(2), "OPERATING", ho, "Board room");
        register.approvedOpening(pat, ray, "ICT", "Desktop computer (demo)", "DT-0001", "52000.00", today.minusYears(1), "OPERATING", ho, "Records section");
        register.approvedOpening(pat, ray, "ICT", "Desktop computer (demo)", "DT-0002", "52000.00", today.minusYears(1), "OPERATING", ho, "Records section");
        register.issued(pat, yna, today, List.of(projector));
        upload(u.get("Ella Budget Officer"), u.get("Fe Budget Approver"), "BUDGET_LINES", "IMPORT_BUDGET_LINES", "demo-budget-property.csv",
                "year,fund_code,org_unit_code,account_code,amount\n" + today.getYear() + ",OPERATING,HO,10605030,300000.00\n" + today.getYear()
                        + ",OPERATING,HO,10406010,50000.00\n");
        new ph.gov.pcso.fas.procurement.internal.ProcTestSupport(ctx).approvedPo(u.get("Ria Requisitioner"), u.get("Ken Procurement Officer"),
                u.get("Lou Procurement Approver"), "OPERATING", ho, List.of(
                        new ph.gov.pcso.fas.procurement.internal.ProcTestSupport.Item(ho, "10605030", null, "Laptop computer, 14-inch", "unit", "2", "60000.00"),
                        new ph.gov.pcso.fas.procurement.internal.ProcTestSupport.Item(ho, "10406010", null, "Office chair, ergonomic", "piece", "4", "3800.00")),
                paperSupplier, List.of("58000.00", "3500.00"), today.plusDays(7));
    }

    /**
     * Billing: demo accounts and rules, an illustrative 12% tax (not a BIR rate table), a demo seller, number series,
     * approved demo templates and one customer. The BIR EIS link is the simulator ("SIMULATOR - NOT VALIDATED").
     */
    private void loadBilling(java.util.Map<String, Long> u, AccountingFixtures acct, ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport cfg,
            long chief, long controller) {
        long maker = u.get("Ivan Config Maker");
        long checker = u.get("Joy Config Approver");
        acct.rule(chief, controller, "BILLING", "RECEIVABLE", null, null, "10301010");
        acct.rule(chief, controller, "BILLING", "REVENUE", null, "RENT", "40202050");
        acct.rule(chief, controller, "BILLING", "REVENUE", null, "PENALTY", "40202230");
        acct.rule(chief, controller, "BILLING", "OUTPUT_TAX", null, null, "20501030");
        acct.rule(chief, controller, "BILLING", "CASH", null, null, "10101010");
        acct.rule(chief, controller, "BILLING", "ADVANCES", null, null, "20401050");
        cfg.approved(maker, checker, "bill.tax-rates", "[{\"code\":\"VAT\",\"name\":\"Demo VAT 12% (illustrative)\",\"rate\":0.12,\"inclusive\":false}]",
                AccountingFixtures.EPOCH);
        cfg.approved(maker, checker, "bill.payment-priority", "[\"PENALTY\",\"INTEREST\",\"PRINCIPAL\"]", AccountingFixtures.EPOCH);
        cfg.approved(maker, checker, "bill.seller", "{\"tin\":\"000-000-000-000\",\"name\":\"Philippine Charity Sweepstakes Office\",\"address\":\"Sun Plaza Building, 571 Shaw Blvd. (corner Princeton St.), Mandaluyong City, 1552 Metro Manila\",\"branchCode\":\"000\","
                + "\"email\":\"billing@demo.invalid\",\"ptiNumber\":\"PTI-DEMO-0000 (not issued by the BIR)\"}",
                AccountingFixtures.EPOCH);
        cfg.approved(maker, checker, "bill.eis-realtime", "true", AccountingFixtures.EPOCH);
        for (var s : List.of(new String[] {"E_BILL", "EB"}, new String[] {"E_INVOICE", "EI"}, new String[] {"E_RECEIPT", "ER"})) {
            cfg.series(maker, checker, s[0], s[0] + " (demo)", s[0], List.of("FUND"), s[1] + "-{FUND}-{YYYY}-{SEQ:6}", AccountingFixtures.EPOCH);
        }
        new ph.gov.pcso.fas.billing.internal.BillingTestSupport(ctx).demo(u.get("Bea Billing Officer"), u.get("Bo Billing Supervisor"));
        cfg.approved(u.get("Ivan Config Maker"), u.get("Joy Config Approver"), "bill.late-payment-penalty",
                "{\"ratePerMonth\":0.02,\"graceDays\":5,\"revenueCode\":\"PENALTY\"}", AccountingFixtures.EPOCH);
        var billingDay = ctx.getBean(BusinessClock.class).today();
        var headOffice = ctx.getBean(ph.gov.pcso.fas.organization.OrgDirectory.class).unitByCodeOn("HO", billingDay).orElseThrow().publicId();
        new ph.gov.pcso.fas.billing.internal.BillingTestSupport(ctx).demoStatements(u.get("Bea Billing Officer"), headOffice, billingDay);
    }

    /** Demo expense classes, an approved revenue and expenditure proposal and an annual procurement plan (all synthetic). */
    private void loadBudgetPlanning(java.util.Map<String, Long> u, java.util.UUID ho, LocalDate today) {
        new ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport(ctx).approved(u.get("Ivan Config Maker"), u.get("Joy Config Approver"),
                "bud.expense-classes", "{\"PS\":[\"50101010\"],\"MOOE\":[\"50203010\",\"50215030\",\"50299150\"],\"CO\":[\"10605030\",\"10406010\"]}", AccountingFixtures.EPOCH);
        var ella = u.get("Ella Budget Officer");
        new ph.gov.pcso.fas.budget.internal.BudgetTestSupport(ctx).approvedProposal(ella, u.get("Fe Budget Approver"), today.getYear(),
                "Demo sales and agents' deductions", ho, List.of("REVENUE|40202300|EVEN|12000000.00", "EXPENSE|50299150|EVEN|600000.00"));
        upload(ella, u.get("Fe Budget Approver"), "APP_ITEMS", "IMPORT_APP_ITEMS", "demo-app.csv",
                "year,fund_code,org_unit_code,item_code,description,account_code,unit,quantity,estimated_cost,mode,schedule\n"
                        + today.getYear() + ",OPERATING,HO,PPE-LAPTOP,Laptop computers,10605030,unit,2,130000.00,Public bidding,Q2\n"
                        + today.getYear() + ",OPERATING,HO,SUP-BOND,Bond paper,50203010,ream,500,125000.00,Shopping,Q1\n");
        // Inc 180: an amendment and a supplemental item with the GPPB PPMP / APP columns (RA 12009 IRR), shown on Procurement › PPMP and APP
        var y = today.getYear();
        upload(ella, u.get("Fe Budget Approver"), "APP_ITEMS", "IMPORT_APP_ITEMS", "demo-app-amendment-1.csv",
                "year,fund_code,org_unit_code,item_code,description,account_code,unit,quantity,estimated_cost,mode,schedule,plan_kind,pap_code,project_type,"
                        + "expense_class,early_procurement,pre_procurement_conference,procurement_start,procurement_end,delivery_period,posting_schedule,"
                        + "bid_opening_schedule,award_schedule,contract_schedule,supporting_documents,remarks\n"
                        + y + ",OPERATING,HO,PPE-LAPTOP,Laptop computers,10605030,unit,20,2600000.00,Public bidding,Q2,AMENDMENT,100000100001000 (demo),GOODS,CO,No,Yes,"
                        + y + "-03," + y + "-05,30 days after contract signing," + y + "-03," + y + "-04," + y + "-04," + y + "-05,"
                        + "Technical specifications; market study (demo),(demo) Quantity raised to 20 units for the branches\n"
                        + y + ",OPERATING,HO,CONS-ITAUDIT,IT systems audit consultant (demo),50299150,lot,1,900000.00,Negotiated procurement (small value),Q3,"
                        + "SUPPLEMENTAL,100000100002000 (demo),CONSULTING,MOOE,No,No," + y + "-07," + y + "-08,90 days," + y + "-07,," + y + "-08," + y + "-08,"
                        + "Terms of reference (demo),(demo) Added after the APP was approved\n");
    }

    private void upload(long uploader, long approver, String type, String workflow, String name, String csv) {
        var job = Actors.as(uploader, () -> ph.gov.pcso.fas.imports.internal.ImportTestSupport.upload(ctx, type, name,
                new java.io.ByteArrayInputStream(csv.getBytes(java.nio.charset.StandardCharsets.UTF_8))));
        Actors.as(uploader, () -> ph.gov.pcso.fas.imports.internal.ImportTestSupport.submit(ctx, job.id()));
        new ph.gov.pcso.fas.workflow.internal.WorkflowFixtures(ctx).approve(workflow, job.id(), approver);
    }

    private static void post(TransactionTemplate tx, PostingApi posting, long actor, String ref, LocalDate date, String text,
            java.util.UUID unit, String debit, String credit, String amount) {
        var a = new BigDecimal(amount);
        Actors.as(actor, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest("demo", "DEMO", ref, "POSTED", "demo:" + ref,
                date, date, false, text, List.of(
                        new PostingApi.Line(debit, "OPERATING", unit, a, null, text, null, null),
                        new PostingApi.Line(credit, "OPERATING", unit, null, a, text, null, null))))));
    }

    /**
     * Foreign currency: USD and JPY, approved USD rates for the first of the month and today, a JPY rate waiting for
     * approval, a dollar account funded at the first rate, and the revaluation posting rules, so the balances page shows
     * an unrealized gain ready to post.
     */
    private void loadForeignCurrency(java.util.Map<String, Long> u, AccountingFixtures acct, long chief, long controller, java.util.UUID ho, LocalDate today) {
        long accountant = u.get("Ben Accountant");
        acct.currency(accountant, chief, "USD", "US dollar", 2); // added on the chief accountant's approval (TOR 2.1.14)
        acct.currency(accountant, chief, "JPY", "Japanese yen", 0);
        var first = today.withDayOfMonth(1);
        acct.rate(accountant, chief, "USD", first, "56.10", "Reference rate adopted for the day (demo)");
        acct.foreignJournal(accountant, chief, first, ho, "10103020", "USD", "10000.00", "30101020", "Opening of the US dollar account (demo)");
        if (!today.equals(first)) {
            acct.rate(accountant, chief, "USD", today, "57.00", "Reference rate adopted for the day (demo)");
        }
        acct.rate(accountant, null, "JPY", today, "0.37125", "Reference rate adopted for the day (demo)");
        acct.rule(chief, controller, "FX_REVALUATION", "UNREALIZED_GAIN", null, null, "40501010");
        acct.rule(chief, controller, "FX_REVALUATION", "UNREALIZED_LOSS", null, null, "50504010");
    }

    /**
     * Cost allocation: the head office's rent (₱120,000 this month, in 50299050) shared 60/40 by an approved rule between its
     * finance and operations offices (charged to 50299990), and an IT-services rule by headcount waiting for Carla's approval.
     */
    private void loadCostAllocation(java.util.Map<String, Long> u, AccountingFixtures acct, TransactionTemplate tx, long chief, long controller,
            java.util.UUID ho, LocalDate today) {
        long accountant = u.get("Ben Accountant");
        var org = new OrgFixtures(ctx);
        var finance = org.named(u.get("Ana Administrator"), "HO-FIN", "Finance Department (demo)", "DEPARTMENT", ho, AccountingFixtures.EPOCH);
        var operations = org.named(u.get("Ana Administrator"), "HO-OPS", "Operations Department (demo)", "DEPARTMENT", ho, AccountingFixtures.EPOCH);
        post(tx, ctx.getBean(PostingApi.class), chief, "DEMO-RENT", today.withDayOfMonth(1), "Office rent for the month (demo)", ho, "50299050", "10102020",
                "120000.00");
        acct.allocationRule(accountant, chief, "RENT", "Head office rent by floor area (demo)", "50299050", ho, "RATIO", null, "50299990",
                List.of(finance, operations), List.of("60", "40"));
        acct.allocationRule(accountant, null, "IT-SVC", "IT services by headcount (demo)", "50211990", ho, "VARIABLE", "Headcount", "50299990",
                List.of(finance, operations), null);
    }
}
