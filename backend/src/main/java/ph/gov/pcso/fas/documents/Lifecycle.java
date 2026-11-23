package ph.gov.pcso.fas.documents;

import java.util.List;
import java.util.Locale;

/**
 * The shared document lifecycle (MP 5.2): every module's own statuses map onto these stages, so documents read the
 * same everywhere and history can be shown in one vocabulary. The usual path is Draft → Validated → Submitted →
 * Pending approval → Approved → Posted; the other stages end or divert it.
 */
public final class Lifecycle {

    public enum Stage {
        DRAFT("Draft"), VALIDATED("Validated"), SUBMITTED("Submitted"), PENDING_APPROVAL("Pending approval"), APPROVED("Approved"),
        POSTED("Posted"), REJECTED("Rejected"), RETURNED("Returned for correction"), CANCELLED("Cancelled"), REVERSED("Reversed"),
        FAILED("Failed"), PENDING_RECONCILIATION("Pending reconciliation"), RECORDED("Recorded");

        private final String label;

        Stage(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    private Lifecycle() {
    }

    /** The stage of a module status (e.g. AP's PAID → Posted, an import's HAS_ERRORS → Failed), or RECORDED if it is none of them. */
    public static Stage of(String status) {
        var s = status == null ? "" : status.trim().toUpperCase(Locale.ROOT);
        return switch (s) {
            case "DRAFT", "NEW", "OPEN" -> Stage.DRAFT;
            case "VALIDATED", "PREVIEWED" -> Stage.VALIDATED;
            case "SUBMITTED", "REQUESTED", "PROPOSED" -> Stage.SUBMITTED;
            case "PENDING", "PENDING_APPROVAL", "IN_PROGRESS", "CANCEL_PENDING", "STALE_PENDING", "FOR_APPROVAL" -> Stage.PENDING_APPROVAL;
            case "APPROVED", "ACTIVE", "ACCEPTED", "COMPLETED", "RELEASED", "SIGNED", "FINALIZED", "ISSUED" -> Stage.APPROVED;
            case "POSTED", "PAID", "COMMITTED", "RECOGNIZED", "CLEARED", "MATCHED", "DEPOSITED", "ALLOCATED" -> Stage.POSTED;
            case "REJECTED" -> Stage.REJECTED;
            case "RETURNED" -> Stage.RETURNED;
            case "CANCELLED", "WITHDRAWN", "VOIDED", "SPOILED" -> Stage.CANCELLED;
            case "REVERSED" -> Stage.REVERSED;
            case "FAILED", "HAS_ERRORS", "ERROR" -> Stage.FAILED;
            case "UNMATCHED", "IN_TRANSIT", "OUTSTANDING" -> Stage.PENDING_RECONCILIATION;
            default -> Stage.RECORDED;
        };
    }

    /** The stage an audited action shows (its last word or two, e.g. DV_CANCEL_REQUESTED → Submitted). */
    public static Stage ofAction(String action) {
        var a = action == null ? "" : action.toUpperCase(Locale.ROOT);
        for (var suffix : List.of("REVERSAL_REQUESTED", "CANCEL_REQUESTED")) {
            if (a.endsWith(suffix)) {
                return Stage.SUBMITTED;
            }
        }
        var parts = a.split("_");
        var last = parts[parts.length - 1];
        return switch (last) {
            case "DRAFTED", "CREATED", "COPIED", "ENTERED", "ADDED", "PREPARED" -> Stage.DRAFT;
            case "VALIDATED" -> Stage.VALIDATED;
            case "SUBMITTED", "PROPOSED", "REQUESTED", "SENT" -> Stage.SUBMITTED;
            case "APPROVED", "ACCEPTED", "SIGNED", "RELEASED", "FINALIZED", "ISSUED" -> Stage.APPROVED;
            case "POSTED", "PAID", "ALLOCATED", "RECOGNIZED", "CLEARED", "MATCHED", "COMMITTED" -> Stage.POSTED;
            case "REJECTED" -> Stage.REJECTED;
            case "RETURNED" -> Stage.RETURNED;
            case "CANCELLED", "WITHDRAWN", "VOIDED" -> Stage.CANCELLED;
            case "REVERSED" -> Stage.REVERSED;
            case "FAILED" -> Stage.FAILED;
            case "UNMATCHED", "UNCLEARED" -> Stage.PENDING_RECONCILIATION;
            default -> Stage.RECORDED;
        };
    }
}
