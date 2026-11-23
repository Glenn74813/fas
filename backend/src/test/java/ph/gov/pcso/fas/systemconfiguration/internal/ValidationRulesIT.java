package ph.gov.pcso.fas.systemconfiguration.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.systemconfiguration.DataValidation;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * User-defined validation rules on SQL Server (TOR 1.12): proposed, approved by another person, effective-dated and
 * versioned like any setting, then applied to the records of their date. Rules take effect in 2190 only and are
 * ended in 2191, so other tests' records are never judged by them. All data is synthetic.
 */
@Tag("TOR-1.12")
class ValidationRulesIT extends SqlServerIntegrationTest {

    static final LocalDate FROM = LocalDate.of(2190, 1, 1);
    static final LocalDate NEXT = LocalDate.of(2191, 1, 1);

    @Autowired
    ApplicationContext ctx;
    @Autowired
    ValidationRuleService service;
    @Autowired
    DataValidation validation;

    long maker, approver, outsider;

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        maker = fx.user("Config Maker");
        approver = fx.user("Config Approver");
        outsider = fx.user("No Configuration");
        fx.activeGrant(maker, "CONFIG_MAKER");
        fx.activeGrant(approver, "CONFIG_APPROVER");
    }

    static ValidationRules.Rule rule(String id, String name, String field, String check, String number, String text,
            ValidationRules.Condition when, String message) {
        return new ValidationRules.Rule(id, name, field, check, number == null ? null : new BigDecimal(number), text, null, when, message);
    }

    static Map<String, Object> map(Object... kv) {
        var m = new HashMap<String, Object>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    private List<String> messages(String target, LocalDate date, DataValidation.Subject s) {
        return validation.check(target, date, s).stream().map(DomainException.Violation::message).toList();
    }

    private void approveLatestPending(String target) {
        var pending = Actors.as(maker, () -> service.rules(target)).versions().stream()
                .filter(v -> v.status().equals("PENDING_APPROVAL")).findFirst().orElseThrow();
        new WorkflowFixtures(ctx).approve(ConfigService.WORKFLOW, pending.id(), approver);
    }

    @Test
    void supplierRulesApplyOnlyOnceApprovedByAnotherPersonAndFromTheirDate() {
        var noTin = DataValidation.Subject.of(map("name", "Synthetic Trading", "email", "not-an-email"));
        var r = Actors.as(maker, () -> service.propose("SUPPLIER", List.of(
                rule(null, "TIN on file", "tin", "REQUIRED", null, null, null, "Every supplier needs a TIN on file"),
                rule(null, "Email format", "email", "PATTERN", null, "[^@\\s]+@[^@\\s]+\\.[^@\\s]+", null, null)), FROM, "Accreditation memo (synthetic)"));
        assertThat(r.versions()).singleElement().satisfies(v -> {
            assertThat(v.status()).isEqualTo("PENDING_APPROVAL");
            assertThat(v.rules()).extracting(ValidationRules.Rule::id).containsExactly("R1", "R2");
            assertThat(v.proposedBy()).isEqualTo("Config Maker");
        });
        assertThat(r.target().pending()).isTrue();
        assertThat(messages("SUPPLIER", FROM.plusMonths(5), noTin)).isEmpty(); // pending rules are not applied

        var pendingId = r.versions().get(0).id();
        new IdentityFixtures(ctx).activeGrant(maker, "CONFIG_APPROVER");
        assertThatThrownBy(() -> new WorkflowFixtures(ctx).approve(ConfigService.WORKFLOW, pendingId, maker))
                .isInstanceOf(Errors.SodViolation.class);
        new WorkflowFixtures(ctx).approve(ConfigService.WORKFLOW, pendingId, approver);

        assertThat(messages("SUPPLIER", FROM.plusMonths(5), noTin))
                .containsExactly("Every supplier needs a TIN on file", "Email is not in the required format");
        assertThat(messages("SUPPLIER", FROM.minusDays(1), noTin)).isEmpty();
        assertThat(validation.check("SUPPLIER", FROM, noTin)).extracting(DomainException.Violation::field).containsExactly("tin", "email");

        // The next version keeps R2, drops R1 and adds a rule, which is numbered after the identifiers used before.
        Actors.as(maker, () -> service.propose("SUPPLIER", List.of(
                rule("R2", "Email format", "email", "PATTERN", null, "[^@\\s]+@[^@\\s]+\\.[^@\\s]+", null, null),
                rule(null, "Short names", "name", "MAX_LENGTH", "10", null, null, null)), NEXT, "Revised memo (synthetic)"));
        approveLatestPending("SUPPLIER");
        var history = Actors.as(maker, () -> service.rules("SUPPLIER")).versions();
        assertThat(history).hasSize(2);
        assertThat(history.get(0).rules()).extracting(ValidationRules.Rule::id).containsExactly("R2", "R3");
        assertThat(history.get(1).effectiveTo()).isEqualTo(NEXT.minusDays(1));
        assertThat(messages("SUPPLIER", FROM.plusMonths(5), noTin)).hasSize(2); // a record of 2190 keeps the 2190 rules
        assertThat(messages("SUPPLIER", NEXT, noTin)).containsExactly("Email is not in the required format", "Registered name allows at most 10 characters");
    }

    @Test
    void voucherLineRulesWithAConditionAndTheirEnd() {
        var key = ValidationRuleValidator.key("AP_VOUCHER");
        var support = new ConfigTestSupport(ctx);
        support.validationRules(maker, approver, "AP_VOUCHER", """
                {"rules":[{"id":"R1","name":"Supplies cap","field":"amount","check":"MAX","number":50000,
                  "when":{"field":"accountCode","op":"IS","values":["5020301000"]},"message":"Supplies over ₱50,000 go through procurement"},
                  {"id":"R2","name":"Particulars","field":"particulars","check":"MIN_LENGTH","number":15}]}""", FROM);
        support.validationRules(maker, approver, "AP_VOUCHER", "{\"rules\":[]}", NEXT);
        var dv = new DataValidation.Subject(map("particulars", "Supplies", "fund", "OPERATING"), List.of(
                map("accountCode", "5020301000", "amount", new BigDecimal("60000.00")),
                map("accountCode", "5029999000", "amount", new BigDecimal("60000.00"))));
        assertThat(validation.check("AP_VOUCHER", LocalDate.of(2190, 7, 1), dv)).extracting(v -> v.field() + "|" + v.message()).containsExactly(
                "lines[0].amount|Line 1: Supplies over ₱50,000 go through procurement",
                "particulars|Particulars needs at least 15 characters");
        assertThat(validation.check("AP_VOUCHER", NEXT, dv)).isEmpty();
        assertThat(validation.check("AP_VOUCHER", LocalDate.of(2194, 3, 1), dv)).isEmpty();
        assertThat(Actors.as(maker, () -> service.rules("AP_VOUCHER")).versions()).hasSize(2);
        assertThat(ctx.getBean(ConfigService.class).hasKey(key)).isTrue();
    }

    @Test
    void targetsTrialsAndRefusals() {
        var targets = Actors.as(maker, () -> service.targets());
        assertThat(targets).extracting(ValidationRuleService.TargetView::code).contains("JOURNAL", "AP_VOUCHER", "SUPPLIER");
        assertThat(targets).filteredOn(t -> t.code().equals("JOURNAL")).singleElement()
                .satisfies(t -> assertThat(t.fields()).anyMatch(f -> f.key().equals("accountCode") && f.line()));

        var trial = Actors.as(maker, () -> service.trial("JOURNAL", List.of(rule(null, "Long descriptions", "description", "MIN_LENGTH", "12", null, null, null)),
                DataValidation.Subject.of(map("description", "Too short"))));
        assertThat(trial).extracting(DomainException.Violation::message).containsExactly("Description needs at least 12 characters");

        assertThatThrownBy(() -> Actors.as(maker, () -> service.propose("JOURNAL", List.of(rule(null, "x", "description", "MAX", "5", null, null, null)),
                FROM, "bad"))).isInstanceOf(Errors.RuleViolation.class)
                .satisfies(e -> assertThat(((Errors.RuleViolation) e).violations()).extracting(DomainException.Violation::message)
                        .containsExactly("Rule 1: At most does not apply to Description"));
        assertThatThrownBy(() -> Actors.as(maker, () -> service.rules("NOPE"))).isInstanceOf(Errors.NotFound.class);
        assertThatThrownBy(() -> Actors.as(outsider, () -> service.targets())).isInstanceOf(Errors.Forbidden.class);
        // The same check guards the general configuration page
        assertThatThrownBy(() -> new ConfigTestSupport(ctx).validationRules(maker, approver, "JOURNAL", "{\"rules\":[{\"id\":\"R1\",\"name\":\"x\",\"field\":\"nope\",\"check\":\"REQUIRED\"}]}", FROM))
                .isInstanceOf(Errors.RuleViolation.class);
    }
}
