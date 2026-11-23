package ph.gov.pcso.fas.fixedassets.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.decoder.Decoder;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.accountsreceivable.internal.ArTestSupport;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * The rest of property management on SQL Server: impairment with its posting and its effect on depreciation and
 * disposal, property tags with QR codes that are replaced and still resolve, the physical count (RPCPPE) with missing
 * items and items found from other offices, repairs, inactive property and the employee's own accountability. All
 * property, prices, accounts and people are synthetic test data.
 */
@Tag("TOR-22.4.11")
@Tag("TOR-22.4.17")
@Tag("TOR-22.9.1")
@Tag("TOR-22.3.3")
class PropertyOpsIT extends SqlServerIntegrationTest {

    static final String ACCUM = "1F-ACCIT";
    static final String IMP_LOSS = "5F-IMPIT";
    static final String ACCUM_IMP = "1F-AIMPIT";
    static final String LOSS = "5F-LOSSIT";

    @Autowired
    ApplicationContext ctx;
    @Autowired
    RegisterService register;
    @Autowired
    AccountabilityService accountability;
    @Autowired
    DisposalService disposals;
    @Autowired
    DepreciationService depreciation;
    @Autowired
    ImpairmentService impairments;
    @Autowired
    AdjustmentService adjustments;
    @Autowired
    TagService tags;
    @Autowired
    PropertyCountService counts;
    @Autowired
    RepairService repairs;
    @Autowired
    FaReports reports;
    @Autowired
    ConfigLookup config;
    @Autowired
    PropertyForms forms;
    @Autowired
    TransferService transfers;
    @Autowired
    JdbcClient jdbc;

    long property, propertyApprover, chief, accountant, staff, arAcct;
    String sfx, ppeAccount, ppeClass, semiClass;
    UUID officeA, officeB, empStaff;
    LocalDate today = LocalDate.now(ZoneId.of("Asia/Manila"));
    WorkflowFixtures wf;

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        property = user(fx, "Property Officer", "PROPERTY_OFFICER");
        propertyApprover = user(fx, "Property Approver", "PROPERTY_APPROVER");
        chief = user(fx, "Chief Accountant", "CHIEF_ACCOUNTANT");
        accountant = user(fx, "Accountant", "ACCOUNTANT");
        var controller = user(fx, "Controller", "CONTROLLER");
        arAcct = user(fx, "AR Accountant", "AR_ACCOUNTANT");
        sfx = Long.toString(System.nanoTime() % 1_000_000);
        staff = fx.user("Staff Member " + sfx); // no property permission at all
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        var cfg = new ConfigTestSupport(ctx);
        synchronized (FixedAssetsIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", today.getYear()).query(Long.class).single() == 0) {
                acct.year(chief, today.getYear());
                acct.openYear(chief, today.getYear());
            }
            var maker = user(fx, "Config Maker", "CONFIG_MAKER");
            var checker = user(fx, "Config Approver", "CONFIG_APPROVER");
            if (jdbc.sql("SELECT COUNT(*) FROM acct.account WHERE code = :c").param("c", ACCUM).query(Long.class).single() == 0) {
                // the same rules FixedAssetsIT sets up, whichever runs first
                acct.rule(chief, controller, "FA", "ACCUMULATED_DEPRECIATION", null, null, acct.account(controller, ACCUM, "ASSET", null, true, false, null));
                acct.rule(chief, controller, "FA", "DEPRECIATION_EXPENSE", null, null, acct.account(controller, "5F-DEPIT", "EXPENSE", null, true, false, null));
                acct.rule(chief, controller, "FA", "SEMI_EXPENSE", null, null, acct.account(controller, "5F-SEMIT", "EXPENSE", null, true, false, null));
                acct.rule(chief, controller, "FA", "DISPOSAL_PROCEEDS", null, null, acct.account(controller, "1F-PRCIT", "ASSET", null, true, false, null));
                acct.rule(chief, controller, "FA", "DISPOSAL_GAIN", null, null, acct.account(controller, "4F-GAINIT", "INCOME", null, true, false, null));
                acct.rule(chief, controller, "FA", "DISPOSAL_LOSS", null, null, acct.account(controller, LOSS, "EXPENSE", null, true, false, null));
                cfg.approved(maker, checker, Fa.POLICY_KEY, "{\"start\":\"NEXT_MONTH\"}", AccountingFixtures.EPOCH);
                cfg.approved(maker, checker, Fa.MODES_KEY, "[{\"code\":\"PUBLIC_AUCTION\",\"name\":\"Public auction\",\"proceeds\":true},"
                        + "{\"code\":\"DESTRUCTION\",\"name\":\"Destruction\",\"proceeds\":false}]", AccountingFixtures.EPOCH);
            }
            if (jdbc.sql("SELECT COUNT(*) FROM acct.account WHERE code = :c").param("c", IMP_LOSS).query(Long.class).single() == 0) {
                acct.rule(chief, controller, "FA", "IMPAIRMENT_LOSS", null, null, acct.account(controller, IMP_LOSS, "EXPENSE", null, true, false, null));
                acct.rule(chief, controller, "FA", "ACCUMULATED_IMPAIRMENT", null, null, acct.account(controller, ACCUM_IMP, "ASSET", null, true, false, null));
                cfg.approved(maker, checker, Fa.TAG_FIELDS_KEY, "[\"PROPERTY_NO\",\"DESCRIPTION\",\"OFFICE\"]", AccountingFixtures.EPOCH);
            }
            for (var s : List.of(Fa.PROPERTY_SERIES, Fa.PAR_SERIES, Fa.ICS_SERIES, Fa.DISPOSAL_SERIES, Fa.COUNT_SERIES, Fa.TRANSFER_SERIES)) {
                if (jdbc.sql("SELECT COUNT(*) FROM cfg.number_series WHERE code = :c").param("c", s).query(Long.class).single() == 0) {
                    var dims = s.equals(Fa.PROPERTY_SERIES) ? List.of("FUND", "CLASS") : List.of("FUND");
                    var format = switch (s) {
                        case Fa.PROPERTY_SERIES -> "{YYYY}-{CLASS}-{FUND}-{SEQ:6}";
                        case Fa.DISPOSAL_SERIES -> "DSP-{FUND}-{YYYY}-{SEQ:5}";
                        case Fa.COUNT_SERIES -> "CNT-{FUND}-{YYYY}-{SEQ:5}";
                        case Fa.TRANSFER_SERIES -> "PTR-{FUND}-{YYYY}-{SEQ:5}";
                        default -> s + "-{FUND}-{YYYY}-{SEQ:5}";
                    };
                    cfg.series(maker, checker, s, s, s, dims, format, AccountingFixtures.EPOCH);
                }
            }
        }
        var orgFx = new OrgFixtures(ctx);
        officeA = orgFx.unit(chief, "PA" + sfx, AccountingFixtures.EPOCH);
        officeB = orgFx.unit(chief, "PB" + sfx, AccountingFixtures.EPOCH);
        ppeAccount = acct.account(controller, "1Q" + sfx, "ASSET", null, true, false, null);
        ppeClass = "EQP" + sfx;
        acct.rule(chief, controller, "FA", "ASSET", null, ppeClass, ppeAccount);
        semiClass = "CHR" + sfx;
        acct.rule(chief, controller, "FA", "ASSET", null, semiClass, acct.account(controller, "1S" + sfx, "ASSET", null, true, false, null));
        wf = new WorkflowFixtures(ctx);
        var c = Actors.as(property, () -> register.requestClass(new RegisterService.ClassInput(ppeClass, "Equipment (test)", "PPE", 60, new BigDecimal("5"))));
        wf.approve(Fa.CLASS_WORKFLOW, c.id(), chief);
        empStaff = new ArTestSupport(ctx).employee(arAcct, "PE" + sfx, "Staff Member " + sfx, officeA, null, new IdentityFixtures(ctx).publicId(staff));
    }

    private static long user(IdentityFixtures fx, String name, String role) {
        var id = fx.user(name);
        fx.activeGrant(id, role);
        return id;
    }

    private BigDecimal gl(String code, UUID unit) {
        return jdbc.sql("""
                SELECT COALESCE(SUM(b.debit_total - b.credit_total), 0) FROM acct.gl_balance b JOIN acct.account a ON a.id = b.account_id
                JOIN org.org_unit u ON u.id = b.org_unit_id WHERE a.code = :c AND u.public_id = :u""").param("c", code).param("u", unit)
                .query(BigDecimal.class).single();
    }

    /**
     * Opening PPE of the office, approved: 60,000 with 5% residual over 60 months (950 a month), bought 13 months ago so
     * 12 months (11,400) were depreciated through last month.
     */
    private RegisterService.AssetView opening(String description, UUID office, String cost, String accumulated) {
        var bought = today.minusMonths(13).withDayOfMonth(5);
        var through = YearMonth.from(today).minusMonths(1).atEndOfMonth();
        var a = Actors.as(property, () -> register.registerOpening(new RegisterService.OpeningInput(ppeClass, description + " " + sfx, "M-1", "SN" + sfx,
                "unit", new BigDecimal(cost), bought, accumulated == null ? null : new BigDecimal(accumulated), accumulated == null ? null : through,
                "OPERATING", office, "Room 1", null, "Opening count")));
        wf.approve(Fa.REGISTER_WORKFLOW, a.id(), propertyApprover);
        return Actors.as(property, () -> register.get(a.id()));
    }

    @Autowired
    AssetImageService images;

    private static byte[] png(int width) {
        try {
            var img = new java.awt.image.BufferedImage(width, 4, java.awt.image.BufferedImage.TYPE_INT_RGB);
            var out = new java.io.ByteArrayOutputStream();
            javax.imageio.ImageIO.write(img, "png", out);
            return out.toByteArray();
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private AssetImageService.ImageView photo(UUID asset, String name, String caption) {
        var bytes = png(8);
        return Actors.as(property, () -> {
            try {
                return images.upload(asset, name, bytes.length, new java.io.ByteArrayInputStream(bytes), caption, today);
            } catch (java.io.IOException e) {
                throw new IllegalStateException(e);
            }
        });
    }

    @Autowired
    PropertyFeed feed;

    /** TOR 22.2.1: the live feed shows new card entries after the cursor, with what is open. */
    @Test
    @Tag("TOR-22.2.1")
    void theFeedShowsNewEntriesAfterItsCursor() {
        var before = Actors.as(property, () -> feed.feed(null, java.time.Instant.now()));
        var a = opening("Scanner", officeA, "12000.00", null);
        var after = Actors.as(property, () -> feed.feed(before.cursor(), java.time.Instant.now()));
        assertThat(after.entries()).anySatisfy(e -> {
            assertThat(e.propertyNo()).isEqualTo(a.propertyNo());
            assertThat(e.event()).isEqualTo("Registered");
            assertThat(e.officeCode()).isEqualTo("PA" + sfx);
        });
        assertThat(after.cursor()).isGreaterThan(before.cursor());
        assertThat(Actors.as(property, () -> feed.feed(after.cursor(), java.time.Instant.now())).entries()).isEmpty();
        assertThat(after.open()).allSatisfy(s -> assertThat(s.count()).isPositive());
        // a registration waiting for approval shows as open work
        Actors.as(property, () -> register.registerOpening(new RegisterService.OpeningInput(ppeClass, "Pending printer " + sfx, "M-2", "SP" + sfx,
                "unit", new BigDecimal("9000.00"), today.minusDays(3), null, null, "OPERATING", officeA, "Room 2", null, "Opening count")));
        assertThat(Actors.as(property, () -> feed.feed(after.cursor(), java.time.Instant.now())).open())
                .anySatisfy(s -> assertThat(s.kind()).isEqualTo("Registration"));
        assertThatThrownBy(() -> Actors.as(staff, () -> feed.feed(null, java.time.Instant.now()))).isInstanceOf(ph.gov.pcso.fas.shared.error.Errors.Forbidden.class);
    }

    /** TOR 22.4.5, 22.4.6: photos within the approved limits; a removed photo leaves the gallery but is kept. */
    @Test
    @Tag("TOR-22.4.6")
    void photosFollowTheApprovedLimitsAndRemovedOnesAreKept() {
        var a = opening("Projector", officeA, "30000.00", null);
        synchronized (FixedAssetsIT.class) {
            if (config.effective(Fa.IMAGES_KEY, today).isEmpty()) {
                var fx = new IdentityFixtures(ctx);
                var maker = user(fx, "Config Maker", "CONFIG_MAKER");
                var checker = user(fx, "Config Approver", "CONFIG_APPROVER");
                // invalid settings are refused when proposed
                assertThatThrownBy(() -> new ConfigTestSupport(ctx).approved(maker, checker, Fa.IMAGES_KEY, "{\"maxPerAsset\":0}", AccountingFixtures.EPOCH))
                        .isInstanceOf(ph.gov.pcso.fas.shared.error.Errors.RuleViolation.class);
                new ConfigTestSupport(ctx).approved(maker, checker, Fa.IMAGES_KEY, "{\"maxPerAsset\":2,\"maxMegabytes\":1,\"retainYears\":10}",
                        AccountingFixtures.EPOCH);
            }
        }
        var first = photo(a.id(), "front.png", "Front view");
        photo(a.id(), "label.PNG", null);
        var g = Actors.as(property, () -> images.gallery(a.id(), false));
        assertThat(g.images()).extracting(AssetImageService.ImageView::caption).containsExactly("Front view", null);
        assertThat(g.maxPerAsset()).isEqualTo(2);
        assertThat(g.settingsInForce()).isTrue();
        // the third is one too many, a PDF is no photo, and an oversized photo is refused before it is stored
        assertThatThrownBy(() -> photo(a.id(), "side.png", null)).hasFieldOrPropertyWithValue("code", "TOO_MANY_PHOTOS");
        assertThatThrownBy(() -> Actors.as(property, () -> {
            try {
                return images.upload(a.id(), "manual.pdf", 10, new java.io.ByteArrayInputStream(new byte[10]), null, null);
            } catch (java.io.IOException e) {
                throw new IllegalStateException(e);
            }
        })).hasFieldOrPropertyWithValue("code", "NOT_A_PHOTO");

        var removed = Actors.as(property, () -> images.remove(first.id(), "Blurred (test)"));
        assertThat(removed.removed()).isTrue();
        assertThat(removed.retainUntil()).isEqualTo(today.plusYears(10));
        assertThat(Actors.as(property, () -> images.gallery(a.id(), false)).images()).hasSize(1);
        assertThat(Actors.as(property, () -> images.gallery(a.id(), true)).images()).hasSize(2);
        // the file is still there
        assertThat(jdbc.sql("SELECT COUNT(*) FROM doc.attachment WHERE public_id = :f").param("f", first.fileId()).query(Long.class).single()).isEqualTo(1);
        photo(a.id(), "side.png", "Side view"); // room again
        assertThatThrownBy(() -> Actors.as(property, () -> images.remove(first.id(), "again"))).hasFieldOrPropertyWithValue("code", "ALREADY_REMOVED");
        assertThatThrownBy(() -> Actors.as(staff, () -> images.gallery(a.id(), false))).isInstanceOf(ph.gov.pcso.fas.shared.error.Errors.Forbidden.class);
    }

    @Test
    void anImpairmentPostsTheLossLowersLaterDepreciationAndIsClearedOnDisposal() {
        var a = opening("Generator", officeA, "60000.00", "11400.00");
        assertThat(a.bookValue()).isEqualByComparingTo("48600.00");

        // prepared by Accounting, not the property officer
        assertThatThrownBy(() -> Actors.as(property, () -> impairments.request(new ImpairmentService.Request(a.id(), today, new BigDecimal("30000.00"),
                "Appraisal"))))
                .isInstanceOf(Errors.Forbidden.class);
        assertThatThrownBy(() -> Actors.as(accountant, () -> impairments.request(new ImpairmentService.Request(a.id(), today, new BigDecimal("2000.00"),
                "Appraisal")))).isInstanceOf(Errors.RuleViolation.class).hasMessageContaining("residual");
        assertThatThrownBy(() -> Actors.as(accountant, () -> impairments.request(new ImpairmentService.Request(a.id(), today, new BigDecimal("50000.00"),
                "Appraisal")))).isInstanceOf(Errors.RuleViolation.class).hasMessageContaining("does not exceed");
        var imp = Actors.as(accountant, () -> impairments.request(new ImpairmentService.Request(a.id(), today, new BigDecimal("30000.00"),
                "Appraisal report AR-" + sfx + " after flood damage")));
        assertThat(imp.loss()).isEqualByComparingTo("18600.00");
        assertThat(imp.status()).isEqualTo("PENDING");
        assertThatThrownBy(() -> Actors.as(accountant, () -> impairments.request(new ImpairmentService.Request(a.id(), today, new BigDecimal("29000.00"),
                "Again")))).isInstanceOf(Errors.Conflict.class);

        wf.approve(Fa.IMPAIRMENT_WORKFLOW, imp.id(), chief);
        var after = Actors.as(property, () -> register.get(a.id()));
        assertThat(after.accumulatedImpairment()).isEqualByComparingTo("18600.00");
        assertThat(after.bookValue()).isEqualByComparingTo("30000.00");
        assertThat(gl(IMP_LOSS, officeA)).isEqualByComparingTo("18600.00");
        assertThat(gl(ACCUM_IMP, officeA)).isEqualByComparingTo("-18600.00");
        assertThat(Actors.as(property, () -> impairments.list("APPROVED"))).anySatisfy(i -> assertThat(i.id()).isEqualTo(imp.id()));

        // what is left above the residual value, 27,000, over the remaining 48 months
        var row = Actors.as(property, () -> depreciation.lapsing(ppeClass, null, null, null, null)).rows().stream()
                .filter(r -> r.propertyNo().equals(a.propertyNo())).findFirst().orElseThrow();
        assertThat(row.monthly()).isEqualByComparingTo("562.50");
        assertThat(row.remainingMonths()).isEqualTo(48);
        assertThat(row.bookValue()).isEqualByComparingTo("30000.00");
        assertThat(Actors.as(property, () -> reports.card(a.id())).lines()).anySatisfy(l -> assertThat(l.event()).isEqualTo("IMPAIRED"));

        // destroyed: the whole carrying amount is a loss, and the accumulated impairment is cleared
        var d = Actors.as(property, () -> disposals.create(new DisposalService.DisposalInput("DESTRUCTION", today, "Beyond economical repair",
                List.of(new DisposalService.LineInput(a.id(), BigDecimal.ZERO)))));
        Actors.as(property, () -> disposals.submit(d.id()));
        wf.approve(Fa.DISPOSAL_WORKFLOW, d.id(), propertyApprover);
        assertThat(gl(ACCUM_IMP, officeA)).isEqualByComparingTo("0.00");
        assertThat(gl(LOSS, officeA)).isEqualByComparingTo("30000.00");
        assertThat(gl(ppeAccount, officeA)).isEqualByComparingTo("-60000.00"); // the cost came in with the opening journal, not posted here
    }

    @Test
    @Tag("MP-10.3-04")
    void anImprovementAddsToCostAndLifeAndAReclassificationMovesTheBalancesToTheNewClass() {
        var controller = user(new IdentityFixtures(ctx), "Controller", "CONTROLLER");
        var acct = new AccountingFixtures(ctx);
        var source = acct.account(controller, "1W" + sfx, "ASSET", null, true, false, null);   // construction in progress (test)
        acct.rule(chief, controller, "FA", "IMPROVEMENT_SOURCE", null, ppeClass, source);
        var a = opening("Air-conditioning unit", officeA, "60000.00", "11400.00");

        // a betterment of 6,000 that extends the life by 12 months, prepared by the property officer
        assertThatThrownBy(() -> Actors.as(property, () -> adjustments.improve(new AdjustmentService.ImprovementInput(a.id(), today, new BigDecimal("0"), 0,
                "x", null)))).isInstanceOf(Errors.RuleViolation.class);
        assertThatThrownBy(() -> Actors.as(staff, () -> adjustments.improve(new AdjustmentService.ImprovementInput(a.id(), today, new BigDecimal("6000.00"), 12,
                "x", null)))).isInstanceOf(Errors.Forbidden.class);
        var imp = Actors.as(property, () -> adjustments.improve(new AdjustmentService.ImprovementInput(a.id(), today, new BigDecimal("6000.00"), 12,
                "Compressor upgrade adding cooling capacity", "DV-TEST-" + sfx)));
        assertThat(imp.status()).isEqualTo("PENDING");
        assertThatThrownBy(() -> Actors.as(property, () -> adjustments.reclassify(new AdjustmentService.ReclassificationInput(a.id(), today, ppeClass, "x"))))
                .isInstanceOf(Errors.Conflict.class);   // one waiting at a time
        assertThatThrownBy(() -> wf.approve(AdjustmentService.WORKFLOW, imp.id(), propertyApprover)).isInstanceOf(ph.gov.pcso.fas.shared.error.DomainException.class);
        wf.approve(AdjustmentService.WORKFLOW, imp.id(), chief);
        var improved = Actors.as(property, () -> register.get(a.id()));
        assertThat(improved.acquisitionCost()).isEqualByComparingTo("66000.00");
        assertThat(gl(ppeAccount, officeA)).isEqualByComparingTo("6000.00");
        assertThat(gl(source, officeA)).isEqualByComparingTo("-6000.00");
        // what is left above the residual value, 66,000 − 3,000 − 11,400 = 51,600, over the remaining 72 − 12 = 60 months
        var row = Actors.as(property, () -> depreciation.lapsing(ppeClass, null, null, null, null)).rows().stream()
                .filter(r -> r.propertyNo().equals(a.propertyNo())).findFirst().orElseThrow();
        assertThat(row.monthly()).isEqualByComparingTo("860.00");
        assertThat(row.remainingMonths()).isEqualTo(60);

        // reclassified to another PPE class: the cost moves to that class's asset account
        var ict = "ICT" + sfx;
        var ictAccount = acct.account(controller, "1I" + sfx, "ASSET", null, true, false, null);
        acct.rule(chief, controller, "FA", "ASSET", null, ict, ictAccount);
        var c = Actors.as(property, () -> register.requestClass(new RegisterService.ClassInput(ict, "ICT equipment (test)", "PPE", 60, new BigDecimal("5"))));
        wf.approve(Fa.CLASS_WORKFLOW, c.id(), chief);
        assertThatThrownBy(() -> Actors.as(property, () -> adjustments.reclassify(new AdjustmentService.ReclassificationInput(a.id(), today, ppeClass, "x"))))
                .isInstanceOf(Errors.RuleViolation.class).hasMessageContaining("already");
        assertThatThrownBy(() -> Actors.as(property, () -> adjustments.reclassify(new AdjustmentService.ReclassificationInput(a.id(), today, semiClass, "x"))))
                .isInstanceOf(Errors.RuleViolation.class);
        var re = Actors.as(property, () -> adjustments.reclassify(new AdjustmentService.ReclassificationInput(a.id(), today, ict, "Used as network equipment per memo "
                + sfx)));
        wf.approve(AdjustmentService.WORKFLOW, re.id(), chief);
        assertThat(gl(ictAccount, officeA)).isEqualByComparingTo("66000.00");
        assertThat(gl(ppeAccount, officeA)).isEqualByComparingTo("-60000.00"); // the 60,000 opening cost was never posted here
        assertThat(Actors.as(property, () -> register.get(a.id())).classCode()).isEqualTo(ict);
        assertThat(Actors.as(property, () -> adjustments.list(a.id()))).extracting(AdjustmentService.AdjustmentView::status).containsExactly("APPROVED", "APPROVED");
        assertThat(Actors.as(property, () -> reports.card(a.id())).lines()).extracting(l -> l.event()).contains("IMPROVED", "RECLASSIFIED");
    }

    @Test
    void tagsCarryTheChosenFieldsAndAReplacedTagStillFindsTheItem() throws Exception {
        var a = opening("Projector", officeA, "30000.00", null);
        var first = Actors.as(property, () -> tags.issue(a.id(), null));
        assertThat(first.tagCode()).isEqualTo(a.propertyNo() + "-T1");
        // the QR code decodes to the tag number and the fields PCSO listed
        var text = decode(first.qr());
        assertThat(text).startsWith("PCSO-FAS TAG:" + first.tagCode()).contains("DESCRIPTION:Projector " + sfx).contains("OFFICE:PA" + sfx);
        assertThat(first.fields()).containsKeys("PROPERTY_NO", "DESCRIPTION", "OFFICE");

        assertThatThrownBy(() -> Actors.as(property, () -> tags.issue(a.id(), " "))).isInstanceOf(Errors.RuleViolation.class);
        var second = Actors.as(property, () -> tags.issue(a.id(), "Label damaged"));
        assertThat(second.tagCode()).isEqualTo(a.propertyNo() + "-T2");
        assertThat(Actors.as(property, () -> tags.history(a.id()))).extracting(TagService.TagView::status).containsExactly("SUPERSEDED", "ACTIVE");

        var old = Actors.as(property, () -> tags.scan(first.tagCode()));
        assertThat(old.current()).isFalse();
        assertThat(old.currentTag()).isEqualTo(second.tagCode());
        assertThat(old.asset().propertyNo()).isEqualTo(a.propertyNo());
        assertThat(Actors.as(property, () -> tags.scan("*" + second.tagCode().toLowerCase() + "*\n")).current()).isTrue(); // Code 39 start/stop and Enter
        assertThat(Actors.as(property, () -> tags.scan(a.propertyNo())).asset().id()).isEqualTo(a.id());
        assertThatThrownBy(() -> Actors.as(property, () -> tags.scan("NO-SUCH-TAG-" + sfx))).isInstanceOf(Errors.NotFound.class);
        assertThat(Actors.as(property, () -> tags.labels(List.of(a.id())))).singleElement().satisfies(l -> assertThat(l.tagCode()).isEqualTo(second.tagCode()));
        assertThat(Actors.as(property, () -> reports.card(a.id())).lines()).filteredOn(l -> l.event().equals("TAGGED")).hasSize(2);
    }

    private static String decode(List<String> rows) throws Exception {
        var m = new BitMatrix(rows.getFirst().length(), rows.size());
        for (int y = 0; y < rows.size(); y++) {
            for (int x = 0; x < rows.get(y).length(); x++) {
                if (rows.get(y).charAt(x) == '1') {
                    m.set(x, y);
                }
            }
        }
        return new Decoder().decode(m).getText();
    }

    @Test
    void aPhysicalCountListsMissingItemsAndItemsFromOtherOffices() {
        var one = opening("Desk computer", officeA, "40000.00", null);
        var two = opening("Desk computer", officeA, "41000.00", null);
        var three = opening("Desk computer", officeA, "42000.00", null);
        var visitor = opening("Laptop", officeB, "50000.00", null);
        var tag = Actors.as(property, () -> tags.issue(one.id(), null));

        var count = Actors.as(property, () -> counts.open(new PropertyCountService.OpenInput("PPE", "OPERATING", officeA, today, "Inventory committee (test)")));
        assertThat(count.report()).isEqualTo("RPCPPE");
        assertThat(count.expected()).isEqualTo(3);
        assertThat(count.docNo()).startsWith("CNT-OPERATING-");
        assertThatThrownBy(() -> Actors.as(property, () -> counts.open(new PropertyCountService.OpenInput("PPE", "OPERATING", officeA, today, null))))
                .isInstanceOf(Errors.Conflict.class);

        Actors.as(property, () -> counts.scan(count.id(), new PropertyCountService.ScanInput(tag.tagCode(), "Good", "Room 1", null)));
        Actors.as(property, () -> counts.scan(count.id(), new PropertyCountService.ScanInput(tag.tagCode(), "Good", "Room 1", null))); // scanned twice
        Actors.as(property, () -> counts.scan(count.id(), new PropertyCountService.ScanInput(two.propertyNo(), "Fair", "Room 2", "Tag missing")));
        Actors.as(property, () -> counts.scan(count.id(), new PropertyCountService.ScanInput(visitor.propertyNo(), "Good", "Room 2", null)));
        var scanned = Actors.as(property, () -> counts.scan(count.id(), new PropertyCountService.ScanInput("OLD-TAG-" + sfx, null, "Store room", "Old sticker")));
        assertThat(scanned.found()).isEqualTo(2);
        assertThat(scanned.foundElsewhere()).isEqualTo(1);
        assertThat(scanned.unknownTags()).isEqualTo(1);

        var submitted = Actors.as(property, () -> counts.submit(count.id()));
        assertThat(submitted.missing()).isEqualTo(1);
        assertThat(submitted.missingValue()).isEqualByComparingTo("42000.00");
        assertThat(submitted.rows()).filteredOn(r -> r.result().equals("MISSING")).singleElement()
                .satisfies(r -> {
                    assertThat(r.propertyNo()).isEqualTo(three.propertyNo());
                    assertThat(r.perCard()).isEqualTo(1);
                    assertThat(r.perCount()).isZero();
                    assertThat(r.shortageValue()).isEqualByComparingTo("42000.00");
                });
        assertThat(submitted.rows()).filteredOn(r -> r.result().equals("FOUND_ELSEWHERE")).singleElement()
                .satisfies(r -> assertThat(r.perCard()).isZero());
        assertThatThrownBy(() -> Actors.as(property, () -> counts.scan(count.id(), new PropertyCountService.ScanInput(three.propertyNo(), null, null, null))))
                .isInstanceOf(Errors.Conflict.class); // the result is frozen once submitted

        wf.approve(Fa.COUNT_WORKFLOW, count.id(), propertyApprover);
        assertThat(Actors.as(property, () -> counts.get(count.id())).status()).isEqualTo("APPROVED");
        assertThat(Actors.as(property, () -> reports.card(one.id())).lines()).anySatisfy(l -> assertThat(l.event()).isEqualTo("COUNTED"));
        assertThat(Actors.as(property, () -> reports.card(three.id())).lines()).noneSatisfy(l -> assertThat(l.event()).isEqualTo("COUNTED"));
    }

    @Test
    void repairsMoveTheItemInAndOutOfServiceAndAreReported() {
        var a = opening("Air conditioner", officeA, "35000.00", null);
        var r = Actors.as(property, () -> repairs.send(new RepairService.SendInput(a.id(), today, "Cool Repairs Co. (test)", null, "Not cooling",
                "JO-" + sfx, new BigDecimal("2000.00"))));
        assertThat(Actors.as(property, () -> register.get(a.id())).status()).isEqualTo("FOR_REPAIR");
        assertThatThrownBy(() -> Actors.as(property, () -> repairs.send(new RepairService.SendInput(a.id(), today, "Other", null, "Again", null, null))))
                .isInstanceOf(Errors.Conflict.class);
        Actors.as(property, () -> repairs.close(r.id(), new RepairService.ReturnInput(today, "REPAIRED", new BigDecimal("1500.00"), "Compressor replaced")));
        assertThat(Actors.as(property, () -> register.get(a.id())).status()).isEqualTo("IN_STORAGE");

        var again = Actors.as(property, () -> repairs.send(new RepairService.SendInput(a.id(), today, "Cool Repairs Co. (test)", null, "Leaking", null, null)));
        assertThatThrownBy(() -> Actors.as(property, () -> repairs.close(again.id(), new RepairService.ReturnInput(today, "BEYOND_REPAIR", null, " "))))
                .isInstanceOf(Errors.RuleViolation.class);
        Actors.as(property, () -> repairs.close(again.id(), new RepairService.ReturnInput(today, "BEYOND_REPAIR", BigDecimal.ZERO, "Coil corroded")));
        assertThat(Actors.as(property, () -> register.get(a.id())).status()).isEqualTo("UNSERVICEABLE");

        var report = Actors.as(property, () -> repairs.report(today, today));
        assertThat(report.rows()).filteredOn(v -> v.assetId().equals(a.id())).hasSize(2)
                .extracting(RepairService.RepairView::outcome).containsExactly("REPAIRED", "BEYOND_REPAIR");
        assertThat(Actors.as(property, () -> repairs.forAsset(a.id()))).hasSize(2);
    }

    @Test
    void inactivePropertyAndTheEmployeesOwnAccountability() {
        var idle = opening("Filing cabinet", officeA, "20000.00", null);
        var used = opening("Scanner", officeA, "25000.00", null);
        var par = Actors.as(property, () -> accountability.create(new AccountabilityService.AccInput(empStaff, today, null, List.of(used.id()))));
        Actors.as(property, () -> accountability.issue(par.id()));

        var inactive = Actors.as(property, () -> reports.inactive(today));
        assertThat(inactive).anySatisfy(r -> {
            assertThat(r.asset().id()).isEqualTo(idle.id());
            assertThat(r.lastMovement()).isEqualTo(today.minusMonths(13).withDayOfMonth(5));
        });
        assertThat(inactive).noneSatisfy(r -> assertThat(r.asset().id()).isEqualTo(used.id())); // issued today

        // the staff member has no property permission but sees what they hold
        assertThatThrownBy(() -> Actors.as(staff, () -> reports.employee(empStaff, null))).isInstanceOf(Errors.Forbidden.class);
        var mine = Actors.as(staff, () -> reports.mine(null));
        assertThat(mine.held()).singleElement().satisfies(i -> assertThat(i.propertyNo()).isEqualTo(used.propertyNo()));
        assertThat(mine.heldCost()).isEqualByComparingTo("25000.00");
        assertThatThrownBy(() -> Actors.as(accountant, () -> reports.mine(null))).isInstanceOf(Errors.RuleViolation.class)
                .hasFieldOrPropertyWithValue("code", "NO_EMPLOYEE_RECORD"); // no employee record linked

        // the employee master finds a sign-in only by its exact name
        var upn = jdbc.sql("SELECT upn FROM iam.fas_user WHERE id = :id").param("id", staff).query(String.class).single();
        var advances = new ArTestSupport(ctx);
        assertThat(advances.signIn(arAcct, upn.toUpperCase())).isEqualTo("Staff Member " + sfx);
        assertThatThrownBy(() -> advances.signIn(arAcct, upn.substring(0, 3))).isInstanceOf(Errors.NotFound.class);
        assertThatThrownBy(() -> advances.signIn(property, upn)).isInstanceOf(Errors.Forbidden.class);

        // one sign-in belongs to one employee
        assertThatThrownBy(() -> new ArTestSupport(ctx).employee(arAcct, "PX" + sfx, "Someone Else", officeA, null, new IdentityFixtures(ctx).publicId(staff)))
                .isInstanceOf(Errors.Conflict.class);
    }

    /** TOR 22.9.1(5), (6), (8), (12), (16), (19), (22)-(26): the GAM forms over the register. */
    @Test
    @Tag("TOR-22.9.1")
    void theGamFormsReportLossesUnserviceablePropertyDisposalsIssuesReturnsAndLeases() {
        // RLSDDP: a printer reported stolen
        var printer = opening("Printer", officeA, "30000.00", null);
        Actors.as(property, () -> register.changeStatus(printer.id(), "STOLEN", "Taken from Room 1; police report PR-" + sfx));
        var losses = Actors.as(property, () -> forms.losses("PPE", today, today));
        assertThat(losses.title()).startsWith("RLSDDP");
        assertThat(losses.rows()).filteredOn(r -> r.propertyNo().equals(printer.propertyNo())).singleElement().satisfies(r -> {
            assertThat(r.status()).isEqualTo("STOLEN");
            assertThat(r.carryingAmount()).isEqualByComparingTo("30000.00");
            assertThat(r.circumstances()).contains("police report");
        });
        assertThat(Actors.as(property, () -> forms.losses("SEMI_EXPENDABLE", today, today)).rows())
                .noneSatisfy(r -> assertThat(r.propertyNo()).isEqualTo(printer.propertyNo()));

        // IIRUP and WMR: a copier found unserviceable, then destroyed
        var copier = opening("Copier", officeA, "40000.00", "11400.00");
        Actors.as(property, () -> register.changeStatus(copier.id(), "UNSERVICEABLE", "Drum and fuser worn out"));
        var iirup = Actors.as(property, () -> forms.unserviceable("PPE", today));
        assertThat(iirup.rows()).filteredOn(r -> r.propertyNo().equals(copier.propertyNo())).singleElement().satisfies(r -> {
            assertThat(r.carryingAmount()).isEqualByComparingTo("28600.00");
            assertThat(r.remarks()).isEqualTo("Drum and fuser worn out");
            assertThat(r.disposalNo()).isNull();
        });
        var d = Actors.as(property, () -> disposals.create(new DisposalService.DisposalInput("PUBLIC_AUCTION", today, "Unserviceable copier",
                List.of(new DisposalService.LineInput(copier.id(), new BigDecimal("2500.00"))))));
        Actors.as(property, () -> disposals.submit(d.id()));
        wf.approve(Fa.DISPOSAL_WORKFLOW, d.id(), propertyApprover);
        assertThat(Actors.as(property, () -> forms.unserviceable("PPE", today)).rows()).filteredOn(r -> r.propertyNo().equals(copier.propertyNo()))
                .singleElement().satisfies(r -> {
                    assertThat(r.disposalMode()).isEqualTo("PUBLIC_AUCTION");
                    assertThat(r.disposalStatus()).isEqualTo("APPROVED");
                    assertThat(r.proceeds()).isEqualByComparingTo("2500.00");
                });
        var wmr = Actors.as(property, () -> forms.wasteMaterials(today, today));
        assertThat(wmr.rows()).filteredOn(r -> r.propertyNo().equals(copier.propertyNo())).singleElement()
                .satisfies(r -> assertThat(r.proceeds()).isEqualByComparingTo("2500.00"));

        // RSPI, RRSP and SPLC: a semi-expendable chair issued on an ICS and returned
        var c = Actors.as(property, () -> register.requestClass(new RegisterService.ClassInput(semiClass, "Chairs (test)", "SEMI_EXPENDABLE", 60, null)));
        wf.approve(Fa.CLASS_WORKFLOW, c.id(), chief);
        var chair = Actors.as(property, () -> register.registerOpening(new RegisterService.OpeningInput(semiClass, "Office chair " + sfx, null, null, "piece",
                new BigDecimal("4500.00"), today.minusDays(3), null, null, "OPERATING", officeA, "Store room", null, "Opening count")));
        wf.approve(Fa.REGISTER_WORKFLOW, chair.id(), propertyApprover);
        var ics = Actors.as(property, () -> accountability.create(new AccountabilityService.AccInput(empStaff, today, null, List.of(chair.id()))));
        Actors.as(property, () -> accountability.issue(ics.id()));
        var rspi = Actors.as(property, () -> forms.semiExpendableIssued(today, today));
        var chairNo = Actors.as(property, () -> register.get(chair.id())).propertyNo();
        assertThat(rspi.rows()).filteredOn(r -> r.propertyNo().equals(chairNo)).singleElement().satisfies(r -> {
            assertThat(r.custodian()).isEqualTo("Staff Member " + sfx);
            assertThat(r.amount()).isEqualByComparingTo("4500.00");
        });
        var ret = Actors.as(property, () -> transfers.create(new TransferService.TransferInput("RETURN", empStaff, null, null, today, "No longer needed",
                List.of(new TransferService.LineInput(chair.id(), "Serviceable")))));
        Actors.as(property, () -> transfers.submit(ret.id()));
        wf.approve(Fa.TRANSFER_WORKFLOW, ret.id(), propertyApprover);
        var rrsp = Actors.as(property, () -> forms.returned("SEMI_EXPENDABLE", today, today));
        assertThat(rrsp.title()).startsWith("RRSP");
        assertThat(rrsp.rows()).filteredOn(r -> r.propertyNo().equals(chairNo)).singleElement()
                .satisfies(r -> assertThat(r.returnedBy()).isEqualTo("Staff Member " + sfx));
        var splc = Actors.as(property, () -> forms.ledgerCard(semiClass, today.minusDays(30), today));
        assertThat(splc.lines()).extracting(PropertyForms.LedgerLine::balanceQty).containsExactly(1, 0, 1);
        assertThat(splc.closingAmount()).isEqualByComparingTo("4500.00");
        assertThatThrownBy(() -> Actors.as(property, () -> forms.ledgerCard(ppeClass, null, null))).isInstanceOf(Errors.RuleViolation.class);

        // the lease register: a canteen space leased out, ending within 90 days
        var lease = Actors.as(property, () -> forms.createLease(new PropertyForms.LeaseInput("LESSOR", "Canteen space, ground floor", "Head office",
                new BigDecimal("40"), null, "Synthetic Caterer " + sfx, "LC-" + sfx, today.minusMonths(11), today.plusDays(30), new BigDecimal("15000.00"),
                new BigDecimal("45000.00"), null, "OPERATING", officeA, null)));
        assertThat(lease.annualRental()).isEqualByComparingTo("180000.00");
        assertThat(lease.expiringSoon()).isTrue();
        assertThatThrownBy(() -> Actors.as(property, () -> forms.createLease(new PropertyForms.LeaseInput("LESSOR", "x", "y", null, null, "z", "LC-" + sfx,
                today, today, BigDecimal.ONE, null, null, "OPERATING", officeA, null)))).isInstanceOf(Errors.Conflict.class);
        assertThat(Actors.as(accountant, () -> forms.leases(today)).asLessor()).extracting(PropertyForms.LeaseRow::contractNo).contains("LC-" + sfx);
        assertThatThrownBy(() -> Actors.as(accountant, () -> forms.createLease(null))).isInstanceOf(Errors.Forbidden.class);
        Actors.as(property, () -> forms.terminateLease(lease.id(), today, "Caterer closed"));
        assertThat(Actors.as(property, () -> forms.leases(today.plusDays(1))).asLessor()).extracting(PropertyForms.LeaseRow::contractNo)
                .doesNotContain("LC-" + sfx);
        assertThatThrownBy(() -> Actors.as(staff, () -> forms.wasteMaterials(null, null))).isInstanceOf(Errors.Forbidden.class);
    }

    @Test
    void theNewWorkflowsAndSettingAreRegistered() {
        for (var t : List.of(Fa.COUNT_WORKFLOW, Fa.IMPAIRMENT_WORKFLOW)) {
            assertThat(jdbc.sql("SELECT COUNT(*) FROM wf.workflow_definition WHERE document_type = :t").param("t", t).query(Long.class).single()).isEqualTo(1);
        }
        assertThat(jdbc.sql("SELECT COUNT(*) FROM cfg.config_key WHERE config_key = :k").param("k", Fa.TAG_FIELDS_KEY).query(Long.class).single()).isEqualTo(1);
        var v = new FaConfigValidator(new com.fasterxml.jackson.databind.ObjectMapper());
        assertThat(v.validate(Fa.TAG_FIELDS_KEY, "[\"PROPERTY_NO\",\"SERIAL_NO\"]")).isEmpty();
        assertThat(v.validate(Fa.TAG_FIELDS_KEY, "[\"COLOUR\"]")).hasSize(1);
        assertThat(v.validate(Fa.TAG_FIELDS_KEY, "[\"MODEL\",\"MODEL\"]")).hasSize(1);
        assertThat(config.effective(Fa.TAG_FIELDS_KEY, today)).isPresent();
    }
}
