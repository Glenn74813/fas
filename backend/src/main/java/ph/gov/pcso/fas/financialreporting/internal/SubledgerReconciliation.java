package ph.gov.pcso.fas.financialreporting.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.accounting.ChartApi;
import ph.gov.pcso.fas.accounting.LedgerApi;
import ph.gov.pcso.fas.shared.reporting.SubsidiaryLedger;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * Subsidiary ledgers against the general ledger (GAM Vol. I; COA Financial Audit Manual): what each module's records
 * say an account of a fund holds today, beside the book balance of that account and fund, and the difference. Only the
 * subsidiary ledgers whose permission the reader holds are shown.
 */
@Service
class SubledgerReconciliationService {

    record Line(String fundCode, String accountCode, String accountName, BigDecimal records, BigDecimal ledger, BigDecimal difference) {
    }

    record Section(String code, String name, List<Line> lines, BigDecimal records, BigDecimal ledger, BigDecimal difference, boolean agrees) {
    }

    record Reconciliation(LocalDate asOf, List<Section> sections, boolean agrees) {
    }

    private final List<SubsidiaryLedger> ledgers;
    private final LedgerApi ledger;
    private final ChartApi chart;
    private final AccessGuard access;
    private final BusinessClock clock;

    SubledgerReconciliationService(List<SubsidiaryLedger> ledgers, LedgerApi ledger, ChartApi chart, AccessGuard access, BusinessClock clock) {
        this.ledgers = ledgers;
        this.ledger = ledger;
        this.chart = chart;
        this.access = access;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public Reconciliation reconcile() {
        access.require(StatementService.READ);
        var today = clock.today();
        var sections = new ArrayList<Section>();
        for (var s : ledgers) {
            if (!access.can(s.permission(), AccessGuard.Scope.ANY)) {
                continue;
            }
            var lines = new ArrayList<Line>();
            for (var b : s.balances()) {
                var book = ledger.bookBalance(b.accountCode(), b.fundCode());
                var name = chart.account(b.accountCode(), today).map(ChartApi.AccountRef::name).orElse("");
                lines.add(new Line(b.fundCode(), b.accountCode(), name, b.amount().setScale(2, java.math.RoundingMode.HALF_UP),
                        book.setScale(2, java.math.RoundingMode.HALF_UP), b.amount().subtract(book).setScale(2, java.math.RoundingMode.HALF_UP)));
            }
            var records = lines.stream().map(Line::records).reduce(BigDecimal.ZERO, BigDecimal::add);
            var book = lines.stream().map(Line::ledger).reduce(BigDecimal.ZERO, BigDecimal::add);
            sections.add(new Section(s.code(), s.name(), lines, records, book, records.subtract(book), lines.stream().allMatch(l -> l.difference().signum() == 0)));
        }
        sections.sort(java.util.Comparator.comparing(Section::name));
        return new Reconciliation(today, sections, sections.stream().allMatch(Section::agrees));
    }
}

@RestController
@RequestMapping("/api/v1/reports/subledger-reconciliation")
class SubledgerReconciliationController {

    private final SubledgerReconciliationService service;

    SubledgerReconciliationController(SubledgerReconciliationService service) {
        this.service = service;
    }

    @GetMapping
    public SubledgerReconciliationService.Reconciliation reconcile() {
        return service.reconcile();
    }
}
