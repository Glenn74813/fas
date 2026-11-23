package ph.gov.pcso.fas.workflow.internal;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;

/**
 * Decides which steps of a definition version apply to a document (amount- and fund-based routing, MP §15).
 * Pure: thresholds are data from the approved version, never constants (MP §2.1, CL-016).
 */
final class RoutePlanner {

    private RoutePlanner() {
    }

    /** The parts of a step that routing needs. */
    record StepRule(int stepNo, BigDecimal minAmount, String fundCode) {
    }

    /**
     * A step applies when the document's amount reaches the step's minimum (a step without a minimum always applies)
     * and the step has no fund filter or names the document's fund. A step with a minimum never applies to a
     * document without an amount: unknown is not "large enough".
     */
    static List<Integer> plan(List<StepRule> steps, BigDecimal amount, String fundCode) {
        return steps.stream()
                .filter(s -> s.minAmount() == null || (amount != null && amount.compareTo(s.minAmount()) >= 0))
                .filter(s -> s.fundCode() == null || s.fundCode().equals(fundCode))
                .sorted(Comparator.comparingInt(StepRule::stepNo))
                .map(StepRule::stepNo)
                .toList();
    }
}
