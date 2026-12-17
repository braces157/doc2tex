import { lazy, Suspense, useEffect, useMemo, useState, type FormEvent } from 'react'
import { ArrowRight, Buildings, CaretDown, Plus, SignOut, Tray, Users, SquaresFour } from '@phosphor-icons/react'
import { createApi, message, useResource, type Api } from './api'
import { label, type User, type Workspace } from './model'
import { Brand, ErrorNotice, Modal, Pending } from './shared'
import { Inbox, type InvoiceScreen } from './Inbox'
import { Members } from './Members'
import './orbit/orbit.css'

const Orbit = lazy(() => import('./orbit/Orbit'))
const PublicForm = lazy(() => import('./orbit/PublicForm'))

const sessionKey = 'doc2tex.team.session'

function Entry({ children }: { children: React.ReactNode }) {
  return <main className="entry">
    <section className="entry-form"><Brand />{children}</section>
    <aside className="art" aria-hidden="true">
      <div className="art-copy">
        <h2>From idea to <em>opening day.</em></h2>
        <p>Plan the work, bring people together and see where the budget goes.</p>
      </div>
    </aside>
  </main>
}

function Account({ expired, onLogin }: { expired: boolean; onLogin: (token: string) => void }) {
  const [register, setRegister] = useState(false)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState(expired ? 'Your session expired. Sign in again.' : '')
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const data = Object.fromEntries(new FormData(event.currentTarget))
    setBusy(true)
    setError('')
    try {
      const result = await createApi().write<{ token: string; user: User }>(
        register ? 'auth/register' : 'auth/login', data)
      onLogin(result.token)
    } catch (e) {
      setError(message(e))
      setBusy(false)
    }
  }
  return <Entry>
    <h1>{register ? 'Create your account' : 'Welcome back'}</h1>
    <p>{register ? 'Create your first project or join a team.' : 'Sign in to your Orbit workspace.'}</p>
    <form onSubmit={submit}>
      {register && <label>Full name<input required name="name" autoComplete="name" /></label>}
      <label>Email address<input required type="email" name="email" autoComplete="email" placeholder="you@company.com" /></label>
      <label>Password<input key={String(register)} required type="password" name="password"
        minLength={register ? 8 : undefined} autoComplete={register ? 'new-password' : 'current-password'} />
        {register && <small>Use at least 8 characters.</small>}</label>
      <ErrorNotice>{error}</ErrorNotice>
      <button className="primary" disabled={busy}>{busy ? 'Please wait…' : register ? 'Create account' : 'Sign in'}<ArrowRight /></button>
    </form>
    <p className="entry-switch">{register ? 'Already have an account?' : 'New to Orbit?'}{' '}
      <button className="link" disabled={busy} onClick={() => { setRegister(!register); setError('') }}>
        {register ? 'Sign in' : 'Create account'}
      </button>
    </p>
  </Entry>
}

function CreateWorkspace({ api, created }: { api: Api; created: (ws: Workspace) => void }) {
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setBusy(true)
    setError('')
    try {
      const name = new FormData(event.currentTarget).get('name')
      created(await api.write<Workspace>('workspaces', { name }))
    } catch (e) {
      setError(message(e))
      setBusy(false)
    }
  }
  return <form onSubmit={submit}>
    <label>Workspace name<input name="name" required pattern=".*\S.*" placeholder="Acme Finance" /></label>
    <ErrorNotice>{error}</ErrorNotice>
    <button className="primary" disabled={busy}><Plus />{busy ? 'Creating…' : 'Create workspace'}</button>
  </form>
}

function Team({ api, logout }: { api: Api; logout: () => void }) {
  const account = useResource<User>(api, 'me')
  const workspaces = useResource<Workspace[]>(api, 'workspaces')
  const [selected, setSelected] = useState('')
  const [creating, setCreating] = useState(false)
  const [view, setView] = useState<'members' | 'projects' | InvoiceScreen>('projects')
  const user = account.data
  const list = workspaces.data
  const current = list?.find(ws => ws.id === selected) ?? list?.[0]

  function select(id: string) {
    setSelected(id)
    setView('projects')
  }

  function created(ws: Workspace) {
    select(ws.id)
    setCreating(false)
    workspaces.reload()
  }

  const signOut = <button className="plain" onClick={logout} title={user?.email}><SignOut />Sign out</button>
  if (!user || !list) return <main className="wrap">
    <div className="between"><Brand />{signOut}</div>
    <Pending resource={!user ? account : workspaces} />
  </main>
  if (!current) return <Entry>
    <h1>Create a workspace</h1>
    <p>Keep it personal or invite others later. Each workspace has its own projects, files and invoice inbox.</p>
    <CreateWorkspace api={api} created={created} />
    <div className="entry-switch">Added by a teammate? <button className="link" onClick={workspaces.reload}>Refresh workspaces</button></div>
    <div className="entry-switch">{signOut}</div>
  </Entry>

  return <>
    <header><div className="bar">
      <Brand />
      <nav aria-label="Workspace">
        <button aria-current={view === 'projects' ? 'page' : undefined} onClick={() => setView('projects')}><SquaresFour />Projects</button>
        <button aria-current={view === 'inbox' || typeof view === 'object' ? 'page' : undefined} onClick={() => setView('inbox')}><Tray />Invoice inbox</button>
        <button aria-current={view === 'members' ? 'page' : undefined} onClick={() => setView('members')}><Users />Members</button>
      </nav>
      <div className="row controls">
        <label className="switcher">
          <Buildings /><span>{current.name}</span><CaretDown />
          <select aria-label="Select workspace" value={current.id} onChange={event => {
            if (event.target.value === 'new') setCreating(true)
            else select(event.target.value)
          }}>
            {list.map(ws => <option value={ws.id} key={ws.id}>{ws.name}</option>)}
            <option value="new">+ Create workspace</option>
          </select>
        </label>
        <div className="identity"><strong>{user.name}</strong><small>{label(current.role)}</small></div>
        {signOut}
      </div>
    </div></header>
    <main className={view === 'projects' ? 'orbit-shell' : 'wrap'} key={current.id}>
      {view === 'projects' ? <Suspense fallback={<p role="status">Opening projects…</p>}>
        <Orbit api={api} workspace={current} user={user} openInvoice={id=>setView({id,duplicate:false})} />
      </Suspense> : view === 'members' ? <Members api={api} workspace={current} />
        : <Inbox api={api} workspace={current} user={user} view={view} setView={setView} />}
    </main>
    {creating && <Modal title="Create workspace" close={() => setCreating(false)}>
      <CreateWorkspace api={api} created={created} />
    </Modal>}
  </>
}

export function App() {
  const [hash,setHash] = useState(location.hash)
  useEffect(() => {
    const update = () => setHash(location.hash)
    window.addEventListener('hashchange', update)
    return () => window.removeEventListener('hashchange',update)
  }, [])
  const [token, setToken] = useState(() => sessionStorage.getItem(sessionKey))
  const [expired, setExpired] = useState(false)
  function logout() {
    sessionStorage.removeItem(sessionKey)
    setToken(null)
    setExpired(false)
  }
  const api = useMemo(() => createApi(token ?? undefined, () => {
    if (sessionStorage.getItem(sessionKey) === token) {
      logout()
      setExpired(true)
    }
  }), [token])

  const form = /^#\/form\/([\w-]+)$/.exec(hash)
  if (form) return <Suspense fallback={<p role="status">Opening form…</p>}><PublicForm key={form[1]} token={form[1]} /></Suspense>
  return token ? <Team api={api} logout={logout} /> : <Account expired={expired} onLogin={value => {
    sessionStorage.setItem(sessionKey, value)
    setToken(value)
  }} />
}
