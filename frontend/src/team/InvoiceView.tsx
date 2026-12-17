import { lazy, Suspense, useEffect, useState, type FormEvent } from 'react'
import {
  ArrowClockwise, ArrowLeft, ArrowRight, Check, CheckCircle, ClockCounterClockwise,
  FileText, FloppyDisk, PaperPlaneTilt, SpinnerGap, Warning, X,
} from '@phosphor-icons/react'
import { ApiError, message, useResource, type Api } from './api'
import { date, label, permission, processing, total, type Detail, type Role, type User } from './model'
import { Badge, Download, ErrorNotice, Pending } from './shared'

const PdfSource = lazy(() => import('./PdfSource'))

function poll(item: Detail) {
  return processing(item.status) ? 1800 : 0
}

function ScanPreview({ api, path, name }: { api: Api; path: string; name: string }) {
  const [source, setSource] = useState('')
  const [failed, setFailed] = useState(false)
  useEffect(() => {
    const controller = new AbortController()
    let url: string
    api.file(path, controller.signal).then(blob => {
      if (controller.signal.aborted) return
      url = URL.createObjectURL(blob)
      setSource(url)
    }).catch(() => { if (!controller.signal.aborted) setFailed(true) })
    return () => {
      controller.abort()
      if (url) URL.revokeObjectURL(url)
    }
  }, [api, path])
  if (failed) return <p>Preview unavailable. Download the original to check this invoice.</p>
  return source ? <img src={source} alt={name} onError={() => setFailed(true)} /> : <p role="status">Loading scan…</p>
}

function Source({ api, item, path }: { api: Api; item: Detail; path: string }) {
  const image = /\.(png|jpe?g)$/i.test(item.filename)
  const pdf = /\.pdf$/i.test(item.filename)
  const [scan, setScan] = useState(image || pdf)
  return <section className="panel source">
    <div className="between">
      <h2><FileText />Source document</h2>
      <Download api={api} path={path} name={item.filename}>Original</Download>
    </div>
    <p className="hint">{item.filename}{item.method && ' · ' + item.method}</p>
    {item.method?.includes('PARTIAL') && <p className="notice">Some text or pages could not be read. Check the full original before review.</p>}
    {item.method?.includes('+AI') && <p className="hint">Local AI suggested missing identity details. Check them against the source.</p>}
    {(image || pdf) && <div className="row">
      <button aria-pressed={scan} onClick={() => setScan(true)}>{pdf ? 'PDF' : 'Scan'}</button>
      <button aria-pressed={!scan} onClick={() => setScan(false)}>Extracted text</button>
    </div>}
    <div className="preview">{!scan ? <pre>{item.text || (processing(item.status) ? 'Extracting text…' : 'No source text available.')}</pre>
      : pdf ? <Suspense fallback={<p>Loading PDF…</p>}><PdfSource api={api} path={path} /></Suspense>
      : <ScanPreview api={api} path={path} name={item.filename} />}</div>
  </section>
}

function Timeline({ api, path, item }: { api: Api; path: string; item: Detail }) {
  return <section className="panel history">
    <div className="between">
      <h2><ClockCounterClockwise />Activity</h2>
      <Download api={api} path={path + '/audit.json'} name={`audit-${item.id}.json`}>Audit record</Download>
    </div>
    <ol>{item.events.map((event, index) => <li key={index}>
      <strong>{label(event.action)}</strong> · {event.actor}
      <small>{date(event.at, true)}</small>
      {event.comment && <p>{event.comment}</p>}
      {['EXTRACTED', 'EDITED'].includes(event.action) && <small>{[event.fields.vendor,
        event.fields.invoiceNumber, [event.fields.currency, event.fields.amount].filter(Boolean).join(' '),
        event.fields.dueDate].filter(Boolean).join(' · ')}</small>}
    </li>)}</ol>
    {!item.events.length && <p>No activity recorded yet.</p>}
  </section>
}

const fields = [
  { key: 'vendor', name: 'Vendor', maxLength: 160 },
  { key: 'invoiceNumber', name: 'Invoice number', maxLength: 80 },
  { key: 'dueDate', name: 'Due date', type: 'date' },
  { key: 'amount', name: 'Amount', inputMode: 'decimal', pattern: '[0-9]{1,14}([.][0-9]{1,2})?', title: 'Use a decimal point and up to two decimal places' },
  { key: 'currency', name: 'Currency', pattern: '[a-zA-Z]{3}', maxLength: 3, title: 'Three-letter code, e.g. USD' },
] as const

type Action = 'save' | 'submit' | 'approve' | 'reject' | 'retry' | 'claim'

function values(form: HTMLFormElement) {
  const data = new FormData(form)
  return Object.fromEntries(fields.map(({ key }) => {
    const value = String(data.get(key) ?? '').trim()
    if (!value) return [key, null]
    return [key, key === 'currency' ? value.toUpperCase() : value]
  }))
}

function Document({ api, initial, user, role, path, duplicate, open, reload }: {
  api: Api; initial: Detail; user: User; role: Role; path: string; duplicate: boolean
  open: (id: string) => void; reload: () => void
}) {
  const [updated, setUpdated] = useState<Detail>()
  const [error, setError] = useState('')
  const [conflict, setConflict] = useState(false)
  const [busy, setBusy] = useState<Action>()
  const [saved, setSaved] = useState(false)
  const item = updated ?? initial
  const mode = permission(item, user, role)
  const edit = mode === 'edit'
  const review = mode === 'review'
  const match = item.duplicateId
  const working = processing(item.status)

  async function act(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (busy) return
    const form = event.currentTarget
    const action = ((event.nativeEvent as SubmitEvent).submitter as HTMLButtonElement)?.value as Action
    if (!action) return
    setBusy(action)
    setError('')
    setSaved(false)
    setConflict(false)
    try {
      let revision = item.revision
      if (edit) {
        const draft = values(form)
        if (action === 'submit' && Object.values(draft).includes(null)) {
          setError('Complete all five fields before submitting for review.')
          return
        }
        if (action === 'save' || fields.some(({ key }) => draft[key] !== item[key])) {
          const result = await api.write<Detail>(path, { revision, ...draft }, 'PUT')
          setUpdated(result)
          revision = result.revision
        }
        if (action === 'save') {
          setSaved(true)
          return
        }
      }
      const comment = String(new FormData(form).get('comment') ?? '').trim()
      if (action === 'reject' && !comment) {
        setError('Explain what needs to change before rejecting this invoice.')
        return
      }
      const result = await api.write<Detail>(path + '/' + action, review ? { revision, comment } : { revision })
      if (action === 'retry') reload()
      else setUpdated(result)
    } catch (e) {
      setConflict(e instanceof ApiError && e.status === 409)
      setError(message(e))
    } finally {
      setBusy(undefined)
    }
  }

  return <>
    <div className="heading">
      <div className="row title"><h1>{item.vendor || item.filename}</h1><Badge status={item.status} /></div>
      <p>Assigned to {item.submitterName} · {date(item.createdAt, true)}</p>
    </div>
    {(match || duplicate) && <div className="notice row"><Warning size={21} />
      <span>Possible duplicate. Check the existing invoice before submitting.</span>
      {match && <button onClick={() => open(match)}>View match<ArrowRight /></button>}
    </div>}
    {item.paymentChanged && <div className="notice row"><Warning size={21} />
      <span><strong>Payment details changed.</strong> The source showed {total({ amount: item.extractedAmount, currency: item.extractedCurrency })}.
        {' '}The saved amount is {total(item)}. {item.status !== 'APPROVED' && 'Approval requires a reason.'}</span>
    </div>}
    <div className="detail">
      <Source path={path + '/original'} api={api} item={item} />
      <section className="panel editor">
        <div className="between"><h2>Invoice details</h2><small>Revision {item.revision}</small></div>
        {working ? <p role="status" className="row"><SpinnerGap className="spin" />Extracting invoice fields…</p> :
          <form onSubmit={act} onInput={() => setSaved(false)}>
            {item.error && <ErrorNotice>{item.error}</ErrorNotice>}
            {mode === 'claim' && <p className="notice">The uploader left this workspace. Take over to continue. Another reviewer must decide.</p>}
            {item.status === 'REJECTED' && <div className="notice">See the review notes in Activity before resubmitting.</div>}
            {item.status !== 'FAILED' && <>
              {edit && <p className="hint">Check each field against the source before submitting.</p>}
              <div className="fields" key={item.revision}>
                {fields.map(({ key, name, ...props }) => <label key={key}>
                  {name}
                  <input name={key} {...props} aria-label={name} aria-describedby={item.evidence[key] ? key + '-source' : undefined}
                    readOnly={!edit || !!busy} defaultValue={item[key] ?? ''}
                    placeholder={edit ? key === 'currency' ? 'USD' : 'Enter ' + name.toLowerCase() : '—'} />
                  {item.evidence[key] && <small id={key + '-source'} className="evidence">{item.evidence[key]}</small>}
                </label>)}
              </div>
            </>}
            {review && <label>Decision reason
              <textarea name="comment" maxLength={1000} readOnly={!!busy} rows={3}
                placeholder={item.paymentChanged ? 'Explain your decision' : 'Required for rejection'} />
            </label>}
            {mode === 'read' && item.status === 'IN_REVIEW' &&
              <p className="notice">Awaiting a decision from a reviewer or owner other than the uploader.</p>}
            {mode === 'read' && ['DRAFT', 'REJECTED', 'FAILED'].includes(item.status) &&
              <p className="hint">Only the uploader can update this invoice.</p>}
            {saved && <div className="row success" role="status"><CheckCircle />Draft saved</div>}
            <ErrorNotice>{error}</ErrorNotice>
            {conflict && <div className="notice">
              Your changes are still here. Reloading discards unsaved edits.
              <button type="button" onClick={reload}>Reload latest version</button>
            </div>}
            {mode !== 'read' && <div className="row actions">
              {edit && <>
                <button disabled={!!busy} value="save"><FloppyDisk />Save draft</button>
                <button disabled={!!busy} value="submit" className="primary"><PaperPlaneTilt />Submit for review</button>
              </>}
              {review && <>
                <button disabled={!!busy} value="reject" className="reject"><X />Reject</button>
                <button disabled={!!busy} value="approve" className="primary"><Check />Approve</button>
              </>}
              {mode === 'retry' && <button disabled={!!busy} value="retry"><ArrowClockwise />Retry extraction</button>}
              {mode === 'claim' && <button disabled={!!busy} value="claim" className="primary">Take over invoice</button>}
            </div>}
          </form>}
      </section>
      <Timeline api={api} path={path} item={item} />
    </div>
  </>
}

export function InvoiceView(props: {
  api: Api; path: string; user: User; role: Role; duplicate: boolean
  open: (id: string) => void; back: () => void
}) {
  const resource = useResource<Detail>(props.api, props.path, poll)
  return <>
    <button className="plain back" onClick={props.back}><ArrowLeft />Back to inbox</button>
    {resource.data ? <Document {...props} initial={resource.data} reload={resource.reload} />
      : <Pending resource={resource} />}
  </>
}
