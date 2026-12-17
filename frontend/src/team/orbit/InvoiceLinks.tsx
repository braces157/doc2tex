import { useEffect, useState } from 'react'
import { LinkSimple, LinkBreak, Receipt } from '@phosphor-icons/react'
import { message } from '../api'
import { ErrorNotice } from '../shared'
import { label, total } from '../model'
import type { ProjectProps } from './types'

type Bill = { id: string; title: string; amount: string; currency: string; status: string; linked: boolean }

export function InvoiceLinks({ api, path, project, workspace, refresh, version, openInvoice }: ProjectProps) {
  const [bills, setBills] = useState<Bill[]>([])
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const [chosen, setChosen] = useState('')
  const [attempt, setAttempt] = useState(0)
  useEffect(() => {
    const controller = new AbortController()
    void api.get<Bill[]>(path + '/bills', controller.signal).then(items => {
      if (!controller.signal.aborted) setBills(items)
    }).catch(e => { if (!controller.signal.aborted) setError(message(e)) })
    return () => controller.abort()
  }, [api, path, attempt, version])
  async function change(id: string, remove = false) {
    if (busy || !id) return
    setError('')
    setBusy(true)
    try {
      await api.write(path + '/bills/' + id, undefined, remove ? 'DELETE' : 'POST')
      setChosen('')
      setAttempt(n => n + 1)
      refresh()
    } catch (e) { setError(message(e)) }
    finally { setBusy(false) }
  }
  const linked = bills.filter(b => b.linked)
  const available = bills.filter(b => !b.linked && b.currency === project.currency)
  const manage = workspace.role !== 'SUBMITTER'
  return <section className="panel orbit-bills">
    <div className="between"><h2><Receipt />Project invoices</h2>
      <button onClick={() => setAttempt(n => n + 1)}>Refresh invoices</button>
    </div>
    <p>Link an invoice from the workspace inbox. Approval records it once as an expense. Unlinking removes only the expense.</p>
    {manage ? <div className="row">
      <select value={chosen} aria-label="Workspace invoice" onChange={e => setChosen(e.target.value)}>
        <option value="">{available.length ? 'Choose an invoice' : 'No available invoices in ' + project.currency}</option>
        {available.map(b => <option key={b.id} value={b.id}>{b.title} · {total(b)} · {label(b.status)}</option>)}
      </select>
      <button disabled={busy || !chosen} onClick={() => change(chosen)}><LinkSimple />Link invoice</button>
    </div> : <p>Ask an owner or reviewer to link an invoice.</p>}
    <ErrorNotice>{error}</ErrorNotice>
    {linked.map(b => <div key={b.id} className="between orbit-linked">
      <div><button className="link" onClick={()=>openInvoice(b.id)}>{b.title}</button><small>{label(b.status)} · {total(b)}</small></div>
      {manage && <button disabled={busy} onClick={() => change(b.id, true)}><LinkBreak />Unlink</button>}
    </div>)}
  </section>
}
export default InvoiceLinks
