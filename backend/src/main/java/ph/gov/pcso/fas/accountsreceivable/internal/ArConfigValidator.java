package ph.gov.pcso.fas.accountsreceivable.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.organization.OrgDirectory;
import ph.gov.pcso.fas.systemconfiguration.AccountCodes;
import ph.gov.pcso.fas.systemconfiguration.ConfigValueValidator;

/** Checks the AR settings when proposed and again at approval. Kept apart from {@link ArSettings}, which reads them. */
@Component
class ArConfigValidator implements ConfigValueValidator {

    private final ObjectMapper mapper;
    private final OrgDirectory org;
    private final ObjectProvider<AccountCodes> accountCodes;

    ArConfigValidator(ObjectMapper mapper, OrgDirectory org, ObjectProvider<AccountCodes> accountCodes) {
        this.mapper = mapper;
        this.org = org;
        this.accountCodes = accountCodes;
    }

    @Override
    public boolean supports(String key) {
        return ArSettings.REMITTANCE_RULE.equals(key) || ArSettings.WRITE_OFF_THRESHOLD.equals(key) || ArSettings.PENALTY_RULES.equals(key)
                || ArSettings.LETTER_TEMPLATES.equals(key) || ArSettings.WRITE_OFF_POLICY.equals(key);
    }

    @Override
    public List<String> validate(String key, String value) {
        var problems = new ArrayList<String>();
        if (ArSettings.WRITE_OFF_THRESHOLD.equals(key)) {
            try {
                if (new BigDecimal(value.trim()).signum() <= 0) {
                    problems.add("The write-off threshold must be a positive amount");
                }
            } catch (NumberFormatException e) {
                problems.add("The write-off threshold must be an amount");
            }
            return problems;
        }
        if (ArSettings.PENALTY_RULES.equals(key)) {
            PenaltyRules.parse(value, mapper, problems).stream().filter(r -> r.fund() != null && !r.fund().isBlank() && !org.fundIsActive(r.fund()))
                    .forEach(r -> problems.add(r.code() + ": " + r.fund() + " is not an active fund"));
            return problems;
        }
        if (ArSettings.WRITE_OFF_POLICY.equals(key)) {
            var policy = WriteOffPolicy.parse(value, mapper, problems);
            var codes = accountCodes.getIfAvailable();
            if (policy != null && codes != null) {
                WriteOffPolicy.accounts(policy).forEach(c -> codes.problem(c, false, java.time.LocalDate.now(java.time.ZoneId.of("Asia/Manila")))
                        .ifPresent(p -> problems.add("Receivable account " + c + ": " + p)));
            }
            return problems;
        }
        if (ArSettings.LETTER_TEMPLATES.equals(key)) {
            LetterTemplates.parse(value, mapper, problems);
            return problems;
        }
        var rule = RemittanceSplit.parse(value, mapper, problems);
        if (rule != null) {
            if (rule.excessFund() != null && !org.fundIsActive(rule.excessFund())) {
                problems.add("excessFund " + rule.excessFund() + " is not an active fund");
            }
            rule.fundPriority().stream().filter(f -> !org.fundIsActive(f)).forEach(f -> problems.add("fundPriority: " + f + " is not an active fund"));
        }
        return problems;
    }
}
