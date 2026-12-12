package ph.gov.pcso.fas.accounting.internal;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import ph.gov.pcso.fas.accounting.JournalDrafts;

/** {@link JournalDrafts} over the manual journal service: the draft is the preparer's and goes through ACCT_JOURNAL. */
@Component
class JournalDraftsAdapter implements JournalDrafts {

    private final JournalService journals;
    private final JournalRepository repository;

    JournalDraftsAdapter(JournalService journals, JournalRepository repository) {
        this.journals = journals;
        this.repository = repository;
    }

    @Override
    @Transactional
    public DraftStatus prepareAndSubmit(LocalDate date, String description, List<DraftLine> lines) {
        var view = journals.create(new JournalService.JournalInput(date, date, false, description, null, lines.stream()
                .map(l -> new JournalService.LineInput(l.accountCode(), l.fundCode(), l.orgUnitId(), l.description(),
                        l.currency() == null ? l.debit() : null, l.currency() == null ? l.credit() : null, null, null, l.currency(), l.foreignDebit(), l.foreignCredit()))
                .toList()));
        var submitted = journals.submit(view.id());
        return new DraftStatus(submitted.id(), submitted.status(), submitted.journalNo(), submitted.postingDate());
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<DraftStatus> status(UUID journalId) {
        return journalId == null ? Optional.empty()
                : repository.findByPublicId(journalId).map(j -> new DraftStatus(j.getPublicId(), j.getStatus().name(), j.getJournalNo(), j.getPostingDate()));
    }
}
