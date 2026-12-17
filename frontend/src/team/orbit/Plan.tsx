import { useRef, useState, type FormEvent } from 'react'
import { ArrowLeft, ArrowRight, CalendarBlank, GraduationCap, AirplaneTilt, RocketLaunch, Sun, Plus, X } from '@phosphor-icons/react'
import { message, type Api } from '../api'
import { ErrorNotice } from '../shared'
import type { Member } from '../model'
import type { Project } from './types'
import './ProjectRisk.css'

type Plan = Omit<Project, 'id' | 'revision'> & {
  tasks: { title: string; dueDate: string | null; milestone: boolean; assigneeId: string | null; dependsOn: number | null }[]
  weekdaysOnly: boolean | null
  allocations: {category: string; amount: string}[]
  events: {title: string; date: string}[]
  channels: string[]; formTitle: string; questions: string[]; followUp: boolean; brief: string; source: string
}
const examples = [
  ['EVENT','Hackathon',CalendarBlank,'Organize a three-day hackathon for 200 students with a $5,000 budget.'],
  ['STUDY','Study group',GraduationCap,'Prepare a group research presentation on renewable energy.'],
  ['TRIP','Group trip',AirplaneTilt,'Plan a weekend trip to Kyoto with friends for $1,200.'],
  ['BUSINESS','Launch',RocketLaunch,'Launch a new product and collect feedback from our first customers.'],
  ['PERSONAL','Personal',Sun,'Plan a move to a new apartment with a $2,000 budget.'],
  ['BLANK','Start blank',Plus,''],
] as const
function iso(day: Date) {
  return new Date(day.getTime() - day.getTimezoneOffset() * 60000).toISOString().slice(0,10)
}
function shift(date: string, days: number) {
  return new Date(Date.parse(date) + days * 86400000).toISOString().slice(0, 10)
}
function rebase(plan: Plan, start: string, end?: string): Plan {
  if (!start || !plan.startDate) return plan
  const delta = (Date.parse(start) - Date.parse(plan.startDate)) / 86400000
  const finish = end || shift(plan.endDate, delta)
  const oldSpan = Date.parse(plan.endDate) - Date.parse(plan.startDate)
  const map = (value: string) => !oldSpan ? shift(value, delta)
    : shift(start, Math.round((Date.parse(value) - Date.parse(plan.startDate)) / oldSpan * (Date.parse(finish) - Date.parse(start)) / 86400000))
  const extendingOverflow = finish > plan.endDate && plan.tasks.some(t=>t.dueDate && t.dueDate > plan.endDate)
  const taskDate = (value: string) => extendingOverflow ? shift(value, delta) : map(value)
  return {...plan, startDate: start, endDate: finish,
    tasks: plan.tasks.map(t => ({...t, dueDate:t.dueDate ? taskDate(t.dueDate) : null})),
    events: plan.events.map(e => ({...e, date:map(e.date)}))}
}

function withoutTask(tasks: Plan['tasks'], number: number) {
  return tasks.filter((_, i) => i + 1 !== number).map(task => ({
    ...task, dependsOn: task.dependsOn === number ? null
      : task.dependsOn && task.dependsOn > number ? task.dependsOn - 1 : task.dependsOn,
  }))
}

function scheduleIssue(plan: Plan, index: number) {
  const task = plan.tasks[index]
  const due = task.dueDate
  const prerequisite = task.dependsOn && plan.tasks[task.dependsOn - 1]
  if (prerequisite && (!prerequisite.dueDate || !due || prerequisite.dueDate >= due)) return 'Set a date after the prerequisite.'
  if (!due) return ''
  if (due < plan.startDate || due > plan.endDate) return 'Outside the project dates.'
  if (plan.weekdaysOnly && [0,6].includes(new Date(due).getUTCDay())) return 'Falls on a weekend.'
  if (task.assigneeId && plan.tasks.some(t => t !== task && t.assigneeId === task.assigneeId && t.dueDate === due)) {
    return 'Another task is due for this person on the same day.'
  }
  return ''
}

export default function PlanBuilder({ api, root, templates, members, ai, canAutomate, created, cancel }: {
  canAutomate: boolean
  api: Api; root: string; templates: {id:string;name:string}[]; members: Member[]; ai: boolean
  created: (id:string) => void; cancel?: () => void
}) {
  const goalField = useRef<HTMLTextAreaElement>(null)
  const [kind, setKind] = useState('AUTO')
  const [goal, setGoal] = useState('')
  const [useAI, setAI] = useState(ai)
  const [plan, setPlan] = useState<Plan>()
  const [saved, setSaved] = useState(false)
  const [busy, setBusy] = useState('')
  const [error, setError] = useState('')
  const [start, setStart] = useState(() => iso(new Date()))
  const [end, setEnd] = useState(() => shift(start, 30))
  const [currency, setCurrency] = useState('')
  const [budget, setBudget] = useState('')
  const [weekdays, setWeekdays] = useState(false)
  const [available, setAvailable] = useState(() => members.map(m => m.id))
  const [scheduleError, setScheduleError] = useState('')
  const [requestId, setId] = useState(() => crypto.randomUUID())
  async function preview(template?: string) {
    if (busy) return
    setBusy('Preparing your plan…')
    setSaved(false)
    setError('')
    try {
      const next = template ? rebase(await api.get<Plan>(root + '/templates/' + template), start, end)
        : await api.write<Plan>(root + '/preview', {goal,kind,startDate:start,endDate:end,
            currency:currency.trim().toUpperCase() || null,budget:budget || null,useAI,
            weekdaysOnly:weekdays,availableMemberIds:available.length===members.length ? null : available})
      setScheduleError('')
      setPlan({ ...next, followUp: canAutomate && next.followUp })
      setId(crypto.randomUUID())
      window.scrollTo(0,0)
    } catch (e) { setError(message(e)) }
    finally { setBusy('') }
  }
  async function reschedule() {
    if (busy || !plan) return
    setBusy('Scheduling…')
    setScheduleError('')
    setError('')
    try {
      const tasks = await api.write<Plan['tasks']>(root + '/schedule', plan)
      setPlan(current => current === plan ? {...plan, tasks} : current)
      setSaved(false)
    } catch (e) { setScheduleError(message(e)) }
    finally { setBusy('') }
  }
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (busy || !plan) return
    const save = ((event.nativeEvent as SubmitEvent).submitter as HTMLButtonElement)?.value === 'template'
    setBusy(save ? 'Saving…' : 'Creating project…')
    setError('')
    try {
      const cleaned = {...plan, questions:plan.formTitle.trim() ? plan.questions.map(q=>q.trim()).filter(Boolean) : []}
      if (save) { await api.write(root + '/templates', cleaned); setSaved(true) }
      else created((await api.write<{id:string}>(root, {requestId,plan:cleaned})).id)
    } catch (e) { setError(message(e)) }
    finally { setBusy('') }
  }
  if (!plan) return <section className="orb-create">
    {cancel && <button className="plain" onClick={cancel}><ArrowLeft />Back to project</button>}
    <div className="orb-welcome">
      <h1>What are you <em>planning?</em></h1>
      <p>Start with a goal. Preview the tasks, dates and budget before you commit.</p>
    </div>
    <form className="orb-composer panel" onSubmit={e => {e.preventDefault(); void preview()}}>
      <textarea ref={goalField} required maxLength={2000} rows={3} aria-label="Project goal" value={goal}
        placeholder="Describe your project, or pick a starting point below…"
        onChange={e => setGoal(e.target.value)} />
      <div className="orb-suggestions">
        {examples.map(([id,title,Icon,prompt]) => <button key={id} aria-pressed={kind===id} type="button"
          onClick={() => { setGoal(prompt); setKind(id); setBudget(''); setCurrency('')
            if (id==='BLANK') goalField.current?.focus()
          }}><Icon weight="duotone"/>{title}</button>)}
      </div>
      <div className="orb-options">
        <label>Starting<input type="date" required min="1900-01-01" value={start}
          onChange={e => { setStart(e.target.value); if(e.target.value > end) setEnd(shift(e.target.value,30)) }} /></label>
        <label>Target date<input type="date" required min={start} value={end} onChange={e => setEnd(e.target.value)} /></label>
        <label>Budget<input inputMode="decimal" pattern="[0-9]{1,12}([.][0-9]{1,2})?" placeholder="From goal" value={budget} onChange={e=>setBudget(e.target.value)}/></label>
        <label>Currency<input placeholder="Auto" maxLength={3} pattern="[a-zA-Z]{3}" value={currency} onChange={e=>setCurrency(e.target.value.toUpperCase())}/></label>
      </div>
      {kind !== 'BLANK' && <details className="orb-availability">
        <summary>Team availability · {available.length} of {members.length} · {weekdays ? 'Weekdays' : 'All days'}</summary>
        <label className="orb-check"><input type="checkbox" checked={weekdays} onChange={e=>setWeekdays(e.target.checked)}/>Weekdays only</label>
        <small>Choose who can take tasks. Leave everyone unchecked for an unassigned plan.</small>
        <div>{members.map(m=><label key={m.id} className="orb-check">
          <input type="checkbox" checked={available.includes(m.id)} onChange={e=>setAvailable(e.target.checked
            ? [...available,m.id] : available.filter(id=>id!==m.id))}/>{m.name}
        </label>)}</div>
      </details>}
      <div className="between">
        {ai && kind !== 'BLANK' ? <label className="orb-check"><input type="checkbox" checked={useAI}
          onChange={e=>setAI(e.target.checked)} />Use local AI for tasks and risks</label> : <small>{kind==='BLANK'?'Blank project':'Using built-in templates'}</small>}
        <button className="primary" disabled={!!busy || !goal.trim()}>{busy || 'Preview plan'}<ArrowRight /></button>
      </div>
      <ErrorNotice>{error}</ErrorNotice>
    </form>
    {!!templates.length && <section className="orb-templates"><h2>Saved templates</h2>
      <div className="orb-suggestions">{templates.map(t => <button key={t.id} disabled={!!busy}
        onClick={()=>void preview(t.id)}>{t.name}</button>)}</div></section>}
  </section>
  function update(next: Partial<Plan>) {
    setPlan(previous=>previous ? {...previous,...next} : previous)
    setSaved(false)
    setScheduleError('')
  }
  const issues = plan.tasks.map((_,i) => scheduleIssue(plan,i))
  const lastDue = plan.tasks.reduce((last,t)=>t.dueDate && t.dueDate>last ? t.dueDate : last,plan.endDate)
  return <form className="orb-review" onSubmit={submit}>
    <div className="between">
      <button type="button" className="plain" onClick={()=>{setPlan(undefined);setError('')}}><ArrowLeft />Revise goal</button>
      <small>{plan.source}</small>
    </div>
    <div><h1>Review your project</h1><p>Check the proposed work and budget. Only current workspace members can see the project.</p></div>
    <section className="panel orb-fields">
      <label>Project name<input required maxLength={100} value={plan.name} onChange={e=>update({name:e.target.value})}/></label>
      <label>Goal<textarea required maxLength={2000} rows={2} value={plan.goal} onChange={e=>update({goal:e.target.value})}/></label>
      <div className="orb-options">
        <label>Starting<input type="date" required value={plan.startDate} onChange={e=>{if(e.target.value)update(rebase(plan,e.target.value))}}/></label>
        <label>Target date<input type="date" min={plan.startDate} required value={plan.endDate} onChange={e=>{if(e.target.value)update(rebase(plan,plan.startDate,e.target.value))}}/></label>
        <label>Budget<input required inputMode="decimal" pattern="[0-9]{1,12}([.][0-9]{1,2})?" value={plan.budget} onChange={e=>update({budget:e.target.value})}/></label>
        <label>Currency<input required pattern="[A-Z]{3}" maxLength={3} value={plan.currency} onChange={e=>update({currency:e.target.value.toUpperCase()})}/></label>
      </div>
    </section>
    <section className="panel orb-fields">
      <div className="between"><h2>Tasks and milestones</h2><button type="button" disabled={plan.tasks.length>=50}
        onClick={()=>update({tasks:[...plan.tasks,{title:'',dueDate:plan.endDate,assigneeId:null,milestone:false,dependsOn:null}]})}><Plus />Add task</button></div>
      {!!plan.tasks.length && <>
        <div className="between">
          <label className="orb-check"><input type="checkbox" checked={!!plan.weekdaysOnly}
            onChange={e=>update({weekdaysOnly:e.target.checked})}/>Weekdays only</label>
          <button type="button" disabled={!!busy} onClick={()=>void reschedule()}><CalendarBlank/>Recalculate dates</button>
        </div>
        <small>Recalculation replaces task dates. It allows one deadline per person per day and schedules dependent tasks on later days. Calendar events stay fixed.</small>
        {issues.some(Boolean) && <div className="notice" role="status">
          {lastDue>plan.endDate ? 'Work extends to '+lastDue+'. Extend the target date or redistribute tasks.'
            : 'Check the highlighted dates or recalculate after editing the plan.'}
        </div>}
        <ErrorNotice>{scheduleError}</ErrorNotice>
      </>}
      {plan.tasks.map((task,i) => {
        const edit=(value:Partial<typeof task>)=>update({tasks:plan.tasks.map((t,j)=>i===j?{...t,...value}:t)})
        return <div className="orb-plan-entry" key={i}>
          <div className="orb-plan-task">
            <input aria-label={`Task ${i+1}`} required value={task.title} maxLength={140} onChange={e=>edit({title:e.target.value})}/>
            <select aria-label={`Assignee ${i+1}`} value={task.assigneeId || ''} onChange={e=>edit({assigneeId:e.target.value || null})}>
              <option value="">Unassigned</option>{members.map(m=><option key={m.id} value={m.id}>{m.name}</option>)}</select>
            <input aria-label={`Due date ${i+1}`} type="date" value={task.dueDate || ''} onChange={e=>edit({dueDate:e.target.value || null})}/>
            <label className="orb-check"><input type="checkbox" checked={task.milestone} onChange={e=>edit({milestone:e.target.checked})}/>Milestone</label>
            <button className="icon plain" type="button" aria-label={`Remove task ${i+1}`} onClick={()=>update({tasks:withoutTask(plan.tasks,i+1)})}><X/></button>
          </div>
          <div className="orb-prerequisite">
            <label>#{i+1} · After
              <select aria-label={`Prerequisite ${i+1}`} value={task.dependsOn ?? ''}
                onChange={e=>edit({dependsOn:Number(e.target.value)||null})}>
                <option value="">No prerequisite</option>
                {plan.tasks.map((t,j)=>i!==j && <option key={j} value={j+1}>#{j+1} · {t.title}</option>)}
              </select>
            </label>
            {issues[i] && <small className="orb-late">{issues[i]}</small>}
          </div>
        </div>
      })}
    </section>
    <div className="orb-duo">
      <section className="panel orb-fields">
        <div className="between"><h2>Budget allocation</h2><button type="button" className="icon" aria-label="Add allocation"
          onClick={()=>update({allocations:[...plan.allocations,{category:'',amount:''}]})}><Plus /></button></div>
        {plan.allocations.map((a,i)=><div className="orb-plan-line" key={i}>
          <input aria-label={`Category ${i+1}`} required maxLength={60} value={a.category} onChange={e=>update({allocations:plan.allocations.map((b,j)=>i===j?{...b,category:e.target.value}:b)})}/>
          <input aria-label={`Allocation ${i+1}`} inputMode="decimal" required pattern="[0-9]{1,12}([.][0-9]{1,2})?" value={a.amount} onChange={e=>update({allocations:plan.allocations.map((b,j)=>i===j?{...b,amount:e.target.value}:b)})}/>
          <button type="button" className="icon plain" aria-label="Remove allocation" onClick={()=>update({allocations:plan.allocations.filter((_,j)=>j!==i)})}><X /></button>
        </div>)}
      </section>
      <section className="panel orb-fields"><h2>Calendar</h2>
        {plan.events.map((event,i)=><div className="orb-plan-line" key={i}>
          <input aria-label="Event" required value={event.title} maxLength={140} onChange={e=>update({events:plan.events.map((v,j)=>i===j?{...v,title:e.target.value}:v)})}/>
          <input aria-label="Event date" type="date" required value={event.date} onChange={e=>update({events:plan.events.map((v,j)=>i===j?{...v,date:e.target.value}:v)})}/>
          <button type="button" aria-label="Remove event" className="icon plain" onClick={()=>update({events:plan.events.filter((_,j)=>i!==j)})}><X/></button>
        </div>)}
        <small>Chat channels · {plan.channels.map(c=>'#'+c).join('  ')}</small>
      </section>
      <section className="panel orb-fields"><h2>Form and automation</h2>
        <label>Form title<input value={plan.formTitle} maxLength={100} placeholder="Leave empty to skip" onChange={e=>update({formTitle:e.target.value})}/></label>
        {plan.formTitle && <><label>Questions, one per line<textarea rows={5} value={plan.questions.join('\n')} onChange={e=>update({questions:e.target.value.split('\n')})}/></label>
          {canAutomate && <label className="orb-check"><input type="checkbox" checked={plan.followUp} onChange={e=>update({followUp:e.target.checked})}/>Create a task for each response</label>}</>}
      </section>
      <section className="panel orb-fields"><h2>Knowledge</h2>
        <label>Project brief<textarea rows={10} maxLength={10000} value={plan.brief} onChange={e=>update({brief:e.target.value})}/></label>
      </section>
    </div>
    <ErrorNotice>{error}</ErrorNotice>
    <div className="between orb-confirm">
      <button value="template" disabled={!!busy || saved}>{saved ? 'Template saved' : 'Save as template'}</button>
      <button className="primary" value="create" disabled={!!busy}>{busy || 'Create project'}<ArrowRight /></button>
    </div>
  </form>
}
