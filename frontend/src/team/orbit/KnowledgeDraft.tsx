import { useState, type FormEvent } from 'react'
import { message } from '../api'
import { ErrorNotice, Modal } from '../shared'
import type { ProjectProps } from './types'

export type Draft =
  | { kind: 'note' | 'task'; title: string; body: string; reference?: string }
  | { kind: 'edit' | 'delete'; title: string; body: string; id: string; revision: number }

export function KnowledgeDraft({ project, draft, close, saved }: {
  project: ProjectProps; draft: Draft; close: () => void; saved?: (id?: string) => void
}) {
  const [title, setTitle] = useState(draft.title)
  const [body, setBody] = useState(draft.body)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const { api, path, go, refresh } = project
  const remove = draft.kind === 'delete'
  const task = draft.kind === 'task'
  const action = remove ? 'Delete note' : task ? 'Create task' : draft.kind === 'edit' ? 'Save changes' : 'Save note'
  async function submit(e: FormEvent) {
    e.preventDefault()
    if (busy) return
    setBusy(true)
    setError('')
    try {
      if (task) {
        const description = [body.trim(), draft.reference].filter(Boolean).join('\n\n')
        const result = await api.write<{ id: string }>(path + '/tasks/quick', { title, description })
        close()
        refresh()
        go('tasks', result.id)
        return
      }
      const result = draft.kind === 'edit' || draft.kind === 'delete'
        ? await api.write<{ id: string }>(path + '/notes/' + draft.id,
          remove ? { revision: draft.revision } : { title, body, revision: draft.revision }, remove ? 'DELETE' : 'PUT')
        : await api.write<{ id: string }>(path + '/notes', { title, body })
      close()
      refresh()
      if (saved) saved(remove ? undefined : result.id)
      else go('knowledge', result.id)
    } catch (e) { setError(message(e)) }
    finally { setBusy(false) }
  }
  return <Modal title={draft.kind === 'edit' ? 'Edit note' : draft.kind === 'note' ? 'New note' : action}
    close={close} busy={busy}>
    <form onSubmit={submit}>
      {remove ? <p>Delete “{title}” for everyone in this project? This cannot be undone.</p> : <>
        <label>Title<input value={title} maxLength={160} required onChange={e => setTitle(e.target.value)} /></label>
        <label>{task ? 'Description' : 'Note'}
          <textarea aria-label={task ? 'Description' : 'Note'} rows={task ? 6 : 12} value={body} required={!task} maxLength={task ? 3600 : 50000}
            onChange={e => setBody(e.target.value)} />
        </label>
        {task && draft.reference && <small>{draft.reference}</small>}
      </>}
      <ErrorNotice>{error}</ErrorNotice>
      <div className="between">
        <button type="button" onClick={close} disabled={busy}>Cancel</button>
        <button className={remove ? 'danger' : 'primary'}
          disabled={busy || (!remove && (!title.trim() || (!task && !body.trim())))}>{busy ? 'Saving…' : action}</button>
      </div>
    </form>
  </Modal>
}
