import { Alert, Box, Button, CircularProgress, List, ListItemButton, ListItemText, Paper, Stack, TextField, Typography } from '@mui/material'
import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { api } from '../api/client'
import type { AssistantAnswer, AssistantConversation, AssistantConversationSummary, AssistantStatus, AssistantTurn } from '../api/types'
import { ErrorAlert, PageHeader, formatDateTime, useAction } from '../app/components'

/** The longest question the server accepts by default (fas.assistant.max-question-chars). */
export const MAX_QUESTION = 4000

const LOOKUPS: Record<string, string> = {
  list_report_datasets: 'the list of report records',
  run_report: 'an ad hoc report',
  my_dashboard: 'your dashboard figures',
}

/** "Looked up an ad hoc report and your dashboard figures." from the server's list of tools used. */
export function lookupsLine(toolsUsed: string | null): string | null {
  if (!toolsUsed) return null
  const names = toolsUsed.split(',').map((t) => t.trim()).filter((t) => t && t !== 'list_report_datasets').map((t) => LOOKUPS[t] ?? t)
  if (names.length === 0) return null
  const joined = names.length === 1 ? names[0] : `${names.slice(0, -1).join(', ')} and ${names[names.length - 1]}`
  return `Looked up ${joined}.`
}

/**
 * The AI assistant: ask how to do something in FAS and, where it is turned on, about the records you may already see.
 * The server decides everything (who may ask, what may be looked up); this screen only shows the conversation.
 */
export function AssistantPage() {
  const status = useQuery({ queryKey: ['assistant-status'], queryFn: () => api<AssistantStatus>('/api/v1/assistant/status') })
  const list = useQuery({ queryKey: ['assistant-conversations'], queryFn: () => api<AssistantConversationSummary[]>('/api/v1/assistant/conversations') })
  const [selected, setSelected] = useState<string | null>(null)
  const conversation = useQuery({
    queryKey: ['assistant-conversation', selected],
    queryFn: () => api<AssistantConversation>(`/api/v1/assistant/conversations/${selected}`),
    enabled: selected != null,
  })
  const [question, setQuestion] = useState('')
  const [asked, setAsked] = useState<string | null>(null)

  const ask = useAction((q: string) => selected
    ? api<AssistantAnswer>(`/api/v1/assistant/conversations/${selected}/questions`, { method: 'POST', body: { question: q } })
    : api<AssistantAnswer>('/api/v1/assistant/conversations', { method: 'POST', body: { question: q } }),
  [['assistant-conversations'], ['assistant-conversation']])
  const remove = useAction((id: string) => api(`/api/v1/assistant/conversations/${id}`, { method: 'DELETE' }), [['assistant-conversations']])

  const on = status.data?.enabled === true
  const turns: AssistantTurn[] = selected ? conversation.data?.turns ?? [] : []

  const send = () => {
    const q = question.trim()
    if (!q || ask.isPending) return
    setAsked(q)
    ask.mutate(q, {
      onSuccess: (a) => { setSelected(a.conversationId); setQuestion('') },
      onSettled: () => setAsked(null),
    })
  }

  return (
    <>
      <PageHeader title="AI assistant"
        subtitle={status.data?.dataTools
          ? 'Ask how to do something in FAS, or ask about the records you may already see, such as totals by month or what is waiting on your dashboard. The assistant cannot change anything.'
          : 'Ask how to do something in FAS. The assistant answers from the user manual and cannot change anything.'}
        actions={on && <Button variant="outlined" onClick={() => { setSelected(null); setQuestion('') }}>New conversation</Button>} />
      <ErrorAlert error={status.error ?? list.error ?? conversation.error ?? remove.error} />
      {status.data && !on && (
        <Alert severity="info" sx={{ mb: 2 }}>The AI assistant is not turned on for this installation. Your system administrator can turn it on.</Alert>
      )}
      {on && (
        <Alert severity="warning" variant="outlined" sx={{ mb: 2 }}>
          Answers are written by an AI model ({status.data?.model}) and can be wrong. Check figures against the report or screen before you rely on them.
          {status.data?.dataTools ? ' Your questions, and the figures looked up to answer them, are sent to the model provider.' : ' Your questions are sent to the model provider.'}
        </Alert>
      )}
      <Stack direction={{ xs: 'column', md: 'row' }} sx={{ gap: 2, alignItems: 'flex-start' }}>
        <Paper variant="outlined" sx={{ width: { xs: '100%', md: 280 }, flexShrink: 0 }}>
          <Typography variant="subtitle2" sx={{ px: 2, pt: 1.5 }}>Your conversations</Typography>
          <List dense aria-label="Your conversations">
            {(list.data ?? []).map((c) => (
              <ListItemButton key={c.id} selected={c.id === selected} onClick={() => setSelected(c.id)}>
                <ListItemText primary={c.title} secondary={formatDateTime(c.updatedAt)} />
              </ListItemButton>
            ))}
            {list.data?.length === 0 && <Typography variant="body2" color="text.secondary" sx={{ px: 2, py: 1 }}>None yet.</Typography>}
          </List>
        </Paper>
        <Box sx={{ flex: 1, minWidth: 0, width: '100%' }}>
          {selected && conversation.data && (
            <Stack direction="row" sx={{ justifyContent: 'space-between', alignItems: 'center', mb: 1 }}>
              <Typography variant="h6" component="h3">{conversation.data.title}</Typography>
              <Button size="small" color="inherit" disabled={remove.isPending}
                onClick={() => remove.mutate(selected, { onSuccess: () => setSelected(null) })}>Remove from list</Button>
            </Stack>
          )}
          <Stack sx={{ gap: 2 }} aria-live="polite">
            {turns.map((t) => <Exchange key={t.seq} question={t.question} answer={t.answer} lookups={lookupsLine(t.toolsUsed)} />)}
            {asked && <Exchange question={asked} answer={null} lookups={null} />}
            {!selected && !asked && on && (
              <Typography variant="body2" color="text.secondary">
                For example: “How do I reverse a posted journal entry?”{status.data?.dataTools ? ' or “What were our total disbursements by month this year?”' : ''}
              </Typography>
            )}
          </Stack>
          {on && (
            <Box sx={{ mt: 2 }}>
              <ErrorAlert error={ask.error} />
              <TextField label="Your question" multiline minRows={2} maxRows={8} fullWidth value={question} disabled={ask.isPending}
                onChange={(e) => setQuestion(e.target.value.slice(0, MAX_QUESTION))}
                onKeyDown={(e) => { if (e.key === 'Enter' && !e.shiftKey) { e.preventDefault(); send() } }}
                helperText="Enter sends; Shift+Enter starts a new line." />
              <Stack direction="row" sx={{ justifyContent: 'flex-end', mt: 1 }}>
                <Button variant="contained" onClick={send} disabled={ask.isPending || question.trim() === ''}>
                  {ask.isPending ? 'Answering…' : 'Ask'}
                </Button>
              </Stack>
            </Box>
          )}
        </Box>
      </Stack>
    </>
  )
}

function Exchange({ question, answer, lookups }: { question: string; answer: string | null; lookups: string | null }) {
  return (
    <Stack sx={{ gap: 1 }}>
      <Paper variant="outlined" sx={{ p: 1.5, alignSelf: 'flex-end', maxWidth: '85%', bgcolor: 'action.hover' }}>
        <Typography variant="body2" sx={{ whiteSpace: 'pre-wrap' }}>{question}</Typography>
      </Paper>
      <Paper variant="outlined" sx={{ p: 1.5, maxWidth: '95%' }}>
        {answer == null
          ? <Stack direction="row" sx={{ gap: 1, alignItems: 'center' }}><CircularProgress size={16} /><Typography variant="body2" color="text.secondary">Answering…</Typography></Stack>
          : <Typography variant="body2" sx={{ whiteSpace: 'pre-wrap' }}>{answer}</Typography>}
        {lookups && <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mt: 1 }}>{lookups}</Typography>}
      </Paper>
    </Stack>
  )
}
