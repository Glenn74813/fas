package ph.gov.pcso.fas.accounting.internal;

/**
 * Published, in the posting transaction, when a posted journal is reversed (by approval of a reversal, by its source
 * module through {@code PostingApi.reverse}, or by auto-reversal), so that what the journal recorded can follow it:
 * e.g. a cost allocation run becomes REVERSED and its period is free for a new run.
 */
record JournalReversedEvent(long originalJournalId, long reversalJournalId) {
}
