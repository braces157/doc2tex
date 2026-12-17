import { useEffect, useState } from 'react'
import { DownloadSimple, Trash } from '@phosphor-icons/react'
import { toast } from 'sonner'
import { ApiError, formatBytes } from './api'
import { deleteItem, downloadInboxFile, saveItem, statusLabel, type InboxDetails, type InboxItem, type InboxStatus } from './inboxApi'
import { Button } from './components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from './components/ui/dialog'
import { AlertDialog, AlertDialogAction, AlertDialogCancel, AlertDialogContent, AlertDialogDescription,
  AlertDialogFooter, AlertDialogHeader, AlertDialogTitle } from './components/ui/alert-dialog'

export function InboxEditor({ item, onClose }: { item: InboxItem; onClose: () => void }) {
  const [draft, setDraft] = useState<InboxDetails>({
    title: item.title, status: item.status, dueDate: item.dueDate, notes: item.notes,
  })
  const [confirm, setConfirm] = useState<'delete' | 'discard' | null>(null)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const dirty = draft.title !== item.title || draft.notes !== item.notes ||
    draft.status !== item.status || draft.dueDate !== item.dueDate
  const close = () => {
    if (!busy) {
      if (dirty) setConfirm('discard')
      else onClose()
    }
  }

  useEffect(() => {
    if (!dirty) return
    const warn = (event: BeforeUnloadEvent) => event.preventDefault()
    window.addEventListener('beforeunload', warn)
    return () => window.removeEventListener('beforeunload', warn)
  }, [dirty])

  const submit = async (remove: boolean) => {
    if (busy) return
    setBusy(true)
    setError('')
    try {
      if (remove) await deleteItem(item)
      else await saveItem(item, { ...draft, title: draft.title.trim() })
      toast.success(remove ? 'Removed from inbox' : 'Document updated')
      onClose()
    } catch (failure) {
      setConfirm(null)
      setError(failure instanceof ApiError && failure.status === 409
        ? 'This document changed in another tab. Copy any edits you need, then close and reopen it to see the latest version.'
        : failure instanceof Error ? failure.message : 'Could not update this document. Try again.')
    } finally { setBusy(false) }
  }

  const removing = confirm === 'delete'
  return <>
    <Dialog open onOpenChange={open => { if (!open) close() }}>
      <DialogContent className="inbox-editor" showCloseButton={!busy}>
        <DialogHeader>
          <DialogTitle>Document details</DialogTitle>
          <DialogDescription>{item.filename} · {item.size < 1024 ? `${item.size} B` : formatBytes(item.size)} · Added {new Date(item.createdAt).toLocaleDateString()}</DialogDescription>
        </DialogHeader>
        <form onSubmit={event => { event.preventDefault(); if (dirty && draft.title.trim()) void submit(false) }}>
          <fieldset disabled={busy}>
            <label>Title<input required maxLength={160} value={draft.title} onChange={e => setDraft({ ...draft, title: e.target.value })} /></label>
            <div className="inbox-pair">
              <label>Status<select value={draft.status} onChange={e => setDraft({ ...draft, status: e.target.value as InboxStatus })}>
                {Object.entries(statusLabel).map(([status, label]) => <option key={status} value={status}>{label}</option>)}
              </select></label>
              <label>Due date<input type="date" max="9999-12-31" value={draft.dueDate ?? ''}
                onChange={e => setDraft({ ...draft, dueDate: e.target.value || null })} /></label>
            </div>
            <label>Notes<textarea rows={4} maxLength={2000} placeholder="What needs to happen next?"
              value={draft.notes} onChange={e => setDraft({ ...draft, notes: e.target.value })} /></label>
          </fieldset>
          <div className="inbox-excerpt">
            <p>{item.hasText ? item.snippet : 'No text found. Add keywords to the notes to find this file later.'}</p>
            <button type="button" onClick={() => void downloadInboxFile(item).catch((e: Error) => setError(e.message))}>
              <DownloadSimple size={16} />Download original
            </button>
          </div>
          {error && <p role="alert">{error}</p>}
          <div className="inbox-actions">
            <Button variant="ghost" type="button" onClick={() => setConfirm('delete')} disabled={busy}><Trash />Delete</Button>
            <Button variant="outline" type="button" disabled={busy} onClick={close}>Cancel</Button>
            <Button type="submit" disabled={busy || !dirty || !draft.title.trim()}>{busy ? 'Saving…' : 'Save changes'}</Button>
          </div>
        </form>
      </DialogContent>
    </Dialog>
    <AlertDialog open={confirm !== null} onOpenChange={open => { if (!open && !busy) setConfirm(null) }}>
      <AlertDialogContent>
        <AlertDialogHeader>
          <AlertDialogTitle>{removing ? 'Delete this document?' : 'Discard unsaved changes?'}</AlertDialogTitle>
          <AlertDialogDescription>{removing
            ? 'This permanently removes the inbox copy, its notes and deadline. Files outside the inbox stay where they are.'
            : 'Your changes to the title, status, due date and notes will be lost.'}</AlertDialogDescription>
        </AlertDialogHeader>
        <AlertDialogFooter>
          <AlertDialogCancel disabled={busy}>Keep editing</AlertDialogCancel>
          <AlertDialogAction variant="destructive" disabled={busy} onClick={event => {
            event.preventDefault()
            if (removing) void submit(true)
            else onClose()
          }}>{removing ? (busy ? 'Deleting…' : 'Delete document') : 'Discard changes'}</AlertDialogAction>
        </AlertDialogFooter>
      </AlertDialogContent>
    </AlertDialog>
  </>
}
