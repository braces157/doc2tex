import { useState, type FormEvent } from 'react'
import { ArrowUpRight, BookOpen, CheckSquare, Coins, MagnifyingGlass, NotePencil,
  Plus, Sparkle, SpinnerGap } from '@phosphor-icons/react'
import { message } from '../api'
import { ErrorNotice } from '../shared'
import type { ProjectProps, Section } from './types'
import { KnowledgeDraft, type Draft } from './KnowledgeDraft'
import ActionsPanel from './ActionsPanel'

const locations = {
  task: 'tasks', event: 'calendar', note: 'knowledge', file: 'knowledge',
  cost: 'finance', budget: 'finance', invoice: 'finance',
} satisfies Record<string, Section>
type Source = { kind: keyof typeof locations; id: string; title: string; snippet: string }
const modes = {
  search: 'Matching passages from this project',
  local: 'Local AI summary. Check each claim against the cited passages.',
  review: 'This passage mentions a change. Open the source to confirm which details are current.',
  disabled: 'Local AI is disabled on this server. Showing project search results.',
  fallback: 'Local AI was unavailable or returned unsupported citations. Showing project search results.',
  no_matches: 'No matching sources, even with related terms.',
}
type Answer = {
  semantic: boolean
  mode: keyof typeof modes; claims: { text: string; source: number }[]; sources: Source[]; expanded: string[]
}
const examples = [
  [Coins, 'What is our remaining budget?'],
  [CheckSquare, 'Which tasks are due?'],
  [BookOpen, 'Ai phụ trách đăng ký?'],
] as const

export default function Assistant(project: ProjectProps) {
  const [question, setQuestion] = useState('')
  const [local, setLocal] = useState(false)
  const [result, setResult] = useState<{ answer: Answer; question: string; version: number }>()
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [draft, setDraft] = useState<Draft>()
  const { api, path, go, version } = project
  async function ask(e: FormEvent) {
    e.preventDefault()
    if (!question.trim() || busy) return
    setError('')
    setBusy(true)
    try {
      const answer = await api.write<Answer>(path + '/assistant', { question: question.trim(), local })
      setResult({ question: question.trim(), answer, version })
    } catch (e) { setError(message(e)) }
    finally { setBusy(false) }
  }
  function visit(source: Source) {
    if (source.kind === 'invoice') return project.openInvoice(source.id)
    go(locations[source.kind], source.kind === 'file' ? 'file:' + source.id : source.id)
  }
  const answer = result?.answer
  function save(kind: 'task' | 'note') {
    if (!result) return
    const lines = result.answer.claims.map(claim => {
      const source = result.answer.sources[claim.source - 1]
      return claim.text + '\n[' + source.kind + ':' + source.id + ']'
    })
    const body = lines.join('\n\n')
    setDraft({ kind, title: result.question.replace(/\s+/g, ' ').slice(0, 160),
      body: kind === 'task' ? body.slice(0, 3600) : body })
  }
  return <section className="knowledge knowledge-assistant">
    <ActionsPanel key={project.focusId ?? 'manual'} {...project} />
    <div className="panel">
      <h2><Sparkle />Ask about {project.project.name}</h2>
      <p>Ask in English or Vietnamese. Search project files, notes, tasks, events and costs, then open a source to check the answer.</p>
      <form onSubmit={ask}>
        <textarea aria-label="Project question" placeholder="Ask a question or search for a phrase…" rows={3}
          maxLength={400} value={question} onChange={e => setQuestion(e.target.value)} />
        <div className="between">
          <label className="knowledge-local">
            <input type="checkbox" checked={local} onChange={e => setLocal(e.target.checked)} />
            <span>Use local AI<small>Process your question and project text with Ollama on this server.</small></span>
          </label>
          <button className="primary" disabled={busy || !question.trim()}>
            {busy ? <SpinnerGap className="spin" /> : <MagnifyingGlass />}{busy ? 'Searching…' : local ? 'Ask assistant' : 'Search project'}
          </button>
        </div>
      </form>
      <ErrorNotice>{error}</ErrorNotice>
    </div>
    {!result && <div className="knowledge-examples">
      {examples.map(([Icon, text]) => <button key={text} onClick={() => setQuestion(text)}>
        <Icon /><span>{text}</span><ArrowUpRight />
      </button>)}
    </div>}
    {answer && result && <div className="knowledge-response" aria-live="polite">
      <div className="panel knowledge-reader">
        <h2>{result.question}</h2>
        <div className={['fallback', 'disabled', 'review'].includes(answer.mode) ? 'notice' : 'hint'}>
          {modes[answer.mode]}
        </div>
        {result.version !== version && <small>Project activity changed. Search again for current results.</small>}
        {answer.semantic && <small>Searched by meaning and keyword.</small>}
        {!!answer.expanded.length && <small>Related terms · {answer.expanded.join(', ')}</small>}
        {!answer.claims.length && <p>No matching evidence. Try a person’s name, a date or a project keyword.</p>}
        {answer.claims.map(({ text, source }, i) => <div className="knowledge-claim" key={i}>
          <button aria-label={'Open source ' + source} onClick={() => visit(answer.sources[source - 1])}>{source}</button>
          <span>{text}</span>
        </div>)}
        {!!answer.claims.length && answer.mode !== 'review' && <div className="row actions">
          <button onClick={() => save('note')}><NotePencil />Save as note</button>
          <button onClick={() => save('task')}><Plus />Create task</button>
        </div>}
      </div>
      {!!answer.sources.length && <aside className="panel knowledge-citations">
        <h2>Sources · {answer.sources.length}</h2>
        {answer.sources.map((source, i) => <button key={source.kind + source.id} onClick={() => visit(source)}>
          <small>{i + 1} · {source.kind}</small>
          <strong>{source.title} <ArrowUpRight /></strong>
          <span>{source.snippet}</span>
        </button>)}
      </aside>}
    </div>}
    {draft && <KnowledgeDraft project={project} draft={draft} close={() => setDraft(undefined)} />}
  </section>
}
