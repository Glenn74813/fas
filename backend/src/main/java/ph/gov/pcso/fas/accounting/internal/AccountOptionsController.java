package ph.gov.pcso.fas.accounting.internal;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.accounting.ChartApi;
import ph.gov.pcso.fas.identity.CurrentUser;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/**
 * The accounts a form field may take, for the searchable account lists of every form (MP 21-05): codes and names are
 * not sensitive, so any signed-in user may ask; the server still checks each account when the form is saved.
 */
@RestController
class AccountOptionsController {

    private final ChartApi chart;
    private final CurrentUser currentUser;
    private final BusinessClock clock;

    AccountOptionsController(ChartApi chart, CurrentUser currentUser, BusinessClock clock) {
        this.chart = chart;
        this.currentUser = currentUser;
        this.clock = clock;
    }

    record AccountOption(String code, String name, String type, boolean postable, boolean controlAccount) {
    }

    /**
     * @param types   account types to include (ASSET, LIABILITY, EQUITY, INCOME, EXPENSE); none: all
     * @param detail  only accounts that take entries (postable); false also lists summary accounts
     * @param control ANY, EXCLUDE (no control accounts) or ONLY (control accounts kept by a subsidiary ledger)
     */
    @GetMapping("/api/v1/accounting/account-options")
    public List<AccountOption> options(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf,
            @RequestParam(required = false) List<String> types, @RequestParam(defaultValue = "true") boolean detail,
            @RequestParam(defaultValue = "ANY") String control) {
        currentUser.requireId();
        var wanted = types == null || types.isEmpty() ? Set.<String>of() : Set.copyOf(types.stream().map(t -> t.trim().toUpperCase(Locale.ROOT)).toList());
        var mode = control.trim().toUpperCase(Locale.ROOT);
        return chart.chartOn(asOf == null ? clock.today() : asOf).stream()
                .filter(ChartApi.AccountRef::active)
                .filter(a -> wanted.isEmpty() || wanted.contains(a.type()))
                .filter(a -> !detail || a.postable())
                .filter(a -> switch (mode) {
                    case "EXCLUDE" -> !a.controlAccount();
                    case "ONLY" -> a.controlAccount();
                    default -> true;
                })
                .sorted(Comparator.comparing(ChartApi.AccountRef::code))
                .map(a -> new AccountOption(a.code(), a.name(), a.type(), a.postable(), a.controlAccount())).toList();
    }
}
