import { useState } from 'react'
import { ArrowClockwise, CalendarBlank, ChatCircle, CheckCircle, Flag, Kanban, ListBullets, Plus } from '@phosphor-icons/react'
import { date } from '../model'
import { message } from '../api'
import { ErrorNotice, Pending } from '../shared'
import { statuses, useFocusedItem, useList, useToday, type Task } from './WorkShared'
import { Editor } from './WorkEditor'
import { sourceTag, type ProjectProps } from './types'

const lanes = Object.keys(statuses) as Task['status'][]

function newTask(status: Task['status']): Task {
  return { id: '', revision: 0, title: '', description: '', assigneeId: null, dueDate: null,
    milestone: false, dependsOn: null, status, repeatDays: 0 }
}

export default function WorkBoard(props: ProjectProps) {
  const { api, path, go, members, user, focusId, refresh } = props
  const list = useList<Task[]>(props, 'tasks')
  const [draft, edit] = useFocusedItem(focusId, list.data)
  const [timeline, setTimeline] = useState(false)
  const [filter, setFilter] = useState('all')
  const [saving, setSaving] = useState('')
  const [error, setError] = useState('')
  const [target, setTarget] = useState('')
  const today = useToday()
  if (!list.data) return <Pending resource={list} />
  const tasks = list.data
  const byId = new Map(tasks.map(t => [t.id, t]))
  const people = new Map(members.map(m => [m.id, m.name]))
  const due = tasks.filter(t => t.status !== 'DONE' && t.dueDate && t.dueDate <= today)
  const late = due.filter(t => t.dueDate !== today)
  const done = tasks.filter(t => t.status === 'DONE').length
  const shown = tasks.filter(t => {
    if (filter === 'mine') return t.assigneeId === user.id
    if (filter === 'due') return due.includes(t)
    if (filter === 'milestone') return t.milestone
    return true
  })

  async function move(task: Task, status: Task['status']) {
    if (saving || task.status === status) return
    setSaving(task.id)
    setError('')
    try {
      const { id, ...input } = task
      await api.write(path + '/tasks/' + id, { ...input, status }, 'PUT')
      refresh()
    } catch (e) {
      setError(message(e))
    } finally {
      setSaving('')
    }
  }

  function card(task: Task) {
    const source = task.description.match(sourceTag)
    const description = task.description.replace(sourceTag, '').trim()
    const parent = task.dependsOn && byId.get(task.dependsOn)
    const blocked = parent && parent.status !== 'DONE'
    const urgent = task.dueDate && task.status !== 'DONE' && task.dueDate <= today
    return <article className={'ow-card ' + task.status} key={task.id}
      draggable={!saving} onDragStart={e => e.dataTransfer.setData('application/x-orbit-task', task.id)}
      onDragEnd={() => setTarget('')}>
      <div>
        <button className="link ow-title" onClick={() => edit(task)}>
          {task.milestone && <Flag weight="fill" aria-label="Milestone" />}{task.title}
        </button>
        {description && <p className="ow-excerpt">{description}</p>}
        {source && <button className="link ow-parent" onClick={() => source[1]==='form'
          ? go('forms','responses:'+source[2]) : go('knowledge',source[1]==='file' ? 'file:'+source[2] : source[2])}>
          Open {source[1]}</button>}
        {parent && <button className="link ow-parent" onClick={() => edit(parent)}>
          {blocked ? 'Waiting for ' : 'After '}{parent.title}
        </button>}
        <div className="row ow-actions ow-meta">
          <span>{task.assigneeId ? people.get(task.assigneeId) ?? 'Former member' : 'Unassigned'}</span>
          {task.dueDate && <span className={urgent ? 'ow-urgent' : ''}>
            <CalendarBlank />{urgent ? task.dueDate === today ? 'Today' : 'Overdue · ' + date(task.dueDate) : date(task.dueDate)}
          </span>}
          {!!task.repeatDays && <span><ArrowClockwise />Every {task.repeatDays}d</span>}
        </div>
      </div>
      <div className="between ow-controls">
        <select aria-label={'Status of ' + task.title} disabled={!!saving} value={task.status}
          onChange={e => void move(task, e.target.value as Task['status'])}>
          {lanes.map(lane => <option key={lane} disabled={!!blocked && lane === 'DONE'} value={lane}>{statuses[lane]}</option>)}
        </select>
        <button className="plain icon" aria-label={'Discuss ' + task.title} title="Discuss task"
          onClick={() => go('chat', 'task:' + task.id)}><ChatCircle /></button>
      </div>
    </article>
  }

  return <>
    <div className="between">
      <div className="row ow-actions">
        <div className="ow-switch">
          <button aria-pressed={!timeline} onClick={() => setTimeline(false)}><Kanban />Board</button>
          <button aria-pressed={timeline} onClick={() => setTimeline(true)}><ListBullets />Timeline</button>
        </div>
        <select className="ow-filter" aria-label="Filter tasks" value={filter} onChange={e => setFilter(e.target.value)}>
          <option value="all">All tasks</option><option value="mine">Assigned to me</option>
          <option value="milestone">Milestones</option><option value="due">Due &amp; overdue</option>
        </select>
      </div>
      <button className="primary" onClick={() => edit(newTask('TODO'))}><Plus />New task</button>
    </div>
    <div className="between ow-progress">
      <span className="row"><CheckCircle />{done} of {tasks.length} complete
        <progress max={tasks.length || 1} value={done} aria-label="Project tasks complete" /></span>
      {due.length > 0 && <button className="link ow-urgent" onClick={() => setFilter('due')}>
        {late.length} overdue · {due.length - late.length} due today
      </button>}
    </div>
    <ErrorNotice retry={list.reload}>{list.error}</ErrorNotice>
    <ErrorNotice>{error}</ErrorNotice>
    {timeline ? <div className="ow-timeline">
      {shown.length === 0 && <p>No tasks in this view.</p>}
      {shown.map((task, index) => <div className="ow-stop" key={task.id}>
        <strong>{(!index || task.dueDate !== shown[index - 1].dueDate) && (task.dueDate ? date(task.dueDate) : 'Unscheduled')}</strong>
        <span>{task.milestone ? <Flag weight="fill" /> : <i />}</span>
        {card(task)}
      </div>)}
    </div> : <div className="ow-board">
      {lanes.map(lane => {
        const items = shown.filter(t => t.status === lane)
        return <section key={lane} aria-label={statuses[lane]}
          className={'ow-lane ' + lane + (target === lane ? ' ow-target' : '')}
          onDragOver={e => { if (e.dataTransfer.types.includes('application/x-orbit-task')) { e.preventDefault(); setTarget(lane) } }}
          onDrop={e => {
            e.preventDefault()
            setTarget('')
            const task = byId.get(e.dataTransfer.getData('application/x-orbit-task'))
            if (task) void move(task, lane)
          }}>
          <div className="between">
            <h2><i />{statuses[lane]} <small>{items.length}</small></h2>
            <button className="plain icon" aria-label={'Add task to ' + statuses[lane]} onClick={() => edit(newTask(lane))}><Plus /></button>
          </div>
          {items.map(card)}
          {!items.length && <button className="ow-empty" onClick={() => edit(newTask(lane))}><Plus />Add task</button>}
        </section>
      })}
    </div>}
    {draft && <Editor context={props} resource="tasks" title={draft.id ? 'Edit task' : 'New task'}
      current={byId.get(draft.id)} draft={draft} close={() => edit(undefined)}
      saved={() => { if (!draft.id) setFilter('all') }}>
      <label>Task title<input required maxLength={200} value={draft.title}
        onChange={e => edit({ ...draft, title: e.target.value })} /></label>
      <label>Description<textarea rows={3} maxLength={5000} value={draft.description}
        onChange={e => edit({ ...draft, description: e.target.value })} /></label>
      <div className="ow-pair">
        <label>Assignee<select value={draft.assigneeId ?? ''} onChange={e => edit({ ...draft, assigneeId: e.target.value || null })}>
          <option value="">Unassigned</option>
          {draft.assigneeId && !people.has(draft.assigneeId) && <option value={draft.assigneeId}>Former member</option>}
          {members.map(m => <option key={m.id} value={m.id}>{m.name}</option>)}
        </select></label>
        <label>Status<select value={draft.status} onChange={e => edit({ ...draft, status: e.target.value as Task['status'] })}>
          {lanes.map(lane => <option key={lane} value={lane}>{statuses[lane]}</option>)}
        </select></label>
        <label>Due date<input type="date" min="0001-01-01" max="9999-12-31" required={draft.repeatDays > 0}
          value={draft.dueDate ?? ''} onChange={e => edit({ ...draft, dueDate: e.target.value || null })} /></label>
        <label>Repeat every (days)<input type="number" min={1} max={3650} placeholder="Never"
          value={draft.repeatDays || ''} onChange={e => edit({ ...draft, repeatDays: Number(e.target.value) })} /></label>
      </div>
      {!!draft.repeatDays && <small>Completing creates the next task {draft.repeatDays} days after this due date.</small>}
      <label>Depends on<select value={draft.dependsOn ?? ''} onChange={e => edit({ ...draft, dependsOn: e.target.value || null })}>
        <option value="">No prerequisite</option>
        {tasks.filter(t => t.id !== draft.id).map(t => <option value={t.id} key={t.id}>{t.title}</option>)}
      </select></label>
      <div className="between">
        <label className="ow-check"><input type="checkbox" checked={draft.milestone}
          onChange={e => edit({ ...draft, milestone: e.target.checked })} />Milestone</label>
        {draft.id && <button type="button" className="link" onClick={() => go('chat', 'task:' + draft.id)}><ChatCircle />Discuss task</button>}
      </div>
    </Editor>}
  </>
}
