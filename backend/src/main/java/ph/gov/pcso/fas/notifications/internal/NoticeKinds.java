package ph.gov.pcso.fas.notifications.internal;

import java.util.List;
import java.util.Optional;

/**
 * The kinds of notice a user can set e-mail and SMS for (TOR 8.1). The in-system notice always goes. An e-mail marked
 * mandatory cannot be turned off: an approver must hear of work waiting for them and of work past its due time. Kinds
 * not listed here (a module's own notices) follow the user's choice for "Other notices".
 */
final class NoticeKinds {

    static final String TASK_PENDING = "TASK_PENDING";
    static final String TASK_REMINDER = "TASK_REMINDER";
    static final String TASK_ESCALATED = "TASK_ESCALATED";
    static final String TASK_REASSIGNED = "TASK_REASSIGNED";
    static final String TASK_WITHDRAWN = "TASK_WITHDRAWN";
    static final String TASK_PROGRESS = "TASK_PROGRESS";
    static final String WORKFLOW_OUTCOME = "WORKFLOW_OUTCOME";
    static final String APPROVAL_DIGEST = "APPROVAL_DIGEST";
    static final String SMS_USAGE = "SMS_USAGE";
    static final String SMS_VERIFY = "SMS_VERIFY";
    static final String OTHER = "OTHER";

    /**
     * @param emailMandatory the e-mail cannot be turned off
     * @param smsPossible    the kind can go by SMS (when PCSO's approved setting lists it)
     * @param approval       part of the approval process (TOR 8.1)
     */
    record Kind(String category, String label, String description, boolean emailMandatory, boolean smsPossible, boolean approval) {
    }

    static final List<Kind> ALL = List.of(
            new Kind(TASK_PENDING, "Approval waiting for you", "A document or change reaches a level you approve, directly or as a delegate", true, true, true),
            new Kind(TASK_REMINDER, "Reminder before an approval is due", "Part of an approval's time limit has passed and it still waits for you", false, true, true),
            new Kind(TASK_ESCALATED, "Overdue or escalated approval", "An approval passed its due time, or an escalation level brings it to you", true, true, true),
            new Kind(TASK_REASSIGNED, "Approval moved to or from you", "An administrator gave an approval to you, or took one waiting with you to someone else", false, true, true),
            new Kind(TASK_WITHDRAWN, "Approval withdrawn", "The preparer cancelled an approval waiting for you, or its document was withdrawn", false, true, true),
            new Kind(TASK_PROGRESS, "Your submission passed a level", "What you submitted was approved at one level and went on to the next", false, true, true),
            new Kind(WORKFLOW_OUTCOME, "Outcome of your submission", "What you submitted was approved, returned for correction or rejected", false, true, true),
            new Kind(APPROVAL_DIGEST, "Daily summary of approvals waiting", "Each working morning, one e-mail listing what waits for your decision", false, false, true),
            new Kind(SMS_USAGE, "SMS usage nearing the monthly quota", "For delivery administrators: SMS sent this month reached the alert level or the quota", false, false, false),
            new Kind(AlertService.CATEGORY, "Scheduled alerts", "The alerts you subscribed to under My alerts", false, false, false),
            new Kind(OTHER, "Other notices", "Integration, report, records, billing, inventory and system notices", false, false, false));

    private NoticeKinds() {
    }

    static Optional<Kind> find(String category) {
        return ALL.stream().filter(k -> k.category().equals(category)).findFirst();
    }

    /** The kind a category's preferences are kept under: itself when listed, else "Other notices". */
    static String preferenceKey(String category) {
        return find(category).map(Kind::category).orElse(OTHER);
    }

    static String label(String category) {
        if (SMS_VERIFY.equals(category)) {
            return "Mobile number verification";
        }
        return find(category).map(Kind::label).orElseGet(() -> switch (category == null ? "" : category) {
            case "INTEGRATION" -> "Integration notice";
            case "REPORT" -> "Report notice";
            case "RETENTION" -> "Records retention notice";
            case "BILLING" -> "Billing notice";
            case "INVENTORY" -> "Inventory notice";
            case "SECURITY" -> "Security alert";
            case "SYSTEM" -> "System alert";
            default -> "Other notice";
        });
    }

    static boolean emailMandatory(String category) {
        return find(category).map(Kind::emailMandatory).orElse(false);
    }
}

/** SMS text: GSM 7-bit or UCS-2, and how many segments a message takes (each is billed, TOR 8.2). Pure. */
final class SmsText {

    private static final String GSM = "@£$¥èéùìòÇ\nØø\rÅåΔ_ΦΓΛΩΠΨΣΘΞÆæßÉ !\"#¤%&'()*+,-./0123456789:;<=>?¡ABCDEFGHIJKLMNOPQRSTUVWXYZÄÖÑÜ§¿abcdefghijklmnopqrstuvwxyzäöñüà";
    private static final String GSM_EXT = "^{}\\[~]|€";

    private SmsText() {
    }

    static boolean gsm(String s) {
        for (char c : s.toCharArray()) {
            if (GSM.indexOf(c) < 0 && GSM_EXT.indexOf(c) < 0) {
                return false;
            }
        }
        return true;
    }

    /** Characters counted as the gateway counts them (GSM extension characters take two). */
    static int units(String s) {
        if (!gsm(s)) {
            return s.length();
        }
        int n = 0;
        for (char c : s.toCharArray()) {
            n += GSM_EXT.indexOf(c) >= 0 ? 2 : 1;
        }
        return n;
    }

    static int segments(String s) {
        if (s == null || s.isEmpty()) {
            return 1;
        }
        boolean g = gsm(s);
        int n = units(s);
        int single = g ? 160 : 70;
        int multi = g ? 153 : 67;
        return n <= single ? 1 : (n + multi - 1) / multi;
    }

    /** The text cut to fit one segment, leaving {@code reserve} characters for the gateway's prefix. */
    static String fit(String s, int reserve) {
        var text = s == null ? "" : s.replaceAll("\\s+", " ").trim();
        int max = (gsm(text) ? 160 : 70) - Math.max(0, reserve);
        if (units(text) <= max) {
            return text;
        }
        var out = new StringBuilder();
        for (char c : text.toCharArray()) {
            if (units(out.toString() + c) > max - 3) {
                break;
            }
            out.append(c);
        }
        return out.toString().trim() + "...";
    }
}
