package ph.gov.pcso.fas.bankreconciliation.internal;

import static ph.gov.pcso.fas.systemconfiguration.ConfigSchema.*;

import java.util.List;
import org.springframework.stereotype.Component;
import ph.gov.pcso.fas.systemconfiguration.ConfigSchema;
import ph.gov.pcso.fas.systemconfiguration.ConfigSchemaContributor;

/** Form of the bank transaction download format (Increment 161), checked by DownloadFormatValidator. */
@Component
class BrecConfigSchemas implements ConfigSchemaContributor {

    @Override
    public List<ConfigSchema> schemas() {
        return List.of(new ConfigSchema("brec.download-format", Group.CASH, "Bank transaction download format",
                "The file layout for downloading the transactions of several bank accounts: separator, date format, title line and columns in order. "
                        + "The columns must include the transaction date and an amount.",
                "TOR 18.3 (placeholder layout until PCSO confirms)",
                "{\"name\":\"PCSO bank transactions\",\"delimiter\":\",\",\"dateFormat\":\"MM/dd/yyyy\",\"header\":true,\"columns\":[{\"field\":\"TXN_DATE\","
                        + "\"title\":\"TRANS DATE\"},{\"field\":\"DEBIT\",\"title\":\"WITHDRAWAL\"},{\"field\":\"CREDIT\",\"title\":\"DEPOSIT\"}]}",
                object(
                        text("name", "Name of the layout").req(),
                        text("delimiter", "Separator").req().maxLength(2).help("e.g. , or | or ;"),
                        text("dateFormat", "Date format").req().help("e.g. MM/dd/yyyy"),
                        bool("header", "Title line first"),
                        table("columns", "Columns in order",
                                choice("field", "Data", "BANK_ACCOUNT_CODE=Bank account code", "BANK_NAME=Bank", "ACCOUNT_NAME=Account name",
                                        "ACCOUNT_NO_LAST4=Account no. (last 4)", "FUND=Fund", "CURRENCY=Currency", "TXN_DATE=Transaction date",
                                        "BANK_REF=Bank reference", "DESCRIPTION=Particulars", "CHECK_NO=Check no.", "DEBIT=Withdrawal", "CREDIT=Deposit",
                                        "SIGNED_AMOUNT=Amount (signed)", "BALANCE=Balance", "MATCH_STATUS=Reconciliation status", "MATCHED_TO=Matched to").req(),
                                text("title", "Column title")).req())));
    }
}
