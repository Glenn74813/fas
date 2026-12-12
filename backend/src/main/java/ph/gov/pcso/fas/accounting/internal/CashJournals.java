package ph.gov.pcso.fas.accounting.internal;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Locale;

/**
 * Which book of original entry a posted journal belongs to (GAM Vol. II, Appendices 1–4): the Cash Receipts Journal,
 * the Cash Disbursements Journal, the Check Disbursements Journal, or the General Journal for everything else. The JEV
 * ticks the same box ("Collection", "Check Disbursement", "Cash Disbursement", "Others").
 *
 * <p>Cash is read from the Revised Chart of Accounts for Government Corporations (COA Circular 2020-002): cash on hand
 * is 10101 (Cash-Collecting Officers, Petty Cash, cash on hand) and cash in bank is 10102 (local currency), 10103
 * (foreign currency) and 10104 (treasury and agency deposits). Cash equivalents (10105: time deposits, treasury
 * bills) are investments, not cash moved by the cashier, so a placement or maturity is a General Journal entry.
 *
 * <ul>
 * <li>Check disbursement: a check (posted by Checks, or a source document that is a check) that pays cash out.
 * Cancelling or replacing a check that brings the cash back is a General Journal entry.</li>
 * <li>Cash receipt: more cash comes in than goes out (official receipts, bills paid, remittances, interest credited
 * by the bank), and the deposit of collections (cash on hand into the bank, nothing else).</li>
 * <li>Cash disbursement: more cash goes out than comes in, other than by check (cash payments, petty cash, ADA and
 * other bank transfers out).</li>
 * <li>General Journal: no cash, transfers between the entity's own bank accounts, reversals and corrections, and
 * dishonored checks charged back to the drawer.</li>
 * </ul>
 */
final class CashJournals {

    enum Book {
        CASH_RECEIPTS, CASH_DISBURSEMENTS, CHECK_DISBURSEMENTS, GENERAL
    }

    /** One line of a journal: its account and amounts. */
    record Line(String accountCode, BigDecimal debit, BigDecimal credit) {
    }

    static final List<String> CASH_ON_HAND = List.of("10101");
    static final List<String> CASH_IN_BANK = List.of("10102", "10103", "10104");

    private CashJournals() {
    }

    static boolean cashOnHand(String code) {
        return code != null && CASH_ON_HAND.stream().anyMatch(code::startsWith);
    }

    static boolean cashInBank(String code) {
        return code != null && CASH_IN_BANK.stream().anyMatch(code::startsWith);
    }

    static boolean cash(String code) {
        return cashOnHand(code) || cashInBank(code);
    }

    /** For SQL: the condition that an account (alias {@code a}) is a cash account. */
    static String cashCondition(String alias) {
        var sb = new StringBuilder("(");
        var prefixes = new java.util.ArrayList<String>(CASH_ON_HAND);
        prefixes.addAll(CASH_IN_BANK);
        for (int i = 0; i < prefixes.size(); i++) {
            sb.append(i == 0 ? "" : " OR ").append(alias).append(".code LIKE '").append(prefixes.get(i)).append("%'");
        }
        return sb.append(")").toString();
    }

    /**
     * The book of a journal from its type, the module that posted it, the types of its source documents and all its
     * lines.
     */
    static Book classify(String journalType, String sourceModule, Collection<String> sourceTypes, Collection<Line> lines) {
        var types = sourceTypes == null ? List.<String>of() : sourceTypes.stream().map(t -> t == null ? "" : t.toUpperCase(Locale.ROOT)).toList();
        if ("REVERSAL".equals(journalType) || types.stream().anyMatch(t -> t.contains("DISHONORED"))) {
            return Book.GENERAL;
        }
        var handIn = BigDecimal.ZERO;
        var handOut = BigDecimal.ZERO;
        var bankIn = BigDecimal.ZERO;
        var bankOut = BigDecimal.ZERO;
        var any = false;
        for (var l : lines) {
            var d = l.debit() == null ? BigDecimal.ZERO : l.debit();
            var c = l.credit() == null ? BigDecimal.ZERO : l.credit();
            if (cashOnHand(l.accountCode())) {
                handIn = handIn.add(d);
                handOut = handOut.add(c);
                any = true;
            } else if (cashInBank(l.accountCode())) {
                bankIn = bankIn.add(d);
                bankOut = bankOut.add(c);
                any = true;
            }
        }
        if (!any) {
            return Book.GENERAL;
        }
        var net = handIn.add(bankIn).subtract(handOut).subtract(bankOut);
        var check = "checkmanagement".equals(sourceModule) || types.stream().anyMatch(t -> t.equals("CHECK") || t.endsWith("_CHECK") || t.startsWith("CHECK_"));
        if (check) {
            return net.signum() < 0 ? Book.CHECK_DISBURSEMENTS : Book.GENERAL;
        }
        if (net.signum() > 0) {
            return Book.CASH_RECEIPTS;
        }
        if (net.signum() < 0) {
            return Book.CASH_DISBURSEMENTS;
        }
        // nothing in or out: a deposit of collections (cash on hand into the bank) is in the CRJ; a transfer between
        // bank accounts, or cash drawn from the bank for the cashier, is a General Journal entry
        return handOut.signum() > 0 && bankIn.signum() > 0 && handIn.signum() == 0 && bankOut.signum() == 0 ? Book.CASH_RECEIPTS : Book.GENERAL;
    }
}
