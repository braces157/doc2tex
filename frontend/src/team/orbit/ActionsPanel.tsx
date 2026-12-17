import { useState } from 'react'
import { ArrowUpRight, CaretDown, CheckSquare, SpinnerGap } from '@phosphor-icons/react'
import { message } from '../api'
import { ErrorNotice } from '../shared'
import type { ProjectProps } from './types'
import { KnowledgeDraft } from './KnowledgeDraft'
import './actions.css'

const modes = {
  MEETING: ['Meeting actions', 'Minh will send the revised proposal by 2027-02-12.'],
  DOCUMENT: ['Document obligations', 'The supplier must deliver the equipment by 2027-02-12.'],
  RESCHEDULE: ['Reschedule tasks', 'Move Minh’s unfinished tasks to next week.'],
}
type Kind = keyof typeof modes
type Item = {
  title: string; assigneeId: string | null; assigneeName: string | null; dueDate: string | null
  previousDate: string | null; taskId: string | null; evidence: string; warnings: string[]
}
type Preview = {
  decisions: string[]
  review: string; mode: 'rules' | 'local' | 'disabled' | 'fallback'
  source: { kind: string; title: string; id: string | null }
  items: Item[]; warnings: string[]
}
type Proposal = Item & { index: number; selected: boolean }
const status = {
  rules: 'Rule-based preview',
  local: 'Local AI and rules',
  disabled: 'Local AI is disabled. Showing rule-based results.',
  fallback: 'Local AI returned no verified passages. Showing rule-based results.',
}

export default function ActionsPanel(props: ProjectProps) {
  return <Actions key={props.path + props.focusId} {...props} />
}

function Actions(props: ProjectProps) {
  const { path, api, focusId, go, members, refresh, project } = props
  const match = /^action:(note|file):([a-f0-9-]{36})$/i.exec(focusId ?? '')
  const [source, setSource] = useState(match ? { sourceKind: match[1], sourceId: match[2] } : undefined)
  const [open, setOpen] = useState(!!source)
  const [kind, setKind] = useState<Kind>(source?.sourceKind === 'file' ? 'DOCUMENT' : 'MEETING')
  const [text, setText] = useState('')
  const [local, setLocal] = useState(false)
  const [preview, setPreview] = useState<Preview>()
  const [items, setItems] = useState<Proposal[]>([])
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [saved, setSaved] = useState<string[]>()
  const [saveDecisions, setSaveDecisions] = useState(false)
  const [decisionNote, setDecisionNote] = useState<string>()
  const [copied, setCopied] = useState(false)
  const moving = kind === 'RESCHEDULE'
  const selected = items.filter(item => item.selected)

  function reset() {
    setPreview(undefined)
    setItems([])
    setSaved(undefined)
    setDecisionNote(undefined)
    setCopied(false)
    setError('')
  }
  function edit(index: number, patch: Partial<Proposal>) {
    setCopied(false)
    setItems(items.map(item => item.index === index ? { ...item, ...patch } : item))
  }
  async function propose() {
    reset()
    setBusy(true)
    try {
      const result = await api.write<Preview>(path + '/actions/preview', {
        kind, text: source ? '' : text, ...source, local: !moving && local,
      })
      setPreview(result)
      setItems(result.items.map((item, index) => ({ ...item, index, selected: false })))
    } catch (e) { setError(message(e)) }
    finally { setBusy(false) }
  }
  async function apply() {
    if (!preview || !selected.length || busy || saved) return
    setBusy(true)
    setError('')
    try {
      const result = await api.write<{ taskIds: string[] }>(path + '/actions/apply', {
        review: preview.review,
        selected: selected.map(({ index, title, assigneeId, dueDate }) => ({ index, title, assigneeId, dueDate })),
      })
      setSaved(result.taskIds)
      setCopied(false)
      refresh()
    } catch (e) { setError(message(e)) }
    finally { setBusy(false) }
  }

  const draft = items.length ? [
    saved ? 'Team, here are the latest task changes.' : 'Team, please review these proposed changes.',
    ...(selected.length ? selected : items).map(item => '• ' + item.title + ' · ' + (item.assigneeName ?? 'Unassigned') + ' · '
      + (item.previousDate ? item.previousDate + ' → ' : '') + (item.dueDate ?? 'No due date')),
  ].join('\n') : ''

  return <section className="panel orbit-actions">
    <button className="plain orbit-actions-toggle" aria-expanded={open} onClick={() => setOpen(!open)}>
      <CheckSquare weight="duotone" /><span>Review actions<small>Meeting notes, document obligations and schedule changes</small></span>
      <CaretDown />
    </button>
    {open && <div className="orbit-actions-body">
      {!saved && <>
        <div className="row actions">
          {(Object.keys(modes) as Kind[]).map(option => <button key={option} disabled={busy}
            aria-pressed={kind === option} onClick={() => {
              if (option === kind) return
              reset()
              setKind(option)
              if (option === 'RESCHEDULE') setSource(undefined)
              setText('')
              setLocal(false)
            }}>{modes[option][0]}</button>)}
        </div>
        {source ? <div className="between">
          <strong>{preview?.source.title ?? 'Selected project ' + source.sourceKind}</strong>
          <div className="row actions">
            <button className="link" disabled={busy} onClick={() => go('knowledge',
              (source.sourceKind === 'file' ? 'file:' : '') + source.sourceId)}>Open source <ArrowUpRight /></button>
            <button disabled={busy} onClick={() => { reset(); setSource(undefined); setLocal(false) }}>Paste text instead</button>
          </div>
        </div> : <label>{moving ? 'Schedule request' : kind === 'MEETING' ? 'Meeting notes' : 'Document text'}
          <textarea rows={moving ? 2 : 4} maxLength={moving ? 500 : 100000} value={text} disabled={busy}
            placeholder={modes[kind][1]} onChange={e => { reset(); setText(e.target.value) }} />
        </label>}
        <div className="between">
          {moving ? <small>Use one exact member name. Each selected due date moves forward 7 days.</small>
            : <label className="knowledge-local">
              <input type="checkbox" checked={local} disabled={busy} onChange={e => { reset(); setLocal(e.target.checked) }} />
              <span>Use local AI for actions<small>Share up to six passages with this server’s Ollama model.</small></span>
            </label>}
          <button className="primary" disabled={busy || (!source && !text.trim())} onClick={propose}>
            {busy && !preview ? <SpinnerGap className="spin" /> : <CheckSquare />}Preview actions
          </button>
        </div>
      </>}
      {!!preview?.decisions.length && <div className="orbit-proposal">
        <div className="between">
          <strong>Decisions · {preview.decisions.length}</strong>
          {decisionNote
            ? <button className="link" onClick={()=>go('knowledge',decisionNote)}>Open decision note</button>
            : <button disabled={busy} onClick={()=>setSaveDecisions(true)}>Save decisions as note</button>}
        </div>
        {preview.decisions.map(line=><span key={line}>{line}</span>)}
        {saveDecisions && <KnowledgeDraft project={props} draft={{kind:'note',title:'Decisions · '+preview.source.title.slice(0,140),
          body:preview.decisions.join('\n\n')}} close={()=>setSaveDecisions(false)} saved={setDecisionNote}/>}
      </div>}
      {preview && !saved && <>
        <div role="status">
          <strong>{items.length} proposed {moving ? 'date change' : 'task'}{items.length === 1 ? '' : 's'}</strong>
          <small>{preview.source.title} · {status[preview.mode]}</small>
          {preview.warnings.map(line => <p key={line}>{line}</p>)}
        </div>
        {items.map(item => {
          const { index, assigneeId, title, dueDate, previousDate, taskId } = item
          const warnings = moving ? item.warnings : [
            ...(!assigneeId ? ['No confirmed owner. This task will be unassigned.'] : []),
            ...(!dueDate ? ['No confirmed due date.'] : []),
            ...(dueDate && dueDate > project.endDate ? ['After the project deadline of ' + project.endDate + '.'] : []),
            ...item.warnings.filter(line => line.startsWith('Title shortened') || line.startsWith('Calculated')),
          ]
          return <div className="orbit-proposal" key={index}>
            <div className="between">
              <label className="knowledge-local">
                <input type="checkbox" checked={item.selected} disabled={busy}
                  onChange={e => edit(index, { selected: e.target.checked })} />
                {moving ? 'Move' : 'Create task'} {index + 1}
              </label>
              {taskId && <button className="link" onClick={() => go('tasks', taskId)}>Open task <ArrowUpRight /></button>}
            </div>
            {moving ? <>
              <strong>{title}</strong>
              <span>{item.assigneeName} · {previousDate} → <b>{dueDate}</b></span>
            </> : <div className="orbit-action-fields">
              <label>Task title<input disabled={busy} maxLength={200} value={title}
                onChange={e => edit(index, { title: e.target.value })} /></label>
              <label>Owner<select disabled={busy} value={assigneeId ?? ''} onChange={e => {
                const owner = members.find(member => member.id === e.target.value)
                edit(index, { assigneeId: owner?.id ?? null, assigneeName: owner?.name ?? null })
              }}>
                <option value="">Unassigned</option>
                {members.map(member => <option key={member.id} value={member.id}>{member.name} · {member.email}</option>)}
              </select></label>
              <label>Due date<input type="date" disabled={busy} value={dueDate ?? ''} min="0001-01-01" max="9999-12-31"
                onChange={e => edit(index, { dueDate: e.target.value || null })} /></label>
            </div>}
            <small>Evidence · {item.evidence}</small>
            {!!warnings.length && <div className="orbit-action-warnings">{warnings.map((line, i) => <span key={i}>{line}</span>)}</div>}
          </div>
        })}
      </>}
      {saved && <div className="orbit-actions-saved">
        <strong className="success" role="status">{saved.length} {saved.length === 1 ? 'task' : 'tasks'} {moving ? 'rescheduled' : 'created'}</strong>
        {saved.map((id, index) => <button className="link" key={id} onClick={() => go('tasks', id)}>
          Open {selected[index].title} <ArrowUpRight />
        </button>)}
      </div>}
      {draft && <label>Team update draft
        <textarea readOnly rows={Math.min(6, (selected.length || items.length) + 1)} value={draft} />
        <small>{selected.length ? 'Includes selected tasks only.' : 'Includes all proposals until you select tasks.'} Nothing is sent.</small>
      </label>}
      {draft && <div><button onClick={async()=>{
        try { await navigator.clipboard.writeText(draft); setCopied(true) }
        catch { setError('Select the team update and copy it manually.') }
      }}>{copied ? 'Copied' : 'Copy update'}</button></div>}
      <ErrorNotice>{error}</ErrorNotice>
      {saved ? <div><button onClick={() => { reset(); setText(''); setSource(undefined); setLocal(false) }}>Review more actions</button></div>
        : !!items.length && <div className="between">
          <small>{selected.length} selected · Check each change before applying. Reviews expire after 30 minutes.</small>
          <button className="primary" disabled={busy || !selected.length || selected.some(i => !i.title.trim())} onClick={apply}>
            {busy && <SpinnerGap className="spin" />}Apply selected
          </button>
        </div>}
    </div>}
  </section>
}
