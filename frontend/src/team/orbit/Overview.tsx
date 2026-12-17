import { useState, type FormEvent } from 'react'
import { ArrowUpRight, CalendarBlank, CaretRight, ChartBar, CheckCircle, Clock, DownloadSimple, Flag, PencilSimple, Plus, Sparkle } from '@phosphor-icons/react'
import { ErrorNotice, Modal } from '../shared'
import { message } from '../api'
import { date } from '../model'
import { sourceTag, type ProjectProps } from './types'
import { amount, report, useSummary } from './summary'
import ProjectRisks from './ProjectRisks'

export default function Overview(props: ProjectProps & {reload:()=>void}) {
  const {project,user,members,go,api,path,refresh,reload} = props
  const {data:s,error} = useSummary(props)
  const [modal,setModal]=useState<'edit'|'task'>()
  const [saving,setSaving]=useState(false)
  const [issue,setIssue]=useState('')
  const [today]=useState(()=>new Date())
  async function save(e:FormEvent<HTMLFormElement>) {
    e.preventDefault()
    if (saving) return
    const data = Object.fromEntries(new FormData(e.currentTarget))
    setIssue('')
    setSaving(true)
    try {
      if (modal==='edit') {
        await api.write(path,{...data,revision:project.revision},'PUT')
        reload()
      } else {
        await api.write(path+'/tasks/quick',{...data,assigneeId:data.assigneeId||null,dueDate:data.dueDate||null})
        refresh()
      }
      setModal(undefined)
    } catch (e) { setIssue(message(e)) }
    finally { setSaving(false) }
  }
  if (error) return <ErrorNotice retry={refresh}>{error}</ErrorNotice>
  if (!s) return <p role="status">Preparing your briefing…</p>
  const progress = s.tasks ? Math.round(100*s.done/s.tasks) : 0
  const day = new Date(today.getTime()-today.getTimezoneOffset()*60000).toISOString().slice(0,10)
  return <div className="orb-stack">
    <div className="between orb-title">
      <div><small className="orb-kicker">{today.toLocaleDateString('en',{weekday:'long',day:'numeric',month:'long'})}</small>
        <h1>{project.name}</h1><p>{project.goal}</p></div>
      <div className="row actions">
        <button aria-label="Edit project" title="Edit project" className="icon" onClick={()=>{setIssue('');setModal('edit')}}><PencilSimple /></button>
        <button className="primary" onClick={()=>{setIssue('');setModal('task')}}><Plus />Add task</button>
      </div>
    </div>
    <div className="orb-brief">
      <div><strong>Today’s briefing</strong><p>{s.mine ? 'You have '+s.mine+' open '+(s.mine===1?'task':'tasks')+'.' : 'You have no open assignments.'}
        {' '}{s.overdue ? s.overdue + ' overdue across the team.' : 'Nothing is overdue.'}
        {' '}{s.milestones ? s.milestones+(s.milestones===1?' milestone':' milestones')+' remaining.' : ''}</p></div>
      <button onClick={()=>go('assistant')}><Sparkle weight="fill" />Ask about this project</button>
    </div>
    <div className="orb-metrics">
      <button onClick={()=>go('tasks')}><span>Task progress <ArrowUpRight /></span><b>{s.done} / {s.tasks}</b>
        <progress max={100} value={progress} aria-label="Completed tasks"/></button>
      <button onClick={()=>go('finance')}><span>Budget left · {project.currency} <ArrowUpRight /></span>
        <b className={s.remaining.startsWith('-')?'orb-late':''}>{amount(s.remaining)}</b><small>{amount(s.spent)} spent of {amount(project.budget)}</small></button>
      <button onClick={()=>go('calendar')}><span>Target date <ArrowUpRight /></span><b>{date(project.endDate)}</b><small>Started {date(project.startDate)}</small></button>
    </div>
    <ProjectRisks risks={s.risks} go={go}/>
    <div className="orb-duo">
      <section className="panel orb-list">
        <div className="between"><h2><CalendarBlank />Up next</h2><button className="link" onClick={()=>go('calendar')}>Calendar</button></div>
        {s.upcoming.length===0 && <p>Your schedule is clear. Add a task or calendar event.</p>}
        {s.upcoming.slice(0,6).map(t=><button key={t.id} onClick={()=>go(t.kind==='Event'?'calendar':t.kind==='Renewal'?'finance':'tasks',t.id)}>
          {t.kind==='Milestone'?<Flag weight="duotone"/>:t.kind==='Task'?<CheckCircle/>:<CalendarBlank/>}
          <span>{t.title}<small>{t.kind} · {t.mine?'You':t.person}</small></span>
          <small className={t.due && t.due<day?'orb-late':''}>{t.due===day?'Today':t.due?date(t.due):'No date'}</small>
        </button>)}
      </section>
      <section className="panel orb-list">
        <div className="between"><h2><Clock />Recent activity</h2><button className="link" onClick={()=>go('chat')}>Chat</button></div>
        {s.recent.slice(0,6).map((event,i)=><div className="orb-item" key={i}>
          <span className="orb-avatar">{event.who.slice(0,1)}</span><div><strong>{event.who}</strong><small>{event.description.replace(sourceTag,'')}</small></div>
          <small>{new Date(event.at).toLocaleTimeString('en',{hour:'numeric',minute:'2-digit'})}</small></div>)}
      </section>
    </div>
    <section className="panel">
      <div className="between"><h2><ChartBar />Project report</h2>
        <a className="orb-download" download="project-report.txt" href={'data:text/plain;charset=utf-8,'+encodeURIComponent(report(project.name,project.currency,s))}><DownloadSimple />Download report</a>
      </div>
      <div className="orb-duo orb-report">
        <div><strong>Team workload</strong>
          {s.workload.map((p,i)=><div className="orb-stat" key={i}><span>{p.name}</span><progress value={p.done} max={p.total} aria-label={p.name}/><small>{p.done} / {p.total}</small></div>)}
          {!s.workload.length && <p>Assignments will appear here.</p>}</div>
        <div><strong>Spending by category</strong>
          {s.spending.map(c=><div className="orb-stat" key={c.category}><span>{c.category}</span>
            <progress value={Number(c.amount)} max={Number(s.spent)} aria-label={c.category}/><small>{amount(c.amount)}</small></div>)}
          <p>{project.currency} {amount(s.allocated)} allocated · {amount(s.recurring)} monthly</p>
        </div>
      </div>
    </section>
    <div className="orb-links">
      <button onClick={()=>go('knowledge')}>{s.notes} {s.notes===1?'note':'notes'} <CaretRight/></button>
      <button onClick={()=>go('forms')}>{s.forms} open {s.forms===1?'form':'forms'} <CaretRight/></button>
      <button onClick={()=>go('integrations')}>Share an update <CaretRight/></button>
    </div>
    {modal && <Modal title={modal==='edit'?'Edit project':'Add task'} busy={saving} close={()=>setModal(undefined)}>
      <form onSubmit={save}>
        {modal==='edit' ? <>
          <label>Name<input name="name" required maxLength={100} defaultValue={project.name}/></label>
          <label>Goal<textarea rows={3} name="goal" required maxLength={2000} defaultValue={project.goal}/></label>
          <label>Budget · {project.currency}<input name="budget" inputMode="decimal" pattern="[0-9]{1,12}([.][0-9]{1,2})?" required defaultValue={project.budget}/></label>
          <label>Starting<input type="date" name="startDate" required defaultValue={project.startDate}/></label>
          <label>Target date<input type="date" name="endDate" required defaultValue={project.endDate}/></label>
          <small>Individual task and event dates stay unchanged.</small>
        </> : <>
          <label>Task title<input name="title" required maxLength={140}/></label>
          <label>Assignee<select name="assigneeId" defaultValue={user.id}><option value="">Unassigned</option>
            {members.map(m=><option key={m.id} value={m.id}>{m.name}</option>)}</select></label>
          <label>Due date<input name="dueDate" type="date"/></label>
        </>}
        <ErrorNotice>{issue}</ErrorNotice><button className="primary" disabled={saving}>{saving?'Saving…':modal==='edit'?'Save project':'Create task'}</button>
      </form>
    </Modal>}
  </div>
}
