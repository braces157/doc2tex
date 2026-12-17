import { useEffect, useRef, useState } from 'react'
import { ArrowClockwise, CalendarBlank, CaretDown, CaretRight, CheckCircle, Circle, FileDoc, FilePdf,
  FileText, MagnifyingGlass, Plus, Tray, UploadSimple, Users, X } from '@phosphor-icons/react'
import { toast } from 'sonner'
import { type Job, jobTitle } from './api'
import { addToInbox, downloadInboxFile, listInbox, pageSize, saveItem, statusLabel, type InboxFilter, type InboxItem, type InboxPage } from './inboxApi'
import { InboxEditor } from './InboxEditor'
import { Button } from './components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from './components/ui/dialog'
import { DropdownMenu, DropdownMenuContent, DropdownMenuItem, DropdownMenuLabel, DropdownMenuTrigger } from './components/ui/dropdown-menu'
import './inbox.css'

const filters = [
  ['ALL', 'All', 'all'], ['OPEN', 'Open', 'open'], ['OVERDUE', 'Overdue', 'overdue'],
  ['DUE_SOON', 'Next 7 days', 'dueSoon'], ['DONE', 'Done', 'done'],
] as const
const initial = { query: '', filter: 'ALL' as InboxFilter, page: 0 }
const shortDate = new Intl.DateTimeFormat(undefined, { month: 'short', day: 'numeric', year: 'numeric', timeZone: 'UTC' })
type Source = File | { name: string; url: string }

async function importSource(source: Source) {
  if (source instanceof File) return addToInbox(source)
  const response = await fetch(source.url)
  if (!response.ok) throw new Error('Could not load this conversion. Check that it is still available.')
  return addToInbox(new File([await response.blob()], source.name))
}

function Highlight({ text, query }: { text: string; query: string }) {
  if (!query) return text
  const index = text.toLowerCase().indexOf(query.toLowerCase())
  return index < 0 ? text : <>{text.slice(0, index)}<mark>{text.slice(index, index + query.length)}</mark>{text.slice(index + query.length)}</>
}

function DocumentRow({ item, today, query, onEdit, onToggle, disabled }: {
  item: InboxItem; today: string; query: string; onEdit: () => void; onToggle: () => void; disabled: boolean
}) {
  const done = item.status === 'DONE'
  const late = !done && item.dueDate && item.dueDate < today
  const extension = item.filename.split('.').pop()?.toLowerCase()
  const Icon = extension === 'pdf' ? FilePdf : extension === 'docx' ? FileDoc : FileText
  const secondary = query ? item.snippet : item.notes || item.snippet || 'No selectable text'
  return <li className="inbox-row">
    <button className="inbox-check" data-done={done} aria-label={`${done ? 'Reopen' : 'Mark done'} ${item.title}`} disabled={disabled} onClick={onToggle}>
      {done ? <CheckCircle size={21} weight="fill" /> : <Circle size={21} />}
    </button>
    <button className="inbox-open" disabled={disabled} onClick={onEdit} aria-label={`Open ${item.title}`}>
      <Icon size={28} data-extension={extension} weight="duotone" />
      <span className="inbox-summary">
        <strong><Highlight text={item.title} query={query} /></strong>
        <small><Highlight text={secondary} query={query} /></small>
      </span>
      <span className="inbox-state" data-status={item.status}>{statusLabel[item.status]}</span>
      <span className="inbox-due" data-late={late || undefined}>
        {item.dueDate ? <><CalendarBlank size={15} /><time dateTime={item.dueDate}>
          {late && 'Overdue · '}{item.dueDate === today ? 'Today' : shortDate.format(new Date(item.dueDate))}
        </time></> : 'No due date'}
      </span>
      <CaretRight size={15} />
    </button>
  </li>
}

export default function DocumentInbox({ history }: { history: Job[] }) {
  const fileInput = useRef<HTMLInputElement>(null)
  const [request, setRequest] = useState(initial)
  const [loaded, setLoaded] = useState<{ request: typeof initial; data?: InboxPage; error?: string }>()
  const [editing, setEditing] = useState<InboxItem>()
  const [updating, setUpdating] = useState(false)
  const [dragging, setDragging] = useState(false)
  const [teamOpen, setTeamOpen] = useState(false)
  const [progress, setProgress] = useState('')
  const [issues, setIssues] = useState<string[]>([])
  const { filter, page, query } = request
  const current = loaded?.request === request ? loaded : undefined
  const results = current?.data
  const counts = loaded?.data?.counts
  const recent = history.filter(job => !job.deletionPending && job.status === 'COMPLETED').slice(0, 10)
  const refresh = () => setRequest(previous => ({ ...previous }))

  useEffect(() => {
    const controller = new AbortController()
    const timer = setTimeout(() => {
      void listInbox(request.query.trim(), request.filter, request.page, controller.signal).then(data => {
        if (controller.signal.aborted) return
        if (!data.items.length && request.page > 0) {
          setRequest({ ...request, page: Math.max(0, Math.ceil(data.total / pageSize) - 1) })
        } else setLoaded({ request, data })
      }).catch((error: Error) => {
        if (!controller.signal.aborted) setLoaded({ request, error: error.message })
      })
    }, request.query ? 220 : 0)
    return () => { clearTimeout(timer); controller.abort() }
  }, [request])

  const importFiles = async (sources: Source[]) => {
    setDragging(false)
    if (!sources.length || progress) return
    if (sources.length > 20) { setIssues(['Choose up to 20 files at a time.']); return }
    const failures: string[] = []
    let added = 0
    let duplicates = 0
    for (const [index, source] of sources.entries()) {
      setProgress(`${index + 1} of ${sources.length} · ${source.name}`)
      try {
        const { item, duplicate } = await importSource(source)
        if (duplicate) duplicates++
        else added++
        if (sources.length === 1) setEditing(item)
      } catch (failure) {
        failures.push(`${source.name} — ${failure instanceof Error ? failure.message : 'Import failed.'}`)
      }
    }
    setProgress('')
    setIssues(failures)
    if (added || duplicates) {
      toast.success([added && `${added} added`, duplicates && `${duplicates} already in inbox`].filter(Boolean).join(' · '))
      setRequest({ ...initial })
    }
  }

  const toggleDone = async (item: InboxItem) => {
    setUpdating(true)
    try {
      await saveItem(item, { title: item.title, notes: item.notes, dueDate: item.dueDate,
        status: item.status === 'DONE' ? 'IN_PROGRESS' : 'DONE' })
      toast.success(item.status === 'DONE' ? 'Document reopened' : 'Marked as done')
    } catch (failure) { toast.error(failure instanceof Error ? failure.message : 'Failed to change status.') }
    finally { setUpdating(false); refresh() }
  }

  return <section className="inbox" aria-label="Document inbox"
    onDragOver={event => { if (event.dataTransfer.types.includes('Files')) { event.preventDefault(); setDragging(true) } }}
    onDragLeave={event => { if (!event.currentTarget.contains(event.relatedTarget as Node | null)) setDragging(false) }}
    onDrop={event => { event.preventDefault(); void importFiles(Array.from(event.dataTransfer.files)) }}>
    <div className="ui-intro">
      <div><h1>Document inbox</h1><p>Search inside files and track upcoming deadlines.</p></div>
      <div className="inbox-buttons">
        {recent.length > 0 && <DropdownMenu><DropdownMenuTrigger asChild>
          <Button variant="outline">From conversions<CaretDown /></Button>
        </DropdownMenuTrigger><DropdownMenuContent align="end" className="inbox-recent">
          <DropdownMenuLabel>Copy from recent conversions</DropdownMenuLabel>
          {recent.map(job => <div key={job.id}>
            <DropdownMenuItem onSelect={() => void importFiles([{ name: job.filename, url: `/api/jobs/${job.id}/original` }])}>
              <FileDoc /><span>{jobTitle(job)} · Original</span>
            </DropdownMenuItem>
            {job.previewStatus === 'READY' && <DropdownMenuItem onSelect={() => void importFiles([{
              name: job.filename.replace(/\.docx$/i, '.pdf'), url: `/api/jobs/${job.id}/preview?r=${job.revision}`,
            }])}><FilePdf /><span>{jobTitle(job)} · Saved PDF</span></DropdownMenuItem>}
          </div>)}
        </DropdownMenuContent></DropdownMenu>}
        <Button onClick={() => fileInput.current?.click()}><Plus weight="bold" />Add files</Button>
        <input ref={fileInput} hidden type="file" multiple aria-label="Add inbox files" accept=".pdf,.docx,.txt,.md"
          onChange={event => { void importFiles(Array.from(event.target.files ?? [])); event.target.value = '' }} />
      </div>
    </div>
    {issues.length > 0 && <div role="alert" className="inbox-issues">
      <div>{issues.map((issue, index) => <p key={index}>{issue}</p>)}</div>
      <Button size="icon-sm" variant="ghost" aria-label="Dismiss import errors" onClick={() => setIssues([])}><X /></Button>
    </div>}
    <div className="inbox-panel">
      <div className="inbox-tools">
        <div className="inbox-filters" role="group" aria-label="Filter inbox">
          {filters.map(([id, label, key]) => <button key={id} aria-pressed={filter === id}
            onClick={() => setRequest({ ...request, filter: id, page: 0 })}>{label}<span>{counts?.[key] ?? '–'}</span></button>)}
        </div>
        <label className="inbox-search"><MagnifyingGlass size={17} /><input type="search" aria-label="Search inbox"
          placeholder="Search files, notes and text" maxLength={160} value={query}
          onChange={e => setRequest({ ...request, query: e.target.value, page: 0 })} /></label>
        <Button variant="ghost" size="icon" onClick={refresh} aria-label="Refresh inbox"><ArrowClockwise /></Button>
      </div>
      <div className="inbox-results" aria-busy={!current}>
        {!current && <p role="status">Loading documents…</p>}
        {current?.error && <div role="alert"><p>{current.error}</p><Button variant="outline" onClick={refresh}>Retry</Button></div>}
        {results && (results.items.length > 0 ? <>
          <ul>{results.items.map(item => <DocumentRow key={item.id} item={item} today={results.today}
            disabled={updating} query={query.trim()} onEdit={() => setEditing(item)} onToggle={() => void toggleDone(item)} />)}</ul>
          <div className="inbox-pages"><span role="status">{page * pageSize + 1}–{page * pageSize + results.items.length} of {results.total}</span>
            {results.total > pageSize && <>
              <Button variant="outline" size="sm" disabled={!page} onClick={() => setRequest({ ...request, page: page - 1 })}>Previous</Button>
              <Button variant="outline" size="sm" disabled={(page + 1) * pageSize >= results.total}
                onClick={() => setRequest({ ...request, page: page + 1 })}>Next</Button>
            </>}
          </div>
        </> : results.counts.all === 0 && !query && filter === 'ALL' ?
          <button className="inbox-empty" onClick={() => fileInput.current?.click()}>
            <Tray size={46} weight="duotone" />
            <strong>Drop files here or choose files</strong>
            <span>Start with a bill, contract or receipt. You can add a deadline and notes after import.</span>
          </button> :
          <div className="inbox-empty"><MagnifyingGlass size={30} /><strong>No matching documents</strong>
            <Button variant="outline" onClick={() => setRequest({ ...initial })}>Clear filters</Button>
          </div>)}
      </div>
    </div>
    <div className="inbox-hint">
      <p>PDF, DOCX, TXT or MD · Up to 20 files, 20 MB each · Stored on this machine</p>
      <Button variant="outline" size="sm" onClick={() => setTeamOpen(true)}><Users />Orbit team workspace</Button>
      {!!counts?.open && <Button variant="outline" size="sm" onClick={() => void downloadInboxFile()
        .then(() => toast.success('Import deadlines.ics into your calendar. Later changes stay in the inbox.'))
        .catch((e: Error) => toast.error(e.message))}>
        <CalendarBlank />Export all open deadlines (.ics)
      </Button>}
    </div>
    {teamOpen && <Dialog open onOpenChange={setTeamOpen}>
      <DialogContent>
        <DialogHeader>
          <DialogTitle>Orbit team workspace</DialogTitle>
          <DialogDescription>Plan projects, share files and review invoices with your team. Your private inbox stays separate. Only files you upload in Orbit are shared.</DialogDescription>
        </DialogHeader>
        <p>With Docker running, start Orbit from the project folder using <code>node team/start.mjs</code>.</p>
        <Button asChild><a href="http://127.0.0.1:8090/" target="_blank" rel="noopener noreferrer">Open Orbit</a></Button>
      </DialogContent>
    </Dialog>}
    {dragging && <div className="inbox-drop"><UploadSimple size={34} />Drop to add files</div>}
    {progress && <Dialog open><DialogContent showCloseButton={false} className="inbox-progress">
      <DialogHeader><DialogTitle>Adding files</DialogTitle><DialogDescription role="status">{progress}</DialogDescription></DialogHeader>
    </DialogContent></Dialog>}
    {editing && <InboxEditor item={editing} onClose={() => { setEditing(undefined); refresh() }} />}
  </section>
}
