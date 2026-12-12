package localportal;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import ph.gov.pcso.fas.notifications.internal.NotificationsDemoSupport;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;

/**
 * Increment 83, notifications for approvals and the SMS cost (TOR 8.1, 8.2; CL-041), synthetic:
 * <ul>
 * <li>settings approved by Ivan and Joy: the kinds of notice also sent by SMS, a cost per SMS segment, a monthly quota
 * with its alert level, the provider's name and the e-mail and SMS templates (all marked demo; the real price is PCSO's
 * contract);</li>
 * <li>mobile numbers verified by Carla and Dante with the code the simulator sent; Carla's quiet hours (9 PM to 7 AM);
 * Dante's choices (no reminder e-mails, no SMS of his submissions' progress);</li>
 * <li>this morning's summary of waiting approvals, the queue sent through the simulators, and five months of SMS history
 * by office with delivery reports, a failed e-mail and an undelivered SMS for the delivery log.</li>
 * </ul>
 * Safe to load again: what exists is left as it is.
 */
final class NotificationsDemo implements DemoArea {

    static final String HISTORY = "Simulator (demo history)";

    @Override
    public void load(DemoContext d) {
        long ivan = d.user("Ivan Config Maker");
        long joy = d.user("Joy Config Approver");
        var config = d.bean(ConfigLookup.class);
        var cfg = new ConfigTestSupport(d.ctx());
        for (var s : List.of(
                new String[] {"notifications.sms.categories", "TASK_PENDING,TASK_ESCALATED,TASK_REASSIGNED,WORKFLOW_OUTCOME"},
                new String[] {"notifications.sms.cost-per-segment", "0.5000"},
                new String[] {"notifications.sms.monthly-quota", "2000"},
                new String[] {"notifications.sms.alert-percent", "80"},
                new String[] {"notifications.sms.provider-name", "SMS gateway provider (demo)"},
                new String[] {"notifications.templates", """
                        [{"category":"TASK_PENDING","subject":"Action needed: {subject}","body":"Good day, {name}.\\n{body}\\nPlease act before the due time.","sms":"PCSO FAS: {subject}"},
                         {"category":"TASK_ESCALATED","subject":"OVERDUE: {subject}","body":"{body}\\nThis approval is past its due time.","sms":"OVERDUE {subject}"}]"""})) {
            if (config.effective(s[0], d.today()).isEmpty()) {
                cfg.approved(ivan, joy, s[0], s[1], d.today());
            }
        }

        var jdbc = d.jdbc();
        var support = new NotificationsDemoSupport(d.ctx());
        long carla = d.user("Carla Chief Accountant");
        long dante = d.user("Dante Controller");
        var numbers = Map.of(carla, "09170000101", dante, "09170000102");
        for (var e : numbers.entrySet()) {
            boolean verified = jdbc.sql("SELECT COUNT(*) FROM ntf.user_setting WHERE user_id = :u AND verified_mobile IS NOT NULL").param("u", e.getKey())
                    .query(Integer.class).single() > 0;
            if (!verified) {
                // the security administrator recorded the number; the user then verified it with the code sent to it
                jdbc.sql("UPDATE iam.fas_user SET mobile_number = :m WHERE id = :u").param("m", e.getValue()).param("u", e.getKey()).update();
                support.verifyMobile(e.getKey());
            }
        }
        if (jdbc.sql("SELECT COUNT(*) FROM ntf.preference WHERE user_id IN (:c, :d)").param("c", carla).param("d", dante).query(Integer.class).single() == 0) {
            support.settings(carla, LocalTime.of(21, 0), LocalTime.of(7, 0), true, List.of("TASK_PROGRESS:SMS"));
            support.settings(dante, null, null, true, List.of("TASK_REMINDER:EMAIL", "TASK_PROGRESS:SMS"));
        }
        support.runDigest(d.today());
        support.dispatch();

        if (jdbc.sql("SELECT COUNT(*) FROM ntf.notification WHERE provider = :p").param("p", HISTORY).query(Integer.class).single() == 0) {
            history(d);
        }
    }

    /** Five months of SMS sent through the simulator, by office, with delivery reports; one failed e-mail and one undelivered SMS. */
    private void history(DemoContext d) {
        var jdbc = d.jdbc();
        var units = jdbc.sql("SELECT TOP 4 id FROM org.org_unit ORDER BY id").query(Long.class).list();
        var people = List.of(d.user("Carla Chief Accountant"), d.user("Dante Controller"), d.user("Noel Treasurer"), d.user("Fe Budget Approver"));
        var subjects = List.of("Approval needed: Disbursement voucher (demo)", "Overdue approval: Journal entry (demo)",
                "Approved: Purchase request (demo)", "Approval needed: Fund transfer (demo)");
        var now = java.time.Instant.now();
        int k = 0;
        for (int month = 5; month >= 1; month--) {
            var base = java.time.YearMonth.now(ph.gov.pcso.fas.shared.time.BusinessClock.BUSINESS_ZONE).minusMonths(month).atDay(10)
                    .atTime(9, 0).atZone(ph.gov.pcso.fas.shared.time.BusinessClock.BUSINESS_ZONE).toInstant();
            int count = 18 + month * 3;
            for (int i = 0; i < count; i++, k++) {
                var at = base.plusSeconds(i * 3_600L * 7);
                if (at.isAfter(now)) {
                    break;
                }
                var subject = subjects.get(k % subjects.size());
                var delivery = k % 17 == 0 ? "UNDELIVERED" : k % 9 == 0 ? null : "DELIVERED";
                insert(d, people.get(k % people.size()), "SMS", subject, subject + ". Open FAS to review.", "0917000" + String.format("%04d", 100 + k % 4),
                        "SENT", 1, null, at, units.isEmpty() ? null : units.get(k % units.size()), k % 11 == 0 ? 2 : 1, new BigDecimal("0.5000"),
                        delivery, delivery == null ? null : "UNDELIVERED".equals(delivery) ? "Handset unreachable (demo)" : "DELIVRD");
            }
        }
        var lastWeek = now.minusSeconds(5 * 86_400L);
        insert(d, d.user("Noel Treasurer"), "EMAIL", "Approval needed: Fund transfer (demo)", "Fund transfer waits for your decision (demo).",
                "noel.treasurer@demo.invalid", "FAILED", 6, "550 Mailbox unavailable (demo)", null, units.isEmpty() ? null : units.get(0), null, null, null, null);
        insert(d, d.user("Fe Budget Approver"), "SMS", "Overdue approval: Budget amendment (demo)", "OVERDUE Budget amendment (demo)", "09170000104",
                "SENT", 1, null, lastWeek, units.isEmpty() ? null : units.get(0), 1, new BigDecimal("0.5000"), "UNDELIVERED", "Number not in service (demo)");
    }

    private static void insert(DemoContext d, long user, String channel, String subject, String body, String address, String status, int attempts, String error,
            java.time.Instant sentAt, Long unit, Integer segments, BigDecimal cost, String delivery, String detail) {
        var created = sentAt == null ? java.time.Instant.now().minusSeconds(4 * 86_400L) : sentAt.minusSeconds(20);
        d.jdbc().sql("""
                INSERT INTO ntf.notification (public_id, recipient_user_id, channel, category, subject, body, link, address, status, attempts, next_attempt_at,
                    last_error, created_at, sent_at, row_version, org_unit_id, provider, provider_message_id, segments, unit_cost, delivery_status, delivery_detail,
                    delivered_at)
                VALUES (:id, :u, :ch, :cat, :s, :b, NULL, :a, :st, :att, NULL, :err, :c, :sent, 0, :unit, :p, :mid, :seg, :cost, :dl, :dd, :dat)""")
                .param("id", UUID.randomUUID()).param("u", user).param("ch", channel)
                .param("cat", subject.startsWith("Overdue") ? "TASK_ESCALATED" : subject.startsWith("Approved") ? "WORKFLOW_OUTCOME" : "TASK_PENDING")
                .param("s", subject).param("b", body).param("a", address).param("st", status).param("att", attempts).param("err", error)
                .param("c", LocalDateTime.ofInstant(created, ZoneOffset.UTC)).param("sent", sentAt == null ? null : LocalDateTime.ofInstant(sentAt, ZoneOffset.UTC))
                .param("unit", unit).param("p", sentAt == null ? null : HISTORY).param("mid", sentAt == null ? null : "DEMO-" + UUID.randomUUID())
                .param("seg", segments).param("cost", cost).param("dl", delivery).param("dd", detail)
                .param("dat", delivery == null ? null : LocalDateTime.ofInstant(sentAt.plusSeconds(30), ZoneOffset.UTC)).update();
    }

    @Override
    public Map<String, Integer> expected() {
        return Map.of("ntf.user_setting", 2, "ntf.preference", 3, "ntf.digest_run", 1);
    }
}
