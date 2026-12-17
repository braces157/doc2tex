import { useState, type FormEvent } from 'react'
import { CalendarBlank, Envelope, GithubLogo, ChatCenteredDots, Copy, ArrowSquareOut, Plus } from '@phosphor-icons/react'
import { message, useResource } from '../api'
import { ErrorNotice, Modal } from '../shared'
import type { ProjectProps } from './types'
import { report, useSummary } from './summary'

type Issue = { repository:string; number:number; title:string }

export default function Integrations(props:ProjectProps) {
  const {project,workspace,path,api,go,refresh}=props
  const base = path+'/integrations'
  const {data,error} = useSummary(props)
  const config = useResource<{discord:boolean}>(api,base)
  const [github,setGithub]=useState<Issue[]>()
  const [draft,setDraft]=useState<string>()
  const [confirm,setConfirm]=useState(false)
  const [busy,setBusy]=useState('')
  const [failure,setFailure]=useState('')
  const [notice,setNotice]=useState('')
  const update = draft ?? (data ? report(project.name,project.currency,data).slice(0,1800) : '')
  async function run(key:string, action:()=>Promise<void>) {
    setBusy(key)
    setNotice('')
    setFailure('')
    try { await action() }
    catch (error) {setFailure(message(error))}
    finally { setBusy('') }
  }
  function search(event:FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const name = String(new FormData(event.currentTarget).get('repository')).trim()
    setGithub(undefined)
    void run('github',async()=>setGithub(await api.get<Issue[]>(base+'/github?repository='+encodeURIComponent(name))))
  }
  function add(issue:Issue) {
    void run('add',async()=>{
      const task=await api.write<{id:string}>(base+'/github',issue)
      refresh()
      go('tasks',task.id)
    })
  }
  function calendar(title:string,date:string) {
    const start = date.replaceAll('-','')
    const end = new Date(Date.parse(date)+86400000).toISOString().slice(0,10).replaceAll('-','')
    return 'https://calendar.google.com/calendar/render?' + new URLSearchParams({action:'TEMPLATE', text:title, dates:start+'/'+end})
  }
  return <div className="orb-stack">
    <div><h1>Integrations</h1><p>Import work and prepare an update for your team. Review what you share before sending.</p></div>
    <ErrorNotice>{error || config.error || failure}</ErrorNotice>
    {notice && <div role="status" className="success">{notice}</div>}
    <div className="orb-duo">
      <section className="panel orb-fields">
        <h2><GithubLogo/>GitHub issues</h2>
        <p>Preview open issues from a public repository. Importing creates a task assigned to you with a link to the issue.</p>
        <form onSubmit={search}>
          <label>Repository<input placeholder="owner/repository" name="repository" required maxLength={201}/></label>
          <button disabled={!!busy}>{busy==='github'?'Looking up issues…':'Preview issues'}</button>
        </form>
        {github && !github.length && <p>No open issues in the first 20 results.</p>}
        {github?.map(issue=><div key={issue.number} className="orb-item"><span>#{issue.number} · {issue.title}</span>
          <button className="icon" title="Create task" aria-label={'Import issue '+issue.number} disabled={!!busy} onClick={()=>add(issue)}><Plus/></button></div>)}
      </section>
      <section className="panel orb-fields">
        <h2><CalendarBlank/>Google Calendar</h2>
        <p>Open a dated item in Google Calendar to review and save it. Use Calendar for an offline calendar export.</p>
        {data?.upcoming.filter(t=>t.due).map(t=><a className="orb-item" key={t.id} target="_blank" rel="noreferrer"
          href={calendar(t.title,t.due!)}><span>{t.title}<small>{t.due}</small></span><ArrowSquareOut/></a>)}
        <button onClick={()=>go('calendar')}>Project calendar</button>
      </section>
    </div>
    <section className="panel orb-fields">
      <h2><ChatCenteredDots/>Share a briefing</h2>
      <label>Message<textarea rows={8} maxLength={1800} value={update} onChange={e=>setDraft(e.target.value)}/></label>
      <div className="row actions">
        <a className="orb-download" href={'mailto:?subject='+encodeURIComponent(project.name+' update')+'&body='+encodeURIComponent(update)}><Envelope/>Draft email</a>
        <button disabled={!!busy} onClick={()=>void run('copy',async()=>{await navigator.clipboard.writeText(update);setNotice('Copied the update.')})}><Copy/>Copy for Discord</button>
        {config.data?.discord && <button disabled={!!busy || !update.trim()} onClick={()=>setConfirm(true)}>Post to Discord</button>}
      </div>
      {workspace.role==='OWNER' && !config.data?.discord && <small>For direct Discord posting, configure the server webhook for workspace {workspace.id}.</small>}
    </section>
    {confirm && <Modal title="Send this update to Discord?" busy={!!busy} close={()=>setConfirm(false)}>
      <p>The configured channel will receive the message below.</p><pre>{update}</pre>
      <button className="primary" disabled={!!busy} onClick={()=>void run('send',async()=>{
        setConfirm(false);await api.write(base+'/discord',{text:update});setNotice('Posted to Discord.');refresh()
      })}>Send to Discord</button>
    </Modal>}
  </div>
}
