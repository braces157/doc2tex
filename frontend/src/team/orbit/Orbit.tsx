import { lazy, Suspense, useCallback, useEffect, useState } from 'react'
import { BookOpen, CalendarBlank, ChatCircleDots, ClipboardText, CurrencyCircleDollar, DiamondsFour, House, Kanban, Lightning, Plugs, Plus, Sparkle, SunHorizon } from '@phosphor-icons/react'
import { ApiError, useResource, type Api } from '../api'
import { ErrorNotice, Modal, Pending } from '../shared'
import { date } from '../model'
import type { Member, User, Workspace } from '../model'
import type { Project, ProjectProps, Section } from './types'
import PlanBuilder from './Plan'
import Overview from './Overview'

const Work = lazy(() => import('./Work'))
const Collaboration = lazy(() => import('./Collaboration'))
const Knowledge = lazy(() => import('./Knowledge'))
const Integrations = lazy(() => import('./Integrations'))

const sections = [
  ['overview', 'Overview', House], ['tasks', 'Tasks', Kanban], ['calendar', 'Calendar', CalendarBlank],
  ['finance', 'Finance', CurrencyCircleDollar], ['knowledge', 'Knowledge', BookOpen],
  ['chat', 'Chat', ChatCircleDots], ['forms', 'Forms', ClipboardText], ['automations', 'Automations', Lightning],
  ['assistant','Assistant', Sparkle], ['integrations','Integrations', Plugs],
] as const

type Catalog = { projects: Project[]; templates: { id: string; name: string }[]; ai:boolean }
type Props = {api:Api;workspace:Workspace;user:User;openInvoice:(id:string)=>void}
type PersonalItem = {projectId:string;project:string;id:string;title:string;due:string|null;kind:string}
const destinationSection = (kind:string):Section => kind === 'Task' ? 'tasks' : kind === 'Event' ? 'calendar' : 'finance'

function Agenda({api,workspace,close,open}:Pick<Props,'api'|'workspace'> & {close:()=>void; open:(item:PersonalItem)=>void}) {
  const [today]=useState(()=>{
    const now=new Date()
    return new Date(now.getTime()-now.getTimezoneOffset()*60000).toISOString().slice(0,10)
  })
  const items=useResource<PersonalItem[]>(api,'workspaces/'+workspace.id+'/projects/agenda?day='+today)
  return <Modal title="My agenda" close={close}>
    <p>Your open tasks across projects, plus events and renewals in the next seven days.</p>
    {!items.data ? <Pending resource={items}/> : <div className="orb-list orb-agenda">
      {!items.data.length && <p>You’re all caught up.</p>}
      {items.data.map(item=><button key={item.id} onClick={()=>open(item)}><span>{item.title}
        <small>{item.project} · {item.kind}</small></span><small className={item.due && item.due<today?'orb-late':''}>
          {item.due===today?'Today':date(item.due)}</small></button>)}
    </div>}
  </Modal>
}

export default function Orbit({ api, workspace, user, openInvoice }: Props) {
  const root = 'workspaces/' + workspace.id + '/projects'
  const catalog = useResource<Catalog>(api, root)
  const members = useResource<Member[]>(api, 'workspaces/' + workspace.id + '/members')
  const key = 'orbit:' + user.id + ':' + workspace.id
  const [selected, setSelected] = useState(() => sessionStorage.getItem(key) || '')
  const [creating, setCreating] = useState(false)
  const [destination,setDestination]=useState<PersonalItem>()
  if (!catalog.data || !members.data) return <Pending resource={!catalog.data ? catalog : members} />
  const { projects, templates, ai } = catalog.data
  const project = projects.find(item=>item.id===selected) ?? projects[0]

  function select(id: string) {
    setDestination(undefined)
    sessionStorage.setItem(key,id)
    setSelected(id)
    setCreating(false)
  }

  if (!project || creating) return <>
    <PlanBuilder root={root} api={api} ai={ai} members={members.data} canAutomate={workspace.role!=='SUBMITTER'}
      templates={templates} cancel={project ? ()=>{ setCreating(false); catalog.reload() } : undefined}
      created={id=>{ select(id); catalog.reload() }} />
    {!project && <div className="entry-switch">Waiting for a teammate? <button className="link" onClick={catalog.reload}>Refresh projects</button></div>}
  </>

  return <ProjectSpace key={project.id} {...{api,workspace,user,project,projects,select,destination,openInvoice}}
    switchTo={item=>{select(item.projectId);setDestination(item)}}
    members={members.data} path={root + '/' + project.id} create={()=>setCreating(true)} reload={catalog.reload}/>
}

function ProjectSpace({api,workspace,user,project,members,projects,select,create,path,reload,destination,switchTo,openInvoice}: Props & {
  project: Project; members: Member[]; projects: Project[]; select: (id:string)=>void
  create:()=>void; path:string; reload:()=>void
  destination?:PersonalItem; switchTo:(item:PersonalItem)=>void
}) {
  const [agenda,setAgenda]=useState(false)
  const [section, setSection] = useState<Section>(destination ? destinationSection(destination.kind) : 'overview')
  const [focusId, setFocus] = useState<string | undefined>(destination?.id)
  const [version, setVersion] = useState(0)
  const [failure, setFailure] = useState('')
  const [blocked, setBlocked] = useState(false)
  const [outdated, setOutdated] = useState(false)
  const refresh = useCallback(()=>setVersion(value=>value+1), [])
  const go = useCallback((next:Section, id?:string)=>{
    setSection(next)
    setFocus(id)
    window.scrollTo(0,0)
  }, [])
  useEffect(()=>{
    const controller = new AbortController()
    let timer: number
    let last: number | undefined
    const check = async () => {
      try {
        const {activity:current,revision} = await api.get<{activity:number;revision:number}>(path + '/pulse', controller.signal)
        if (controller.signal.aborted) return
        if (last !== undefined && last !== current) refresh()
        last = current
        setOutdated(revision!==project.revision)
        setFailure('')
        setBlocked(false)
      } catch (e) {
        if (controller.signal.aborted) return
        const denied = e instanceof ApiError && [401,403,404].includes(e.status)
        if (denied) setBlocked(true)
        setFailure(denied ? e.message : 'Updates paused. Reconnecting automatically…')
      }
      if (!controller.signal.aborted) timer=window.setTimeout(check, document.hidden ? 20000 : 4000)
    }
    void check()
    return ()=>{controller.abort();window.clearTimeout(timer)}
  },[api,path,refresh,project.revision])
  const props: ProjectProps = {api,workspace,user,project,members,path,section,go,focusId,version,refresh,openInvoice}
  return <div className="orb-space">
    <aside className="orb-side">
      <div className="orb-project-choice">
        <DiamondsFour weight="duotone" size={21}/>
        <select aria-label="Select project" value={project.id} onChange={e=>select(e.target.value)}>
          {projects.map(p=><option key={p.id} value={p.id}>{p.name}</option>)}
        </select>
        <button className="icon" title="New project" aria-label="New project" onClick={create}><Plus /></button>
      </div>
      <nav aria-label="Project tools">
        <button onClick={()=>setAgenda(true)}><SunHorizon size={18}/>My agenda</button>
        {sections.map(([id,name,Icon])=><button key={id} aria-current={section===id?'page':undefined}
          onClick={()=>go(id)}><Icon size={18} weight={section===id?'fill':'regular'} />{name}</button>)}
      </nav>
      {agenda && <Agenda api={api} workspace={workspace} close={()=>setAgenda(false)} open={item=>{
        setAgenda(false)
        if (item.projectId===project.id) { go(destinationSection(item.kind), item.id); return }
        if (!projects.some(p=>p.id===item.projectId)) reload()
        switchTo(item)
      }}/>}
    </aside>
    <div className="orb-main">
      {failure && <ErrorNotice retry={blocked ? reload : undefined}>{failure}</ErrorNotice>}
      {outdated && !blocked && <div className="notice">Project details changed. Save any drafts before refreshing.
        <button className="link" onClick={reload}>Refresh project</button></div>}
      {!blocked &&
        <Suspense fallback={<p role="status">Opening {section}…</p>}>
          {section==='overview' ? <Overview {...props} reload={reload}/> :
            section==='integrations' ? <Integrations {...props}/> :
            section==='knowledge' || section==='assistant' ? <Knowledge {...props}/> :
            section==='chat' || section==='forms' || section==='automations' ? <Collaboration {...props}/> :
            <Work {...props}/>}
        </Suspense>}
    </div>
  </div>
}
