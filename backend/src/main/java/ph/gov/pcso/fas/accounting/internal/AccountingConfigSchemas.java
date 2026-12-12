package ph.gov.pcso.fas.accounting.internal;

import static ph.gov.pcso.fas.systemconfiguration.ConfigSchema.*;

import java.util.List;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ConfigSchema;
import ph.gov.pcso.fas.systemconfiguration.ConfigSchemaContributor;

/**
 * Forms of the general ledger settings (Increment 161), checked by JevNumberingValidator, CodeStructureValidator, the FX
 * validators and ReciprocalAccountsValidator.
 */
@Component
class AccountingConfigSchemas implements ConfigSchemaContributor {

    private static final String CODE = "[A-Z0-9]{1,6}";

    @Override
    public List<ConfigSchema> schemas() {
        return List.of(
                new ConfigSchema("accounting.jev-numbering", Group.GL, "Journal entry voucher numbers",
                        "The numbering series of JEVs and the codes of each fund and book in the number. Without a value the series JEV is used.",
                        "GAM for GCs Vol. I (JEV numbering per fund and journal)",
                        "{\"series\":\"JEV\",\"fundPrefixes\":{\"PRIZE\":\"PF\",\"CHARITY\":\"CF\",\"OPERATING\":\"OF\"},\"multiFundPrefix\":\"MF\"}",
                        object(
                                pick("series", "Numbering series", Picker.SERIES).req(),
                                map("fundPrefixes", "Fund codes", pick("", "Fund", Picker.FUND), text("", "Code").pattern(CODE)),
                                text("multiFundPrefix", "Code of an entry with several funds").pattern(CODE),
                                map("bookCodes", "Book codes", choice("", "Book", "GENERAL=General journal", "CASH_RECEIPTS=Cash receipts journal",
                                        "CASH_DISBURSEMENTS=Cash disbursements journal", "CHECK_DISBURSEMENTS=Check disbursements journal"),
                                        text("", "Code").pattern(CODE)),
                                longText("basis", "Basis"))),
                new ConfigSchema("acct.code-structure", Group.GL, "Structure of account codes",
                        "The lengths of account codes at each level and the account type of each first digit; checked when accounts are created.",
                        "COA Circular 2020-001 (Revised Chart of Accounts for GCs)",
                        "{\"lengths\":[1,3,5,8],\"typeByFirstDigit\":{\"1\":\"ASSET\",\"2\":\"LIABILITY\",\"3\":\"EQUITY\",\"4\":\"INCOME\",\"5\":\"EXPENSE\"}}",
                        object(
                                list("lengths", "Code length at each level", integer("", "Length").range(1, 50)),
                                map("typeByFirstDigit", "Account type by first digit", text("", "First digit").maxLength(1),
                                        choice("", "Type", "ASSET=Asset", "LIABILITY=Liability", "EQUITY=Equity", "INCOME=Income", "EXPENSE=Expense")))),
                new ConfigSchema("acct.fx-rate-sources", Group.GL, "Sources of exchange rates",
                        "Where an exchange rate may come from when entered or uploaded. Leave empty to accept any source.",
                        "PAS 21; BSP reference rate (TOR 2.1.14)", "[\"BSP reference rate\"]",
                        list("", "Sources", text("", "Source").maxLength(200).distinct())),
                new ConfigSchema("acct.fx-rate-tolerance", Group.GL, "Exchange rate change warnings",
                        "A change from the previous approved rate above the first percentage is warned of; above the second it is refused.",
                        "PAS 21; PCSO control (demo percentages)", "{\"warnPercent\":2,\"refusePercent\":10}",
                        object(
                                number("warnPercent", "Warn above").range(0, 100).unit("percent"),
                                number("refusePercent", "Refuse above").range(0, 100).unit("percent"))),
                new ConfigSchema("acct.fx-rate-types", Group.GL, "Rate type of each use",
                        "Which rate type transactions and period-end revaluation take. A use left out takes the latest rate of any type.",
                        "PAS 21 ¶21-23 (spot rate at the transaction date; closing rate for monetary items)",
                        "{\"TRANSACTIONS\":\"TRANSACTION\",\"REVALUATION\":\"CLOSING\"}",
                        map("", "Rate types", choice("", "Use", "TRANSACTIONS=Transactions", "REVALUATION=Period-end revaluation"),
                                choice("", "Rate type", "CLOSING=Closing rate", "AVERAGE=Average rate", "TRANSACTION=Transaction-date rate"))),
                new ConfigSchema("acct.fx-revaluation-exclusions", Group.GL, "Accounts not revalued at period end",
                        "Non-monetary accounts kept at historical rates. Leave empty to revalue all foreign currency accounts.",
                        "PAS 21 ¶23(b)", "[]",
                        list("", "Accounts", pick("", "Account", Picker.ACCOUNT).distinct())),
                new ConfigSchema("acct.reciprocal-accounts", Group.GL, "Inter-branch reciprocal accounts",
                        "The head office's \"due from branches\" account, each branch's \"due to head office\" account, and which office types are "
                                + "branches.",
                        "COA Circular 2020-001 (reciprocal accounts eliminated on consolidation)",
                        "{\"dueFromBranches\":\"10304070\",\"dueToHeadOffice\":\"20301060\",\"branchTypes\":[\"BRANCH\"]}",
                        object(
                                pick("dueFromBranches", "Due from branches (head office)", Picker.ACCOUNT).req(),
                                pick("dueToHeadOffice", "Due to head office (branches)", Picker.ACCOUNT).req(),
                                list("branchTypes", "Office types that are branches", pick("", "Office type", Picker.OFFICE_TYPE).distinct()).req())));
    }
}
