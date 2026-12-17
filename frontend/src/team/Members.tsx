import { useState, type FormEvent } from 'react'
import { Trash, UserPlus } from '@phosphor-icons/react'
import { message, useResource, type Api } from './api'
import { label, type Member, type Workspace } from './model'
import { ErrorNotice, Modal, Pending } from './shared'

export function Members({ api, workspace }: { api: Api; workspace: Workspace }) {
  const path = 'workspaces/' + workspace.id + '/members'
  const members = useResource<Member[]>(api, path)
  const [removing, setRemoving] = useState<Member>()
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const owner = workspace.role === 'OWNER'

  async function update(event?: FormEvent<HTMLFormElement>) {
    event?.preventDefault()
    const form = event?.currentTarget
    setBusy(true)
    setError('')
    try {
      if (form) {
        await api.changeMember(path, Object.fromEntries(new FormData(form)))
        form.reset()
      } else if (removing) {
        await api.changeMember(path + '/' + removing.id)
        setRemoving(undefined)
      }
      members.reload()
    } catch (e) {
      setError(message(e))
    } finally {
      setBusy(false)
    }
  }

  return <>
    <h1>Members</h1>
    <p>Everyone can upload invoices. Reviewers and owners can decide on another member’s submission.</p>
    {owner && <form className="panel add-member" onSubmit={update}>
      <label>Existing account email<input name="email" type="email" required placeholder="name@company.com" /></label>
      <label>Role<select name="role"><option value="SUBMITTER">Submitter</option><option value="REVIEWER">Reviewer</option></select></label>
      <button className="primary" disabled={busy}><UserPlus />Add member</button>
    </form>}
    {!removing && <ErrorNotice>{error}</ErrorNotice>}
    <section className="panel directory">
      <h2>Workspace members {members.data && <small>({members.data.length})</small>}</h2>
      {members.data ? members.data.map(member => <div className="row person" key={member.id}>
        <span className="avatar">{member.name.charAt(0).toUpperCase()}</span>
        <div><strong>{member.name}</strong><small>{member.email}</small></div>
        <span>{label(member.role)}</span>
        {owner && member.role !== 'OWNER' && <button className="icon plain" aria-label={'Remove ' + member.name}
          disabled={busy} onClick={() => { setError(''); setRemoving(member) }}><Trash /></button>}
      </div>) : <Pending resource={members} />}
    </section>
    {removing && <Modal busy={busy} title="Remove member?" close={() => { setRemoving(undefined); setError('') }}>
      <p>{removing.email} will lose access to {workspace.name}.</p>
      <ErrorNotice>{error}</ErrorNotice>
      <button className="danger" disabled={busy} onClick={() => update()}>Remove member</button>
    </Modal>}
  </>
}
