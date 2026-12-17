import { useEffect, useRef, useState, type DragEvent } from 'react'
import {
  ArrowClockwise, CaretLeft, CaretRight, FileArrowUp, FileText, MagnifyingGlass,
  Scan, Tray, UploadSimple, Warning,
} from '@phosphor-icons/react'
import { ApiError, message, useResource, type Api } from './api'
import { date, statuses, total, type Invoice, type Page, type Status, type User, type Workspace } from './model'
import { Badge, Download, ErrorNotice, Modal, Pending } from './shared'
import { sampleScan } from './sample'
import { InvoiceView } from './InvoiceView'

const size = 20
const filters = Object.keys(statuses) as Status[]

function poll(page: Page) {
  return page.counts.QUEUED || page.counts.PROCESSING ? 2000 : 20000
}

function InvoiceList({ page, open }: { page: Page; open: (id: string) => void }) {
  return <div className="list">
    <div className="columns" aria-hidden="true">
      <span>Vendor / invoice</span><span>Status</span><span>Assigned to</span>
      <span>Due date</span><span>Amount</span>
    </div>
    {page.items.map(item => <button key={item.id} className="columns record" onClick={() => open(item.id)}>
      <span className="vendor row">
        <span className="file-icon"><FileText weight="duotone" /></span>
        <span><strong>{item.vendor || item.filename}</strong>
          <small>{item.invoiceNumber || (item.vendor ? item.filename : date(item.createdAt, true))}</small>
          {item.duplicateId && <small className="duplicate"><Warning />Possible duplicate</small>}
          {item.paymentChanged && <small className="duplicate"><Warning />Payment details changed</small>}
          {item.status === 'FAILED' && item.error && <small className="duplicate">{item.error}</small>}
        </span>
      </span>
      <Badge status={item.status} />
      <span className="submitter">{item.submitterName}</span>
      <span className="due">{date(item.dueDate)}</span>
      <strong>{total(item)}</strong><CaretRight />
    </button>)}
  </div>
}

function Upload({ api, path, close, opened }: {
  api: Api; path: string; close: () => void; opened: (id: string, duplicate: boolean) => void
}) {
  const input = useRef<HTMLInputElement>(null)
  const [busy, setBusy] = useState(false)
  const [dragging, setDragging] = useState(false)
  const [error, setError] = useState('')
  async function upload(file?: File) {
    if (busy) return
    setBusy(true)
    setError('')
    try {
      const source = file ?? await sampleScan()
      if (!/\.(pdf|png|jpe?g|txt|md)$/i.test(source.name) || source.size > 10 * 1024 * 1024 || !source.size) {
        throw new ApiError(400, 'Choose a nonempty PDF, PNG, JPG, TXT or MD file up to 10 MB.')
      }
      const data = new FormData()
      data.append('file', source)
      const result = await api.write<{ item: Invoice; duplicate: boolean }>(path, data)
      opened(result.item.id, result.duplicate)
    } catch (e) {
      setError(message(e))
      setBusy(false)
    }
  }
  function drop(event: DragEvent) {
    event.preventDefault()
    setDragging(false)
    const files = event.dataTransfer.files
    if (files.length !== 1) setError('Drop one invoice at a time.')
    else void upload(files[0])
  }
  return <Modal busy={busy} title="Upload invoice" close={close}>
    <input hidden type="file" aria-label="Invoice file" ref={input} accept=".pdf,.png,.jpg,.jpeg,.txt,.md"
      onChange={event => {
        const file = event.target.files?.[0]
        if (file) void upload(file)
        event.target.value = ''
      }} />
    <button className={'drop' + (dragging ? ' dragging' : '')} disabled={busy}
      onDragOver={event => { event.preventDefault(); setDragging(true) }} onDrop={drop}
      onDragLeave={() => setDragging(false)} onClick={() => input.current?.click()}>
      <FileArrowUp weight="duotone" size={40} />
      {busy ? 'Uploading…' : 'Choose a file or drop it here'}
      <small>PDF, PNG, JPG, TXT or MD · Up to 10 MB</small>
    </button>
    <ErrorNotice>{error}</ErrorNotice>
    <button disabled={busy} className="sample" onClick={() => upload()}><Scan />Upload sample scan</button>
    <p className="hint">The sample adds a Northwind Supplies invoice to this workspace.</p>
  </Modal>
}

type Filter = { query: string; status: Status | 'ALL'; page: number }
const initialFilter: Filter = { query: '', status: 'ALL', page: 0 }

function Results({ api, path, open, upload, filter, change }: {
  api: Api; path: string; open: (id: string) => void; upload: () => void
  filter: Filter; change: (filter: Filter) => void
}) {
  const { query, status, page } = filter
  const [search, setSearch] = useState(query.trim())
  useEffect(() => {
    const timer = setTimeout(() => setSearch(query.trim()), 280)
    return () => clearTimeout(timer)
  }, [query])
  const params = new URLSearchParams({ query: search, status, page: String(page), size: String(size) })
  const resource = useResource<Page>(api, path + '?' + params, poll)
  const result = resource.data
  const sum = result && filters.reduce((n, key) => n + result.counts[key], 0)

  return <section className="panel results">
    <div className="row toolbar">
      <label className="search"><MagnifyingGlass />
        <input aria-label="Search invoices" placeholder="Search invoices" type="search" maxLength={160} value={query}
          onChange={event => change({ ...filter, query: event.target.value, page: 0 })} />
      </label>
      <button className="icon" aria-label="Refresh invoices" title="Refresh invoices" onClick={resource.reload}><ArrowClockwise /></button>
    </div>
    <div className="filters" role="group" aria-label="Filter by status">
      {(['ALL', ...filters] as const).map(key =>
        <button key={key} aria-pressed={key === status} onClick={() => change({ ...filter, status: key, page: 0 })}>
          {key === 'ALL' ? 'All' : statuses[key]}<span>{key === 'ALL' ? sum : result?.counts[key]}</span>
        </button>)}
    </div>
    {!result ? <Pending resource={resource} /> : result.items.length ? <InvoiceList page={result} open={open} />
      : <div className="empty">
        <div className="empty-icon"><Tray weight="duotone" /></div>
        {query || status !== 'ALL' || page ? <>
          <h2>No matching invoices</h2>
          <button onClick={() => { setSearch(''); change(initialFilter) }}>Clear filters</button>
        </> : <>
          <h2>Your inbox is ready</h2>
          <p>Upload your first invoice to check the extracted fields and send it for review.</p>
          <button onClick={upload}><FileArrowUp />Choose a file or sample scan</button>
        </>}
      </div>}
    {result && (page > 0 || result.total > 0) && <footer className="between">
      <small role="status">{result.items.length ? page * size + 1 : 0}–{page * size + result.items.length} of {result.total} invoices</small>
      <div className="row">
        <button className="icon" aria-label="Previous page" disabled={!page} onClick={() => change({ ...filter, page: page - 1 })}><CaretLeft /></button>
        <button className="icon" aria-label="Next page" disabled={(page + 1) * size >= result.total} onClick={() => change({ ...filter, page: page + 1 })}><CaretRight /></button>
      </div>
    </footer>}
  </section>
}

export type InvoiceScreen = 'inbox' | { id: string; duplicate: boolean }

export function Inbox({ api, workspace, user, view, setView }: {
  api: Api; workspace: Workspace; user: User; view: InvoiceScreen; setView: (screen: InvoiceScreen) => void
}) {
  const path = 'workspaces/' + workspace.id + '/invoices'
  const [uploading, setUploading] = useState(false)
  const [filter, change] = useState(initialFilter)
  function open(id: string, duplicate = false) {
    setUploading(false)
    setView({ id, duplicate })
    window.scrollTo(0, 0)
  }

  if (view !== 'inbox') return <InvoiceView key={view.id} api={api} user={user} role={workspace.role}
    path={path + '/' + view.id} duplicate={view.duplicate} open={open} back={() => setView('inbox')} />

  return <>
    <div className="between heading">
      <div><h1>Invoice inbox</h1><p>Check extracted details and track reviews in {workspace.name}.</p></div>
      <div className="row actions">
        <Download api={api} path={path + '/approved.csv'} name="approved.csv">Approved CSV</Download>
        <button className="primary" onClick={() => setUploading(true)}><UploadSimple />Upload invoice</button>
      </div>
    </div>
    <Results api={api} path={path} open={open} upload={() => setUploading(true)} filter={filter} change={change} />
    {uploading && <Upload api={api} path={path} close={() => setUploading(false)} opened={open} />}
  </>
}
