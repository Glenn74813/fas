package ph.gov.pcso.fas.accountspayable.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.documents.TemplateFieldCheck;

/** The summary of GL postings and the supplier confirmation letter have sample templates using only their declared fields (TOR 14.2, 14.3). */
class ApLedgerDocumentsTest {

    @Test
    void theSummaryOfGlPostingsHasAMatchingSampleTemplate() throws Exception {
        TemplateFieldCheck.check(new ApLedgerDocuments(null));
    }

    @Test
    void theConfirmationLetterAndOtherPayablesDocumentsHaveMatchingSampleTemplates() throws Exception {
        TemplateFieldCheck.check(new PayablesDocuments(null, null, null, null, null, null, null, null));
    }

    @Test
    void sourceDocumentsAreNamedAndOpenTheirScreens() {
        assertThat(ApLedgerReports.sourceName("DISBURSEMENT_VOUCHER")).isEqualTo("Disbursement voucher");
        assertThat(ApLedgerReports.sourceName("PETTY_CASH")).isEqualTo("Petty cash");
        assertThat(ApLedgerReports.sourcePath("DISBURSEMENT_VOUCHER", "abc", null, "/journals?id=j")).isEqualTo("/payables?id=abc");
        assertThat(ApLedgerReports.sourcePath("MANUAL", null, null, "/journals?id=j")).isEqualTo("/journals?id=j");
    }

    @Test
    void csvCellsAreQuotedAndFormulasDisarmed() {
        var csv = ApCsv.write(List.of(Arrays.asList("a,b", "=SUM(A1)", new BigDecimal("-12.50"), null, "say \"hi\"")));
        assertThat(csv).isEqualTo("﻿\"a,b\",'=SUM(A1),-12.50,,\"say \"\"hi\"\"\"\r\n");
    }
}
