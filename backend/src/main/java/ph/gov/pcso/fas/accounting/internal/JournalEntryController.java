package ph.gov.pcso.fas.accounting.internal;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.time.BusinessClock;

/** Journal entry checks, line-item copies, draft references and accrual auto-reversals (TOR 4.1-4.7). */
@RestController
@RequestMapping("/api/v1/accounting/journals")
class JournalEntryController {

    private final JournalService journals;
    private final JournalEntryDetails details;
    private final BusinessClock clock;

    JournalEntryController(JournalService journals, JournalEntryDetails details, BusinessClock clock) {
        this.journals = journals;
        this.details = details;
        this.clock = clock;
    }

    /**
     * Checks a journal as typed without saving it (TOR 4.2-4.4) and returns every reason it would fail, each with
     * the field or line concerned ({@code lines[2].accountCode}); an empty list means it can be submitted.
     */
    @PostMapping("/check")
    public List<DomainException.Violation> check(@RequestBody JournalService.JournalInput body) {
        return journals.check(body);
    }

    /** Copies chosen line items of earlier journals into a new draft or into one of my drafts (TOR 4.5a). */
    @PostMapping("/copy-lines")
    @ResponseStatus(HttpStatus.CREATED)
    public JournalService.JournalView copyLines(@RequestBody JournalService.CopyLinesInput body) {
        return journals.copyLines(body);
    }

    /** The draft reference, copy links and auto-reversal runs of a journal (TOR 4.1, 4.5, 4.7). */
    @GetMapping("/{id}/details")
    public JournalEntryDetails.Details details(@PathVariable UUID id) {
        return details.details(id);
    }

    /** Posted accruals waiting for their automatic reversal, by date (TOR 4.7); {@code dueBy} limits to those due by then. */
    @GetMapping("/auto-reversals")
    public List<JournalEntryDetails.PendingAutoReversal> autoReversals(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dueBy) {
        return details.pendingAutoReversals(dueBy, clock.today());
    }
}
