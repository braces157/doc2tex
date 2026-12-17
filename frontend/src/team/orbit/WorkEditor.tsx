import { useState, type ReactNode } from 'react'
import { Trash } from '@phosphor-icons/react'
import { message } from '../api'
import { ErrorNotice, Modal } from '../shared'
import type { ProjectProps } from './types'
import type { Item } from './WorkShared'

export function Editor<T extends Item>({ title, context, resource, draft, current, close, children, saved }: {
  title: string; context: ProjectProps; resource: string; draft: T & { invoiceId?: string | null }; current?: T
  close: () => void; children: ReactNode; saved?: () => void
}) {
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [confirm, setConfirm] = useState(false)
  const stale = Boolean(draft.id && draft.revision !== current?.revision)

  async function save() {
    if (busy || stale) return
    setBusy(true)
    setError('')
    try {
      const { id, invoiceId: _invoice, ...payload } = draft
      const url = context.path + '/' + resource + (id ? '/' + id : '')
      await context.api.write(url, confirm ? { revision: draft.revision } : payload,
        confirm ? 'DELETE' : id ? 'PUT' : 'POST')
      if (!confirm) saved?.()
      close()
      context.refresh()
    } catch (e) {
      setError(message(e))
      setBusy(false)
    }
  }

  return <Modal title={confirm ? 'Delete entry?' : title} close={close} busy={busy}>
    <form className="ow-form" onSubmit={event => { event.preventDefault(); void save() }}>
      {confirm ? <p>Delete <strong>{current?.title}</strong> from this project? This cannot be undone.</p> : children}
      <ErrorNotice>{stale ? 'This entry changed or was deleted. Reopen it to see the latest version.' : error}</ErrorNotice>
      <div className="between">
        {confirm
          ? <button type="button" disabled={busy} onClick={() => { setConfirm(false); setError('') }}>Go back</button>
          : draft.id
            ? <button type="button" className="plain reject" disabled={busy || stale}
                onClick={() => { setConfirm(true); setError('') }}><Trash />Delete</button>
            : <button type="button" className="plain" disabled={busy} onClick={close}>Cancel</button>}
        <button className={confirm ? 'danger' : 'primary'} disabled={busy || stale}>
          {busy ? 'Saving…' : confirm ? 'Delete permanently' : draft.id ? 'Save changes' : 'Create'}
        </button>
      </div>
    </form>
  </Modal>
}
