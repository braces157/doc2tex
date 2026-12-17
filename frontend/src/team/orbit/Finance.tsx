import { useState } from 'react'
import { ChartBar, LinkSimple, PencilSimple, Plus, Users } from '@phosphor-icons/react'
import { date } from '../model'
import { ErrorNotice, Pending } from '../shared'
import InvoiceLinks from './InvoiceLinks'
import { Editor } from './WorkEditor'
import type { ProjectProps } from './types'
import { useFocusedItem, useList, useToday, type Item } from './WorkShared'

const kinds = { EXPENSE: 'Expense', ALLOCATION: 'Allocation', SUBSCRIPTION: 'Monthly expense' }
type Kind = keyof typeof kinds
type Cost = Item & {
  kind: Kind; amount: string; category: string; paidBy: string | null
  splitBetween: string[]; invoiceId: string | null; dueDate: string | null
}
type Totals = { allocated: string; spent: string; monthly: string }
export type Report = Totals & {
  costs: Cost[]; categories: Record<string, Totals>
  balances: Record<string, { paid: string; share: string; net: string }>
}

function cents(amount: string) {
  const [whole, fraction = ''] = amount.split('.')
  return BigInt(whole + fraction.padEnd(2, '0'))
}

function money(amount: string | bigint) {
  const value = typeof amount === 'string' ? cents(amount) : amount
  const positive = value < 0n ? -value : value
  return (value < 0n ? '−' : '') + (positive / 100n).toLocaleString('en') + '.' + String(positive % 100n).padStart(2, '0')
}

function blank(kind: Kind): Cost {
  return { kind, title: '', category: '', amount: '', paidBy: null, splitBetween: [], invoiceId: null, dueDate: null, revision: 0, id: '' }
}

export default function Finance(props: ProjectProps) {
  const { members, project, focusId } = props
  const today = useToday()
  const report = useList<Report>(props, 'costs')
  const [filter, setFilter] = useState('ALL')
  const [draft, edit] = useFocusedItem(focusId, report.data?.costs.filter(cost => !cost.invoiceId))
  if (!report.data) return <Pending resource={report} />
  const { allocated, spent, monthly, costs, balances, categories } = report.data
  const remaining = cents(project.budget) - cents(spent)
  const unallocated = cents(project.budget) - cents(allocated)
  const person = (id: string) => members.find(m => m.id === id)?.name ?? 'Former member · ' + id.slice(0, 6)
  const renewals = costs.filter(c => c.kind === 'SUBSCRIPTION' && c.dueDate && c.dueDate <= today)
  const shown = costs.filter(c => filter === 'ALL' || c.kind === filter)
  return <>
    <div className="between">
      <h2>Project budget · {project.currency}</h2>
      <div className="row ow-actions">
        <button onClick={() => edit(blank('ALLOCATION'))}><Plus />Allocation</button>
        <button onClick={() => edit(blank('SUBSCRIPTION'))}><Plus />Monthly expense</button>
        <button className="primary" onClick={() => edit(blank('EXPENSE'))}><Plus />New expense</button>
      </div>
    </div>
    <ErrorNotice retry={report.reload}>{report.error}</ErrorNotice>
    <section className="panel ow-money">
      <div className="ow-summary">
        <div><small>Remaining</small><strong className={remaining < 0n ? 'ow-urgent' : ''}>{money(remaining)}</strong>
          <small>of {money(project.budget)} budget</small></div>
        <div><small>Spent</small><strong>{money(spent)}</strong><small>Includes approved invoices</small></div>
        <div><small>Allocated</small><strong>{money(allocated)}</strong>
          <small className={unallocated < 0n ? 'ow-urgent' : ''}>
            {unallocated < 0n ? money(-unallocated) + ' over budget' : money(unallocated) + ' unallocated'}
          </small></div>
        <div><small>Monthly commitments</small><strong>{money(monthly)}</strong><small>Excluded from spending</small></div>
      </div>
      <progress aria-label="Budget spent" value={Number(cents(spent))} max={Number(cents(project.budget)) || 1} />
    </section>
    {!!renewals.length && <div className="notice row">
      <strong>Renewals due</strong>
      {renewals.map(cost => <button key={cost.id} className="link ow-title" onClick={() => edit(cost)}>
        {cost.title} · {cost.dueDate === today ? 'Today' : 'Overdue ' + date(cost.dueDate)}
      </button>)}
    </div>}
    <section className="panel">
      <div className="between">
        <h2>Entries <small>{shown.length}</small></h2>
        <select aria-label="Filter entries" className="ow-filter" value={filter} onChange={e => setFilter(e.target.value)}>
          <option value="ALL">All entries</option>
          {Object.entries(kinds).map(([kind, name]) => <option key={kind} value={kind}>{name}s</option>)}
        </select>
      </div>
      {!shown.length && <p>No entries here yet. Add an allocation to plan spending or record an expense.</p>}
      {shown.map(cost => <div key={cost.id} className="ow-entry">
        <div>
          <strong>{cost.title}</strong>
          <small>{kinds[cost.kind]} · {cost.category}{cost.dueDate && ' · Due ' + date(cost.dueDate)}</small>
          {cost.paidBy && <small>{person(cost.paidBy)} paid · Split with {cost.splitBetween.map(person).join(', ')}</small>}
          {cost.invoiceId && <small className="success">Approved invoice · Read only</small>}
        </div>
        <b>{money(cost.amount)}{cost.kind === 'SUBSCRIPTION' && '/mo'}</b>
        {cost.invoiceId ? <button className="icon plain" aria-label={'Open invoice ' + cost.title}
          onClick={()=>props.openInvoice(cost.invoiceId!)}><LinkSimple/></button> :
          <button className="icon plain" aria-label={'Edit ' + cost.title} onClick={() => edit(cost)}><PencilSimple /></button>}
      </div>)}
    </section>
    <InvoiceLinks {...props} />
    <section className="panel">
      <h2><ChartBar />Category report · {project.currency}</h2>
      {!costs.length ? <p>Compare the plan and actual spending once entries are added.</p> :
        <div className="ow-scroll">
          <table>
            <thead><tr><th>Category</th><th>Allocated</th><th>Spent</th><th>Left</th><th>Monthly</th></tr></thead>
            <tbody>{Object.entries(categories).map(([category, row]) => {
              const left = cents(row.allocated) - cents(row.spent)
              return <tr key={category}><th>{category}</th><td data-label="Allocated">{money(row.allocated)}</td>
                <td data-label="Spent">{money(row.spent)}</td>
                <td data-label="Left" className={left < 0n ? 'ow-urgent' : ''}>{money(left)}</td>
                <td data-label="Monthly">{money(row.monthly)}</td></tr>
            })}</tbody>
          </table>
        </div>}
    </section>
    <section className="panel">
      <h2><Users />Split balances · {project.currency}</h2>
      {!Object.keys(balances).length ? <p>Choose a payer and participants on an expense to track reimbursements.</p> :
        <div className="ow-scroll">
          <table>
            <thead><tr><th>Member</th><th>Paid</th><th>Share</th><th>Balance</th></tr></thead>
            <tbody>{Object.entries(balances).map(([id, row]) => {
              const net = cents(row.net)
              return <tr key={id}><th>{person(id)}</th><td data-label="Paid">{money(row.paid)}</td>
                <td data-label="Share">{money(row.share)}</td>
                <td data-label="Balance" className={net < 0n ? 'ow-urgent' : 'success'}>
                  {net < 0n ? 'Owes ' + money(-net) : net > 0n ? 'Gets back ' + money(net) : 'Settled'}
                </td></tr>
            })}</tbody>
          </table>
        </div>}
    </section>
    {draft && <Editor context={props} title={(draft.id ? 'Edit ' : 'New ') + kinds[draft.kind].toLowerCase()}
      draft={draft} current={costs.find(cost => cost.id === draft.id)} resource="costs" saved={() => setFilter('ALL')}
      close={() => edit(undefined)}>
      <label>Title<input required maxLength={200} value={draft.title} onChange={e => edit({ ...draft, title: e.target.value })} /></label>
      <label>Category<input required maxLength={80} list="ow-categories" value={draft.category}
        onChange={e => edit({ ...draft, category: e.target.value })} /></label>
      <datalist id="ow-categories">{Object.keys(categories).map(category => <option value={category} key={category} />)}</datalist>
      <div className="ow-pair">
        <label>Amount ({project.currency})<input required inputMode="decimal" maxLength={17} placeholder="0.00"
          pattern="[0-9]{1,14}([.][0-9]{1,2})?" title="Use up to 14 digits and two decimal places"
          value={draft.amount} onChange={e => edit({ ...draft, amount: e.target.value })} /></label>
        <label>{draft.kind === 'SUBSCRIPTION' ? 'Next due date' : 'Due date (optional)'}
          <input type="date" min="0001-01-01" max="9999-12-31" required={draft.kind === 'SUBSCRIPTION'}
            value={draft.dueDate ?? ''} onChange={e => edit({ ...draft, dueDate: e.target.value || null })} />
        </label>
      </div>
      {draft.kind === 'SUBSCRIPTION' && <small>Track a recurring project cost, such as room rental. Orbit never charges you. Record each payment separately and update the next due date.</small>}
      {draft.kind === 'EXPENSE' && <>
        <label>Paid by<select value={draft.paidBy ?? ''} onChange={e => edit({ ...draft, paidBy: e.target.value || null,
          splitBetween: e.target.value ? draft.splitBetween : [] })}>
          <option value="">Project funds · No split</option>
          {draft.paidBy && !members.some(m => m.id === draft.paidBy) && <option value={draft.paidBy}>{person(draft.paidBy)}</option>}
          {members.map(m => <option key={m.id} value={m.id}>{m.name}</option>)}
        </select></label>
        {draft.paidBy && <fieldset className="ow-split">
          <legend>Split equally between</legend>
          <small>Select at least one member. Extra cents go to the first people you select.</small>
          <button type="button" className="link" onClick={() => edit({ ...draft, splitBetween: members.map(m => m.id) })}>Select everyone</button>
          {members.map(m => <label key={m.id} className="ow-check">
            <input type="checkbox" checked={draft.splitBetween.includes(m.id)}
              onChange={e => edit({ ...draft, splitBetween: e.target.checked
                ? [...draft.splitBetween, m.id] : draft.splitBetween.filter(id => id !== m.id) })} />
            <span>{m.name}</span>
          </label>)}
          {!!draft.splitBetween.length && <small>In order · {draft.splitBetween.map(person).join(', ')}</small>}
        </fieldset>}
      </>}
    </Editor>}
  </>
}
