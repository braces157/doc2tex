import { useState } from 'react'
import { CalendarBlank, CaretLeft, CaretRight, Flag, Plus } from '@phosphor-icons/react'
import { date } from '../model'
import { Download, ErrorNotice, Pending } from '../shared'
import { Editor } from './WorkEditor'
import type { Report } from './Finance'
import type { ProjectProps } from './types'
import { dayKey, statuses, useFocusedItem, useList, useToday, type Item, type Task } from './WorkShared'

type ProjectEvent = Item & { eventDate: string; details: string }
type Entry = { id: string; title: string; day: string; kind: string; detail: string; open: () => void }

function localDate(key: string) {
  return new Date(key + 'T12:00:00')
}

export default function Calendar(props: ProjectProps) {
  const events = useList<ProjectEvent[]>(props, 'events')
  const tasks = useList<Task[]>(props, 'tasks')
  const finance = useList<Report>(props, 'costs')
  const [draft, edit] = useFocusedItem(props.focusId, events.data)
  const today = useToday()
  const [chosen, select] = useState<string>()
  const focused = events.data?.find(item => item.id === props.focusId)
  const selected = chosen ?? focused?.eventDate ?? today
  if (!events.data) return <Pending resource={events} />
  if (!tasks.data) return <Pending resource={tasks} />

  const month = localDate(selected)
  month.setDate(1)
  const start = new Date(month)
  start.setDate(1 - (month.getDay() + 6) % 7)
  const cells: string[] = []
  while (start <= month || start.getMonth() === month.getMonth() || cells.length % 7) {
    cells.push(dayKey(start))
    start.setDate(start.getDate() + 1)
  }
  function shift(delta: number) {
    const next = new Date(month)
    next.setMonth(next.getMonth() + delta)
    select(dayKey(next))
  }
  const schedule = new Map<string, Entry[]>()
  function add(entry: Entry) {
    const rows = schedule.get(entry.day) ?? []
    rows.push(entry)
    schedule.set(entry.day, rows)
  }
  for (const event of events.data) {
    add({ ...event, day: event.eventDate, detail: event.details, kind: 'Event', open: () => edit(event) })
  }
  for (const task of tasks.data) {
    if (!task.dueDate) continue
    add({ ...task, day: task.dueDate, kind: task.milestone ? 'Milestone' : 'Task',
      detail: statuses[task.status] + (task.status !== 'DONE' && task.dueDate < today ? ' · Overdue' : ''),
      open: () => props.go('tasks', task.id) })
  }
  for (const cost of finance.data?.costs ?? []) {
    if (cost.kind !== 'SUBSCRIPTION' || !cost.dueDate) continue
    add({ ...cost, day: cost.dueDate, kind: 'Renewal', detail: props.project.currency + ' ' + cost.amount,
      open: () => props.go('finance', cost.id) })
  }
  const entries = schedule.get(selected) ?? []
  const attention = tasks.data.filter(t => t.dueDate && t.dueDate <= today && t.status !== 'DONE')
  return <>
    <div className="between">
      <div className="row">
        <button className="icon" aria-label="Previous month" disabled={selected.startsWith('0001-01')} onClick={() => shift(-1)}><CaretLeft /></button>
        <h2 aria-live="polite">{month.toLocaleDateString('en', { month: 'long', year: 'numeric' })}</h2>
        <button className="icon" aria-label="Next month" disabled={selected.startsWith('9999-12')} onClick={() => shift(1)}><CaretRight /></button>
      </div>
      <div className="row ow-actions">
        <button onClick={() => select(today)}>Today</button>
        <Download api={props.api} path={props.path + '/calendar.ics'} name="orbit.ics">Export iCal</Download>
        <button className="primary" onClick={() => edit({ id: '', title: '', details: '', eventDate: selected, revision: 0 })}>
          <Plus />New event
        </button>
      </div>
    </div>
    <ErrorNotice retry={events.reload}>{events.error}</ErrorNotice>
    <ErrorNotice retry={finance.reload}>{finance.error}</ErrorNotice>
    <ErrorNotice retry={tasks.reload}>{tasks.error}</ErrorNotice>
    <div className="ow-calendar">
      <div className="panel ow-month">
        <div className="ow-week">{['Mon','Tue','Wed','Thu','Fri','Sat','Sun'].map(day => <small key={day}>{day}</small>)}</div>
        <div className="ow-days">
          {cells.map(day => {
            const rows = schedule.get(day) ?? []
            return <button key={day} aria-pressed={day === selected} aria-current={day === today ? 'date' : undefined}
              className={day.slice(0, 7) === selected.slice(0, 7) ? '' : 'ow-outside'} disabled={day < '0001-01-01' || day.length > 10}
              aria-label={date(day) + ', ' + rows.length + ' scheduled'} onClick={() => select(day)}>
              <b>{Number(day.slice(-2))}</b>
              {rows.slice(0, 2).map(entry => <span className={'ow-tag ' + entry.kind} key={entry.id}>{entry.title}</span>)}
              {rows.length > 2 && <small>+{rows.length - 2} more</small>}
              {!!rows.length && <i className="ow-dot" />}
            </button>
          })}
        </div>
        <p className="hint">Export a snapshot of tasks, events and monthly expenses to import into your calendar.</p>
      </div>
      <div className="ow-agenda">
        <section className="panel">
          <h2><CalendarBlank />{date(selected)}</h2>
          {!entries.length && <p>Nothing scheduled for this day.</p>}
          {entries.map(item => <button key={item.id} className="plain ow-agenda-row" onClick={item.open}>
            <small>{item.kind === 'Milestone' && <Flag weight="fill" />}{item.kind}</small>
            <strong>{item.title}</strong>
            {item.detail && <small className="ow-excerpt">{item.detail}</small>}
          </button>)}
        </section>
        {!!attention.length && <section className="panel">
          <h2>Due &amp; overdue</h2>
          {attention.map(task => <button className="plain ow-agenda-row" key={task.id} onClick={() => props.go('tasks', task.id)}>
            <small className="ow-urgent">{task.dueDate === today ? 'Due today' : 'Overdue · ' + date(task.dueDate)}</small>
            <strong>{task.title}</strong>
          </button>)}
        </section>}
      </div>
    </div>
    {draft && <Editor title={draft.id ? 'Edit event' : 'New event'} resource="events" context={props} draft={draft}
      current={events.data.find(row => row.id === draft.id)} close={() => edit(undefined)}
      saved={() => select(draft.eventDate)}>
      <label>Event title<input required maxLength={200} value={draft.title} onChange={e => edit({ ...draft, title: e.target.value })} /></label>
      <label>Date<input required type="date" min="0001-01-01" max="9999-12-31" value={draft.eventDate}
        onChange={e => edit({ ...draft, eventDate: e.target.value })} /></label>
      <label>Details<textarea rows={5} maxLength={5000} value={draft.details} onChange={e => edit({ ...draft, details: e.target.value })} /></label>
    </Editor>}
  </>
}
