import { useEffect, useRef, useState, type ReactNode } from 'react'
import { ArrowClockwise, DownloadSimple, SpinnerGap, WarningCircle, X } from '@phosphor-icons/react'
import { message, type Api } from './api'
import { statuses, type Status } from './model'

export function Brand() {
  return <div className="brand">
    <svg viewBox="0 0 48 48" width="34" height="34" aria-hidden="true">
      <rect width="48" height="48" rx="10" fill="#1f4d3a"/>
      <ellipse cx="24" cy="24" rx="17" ry="10" transform="rotate(-42 24 24)" fill="none" stroke="#f5f3ee" strokeWidth="2.5"/>
      <circle cx="24" cy="24" r="5.5" fill="#f5f3ee"/>
      <circle cx="36" cy="12" r="4" fill="#ecac60" stroke="#1f4d3a" strokeWidth="1.5"/>
    </svg>
    Orbit <span>by doc2TeX</span>
  </div>
}

export function Badge({ status }: { status: Status }) {
  return <span className={'badge ' + status}>{statuses[status]}</span>
}

export function ErrorNotice({ children, retry }: { children: ReactNode; retry?: () => void }) {
  if (!children) return null
  return <div role="alert" className="error row">
    <WarningCircle size={20} /><span>{children}</span>
    {retry && <button onClick={retry} type="button"><ArrowClockwise />Try again</button>}
  </div>
}

export function Pending({ resource }: { resource: { error?: string; reload: () => void } }) {
  return resource.error
    ? <ErrorNotice retry={resource.reload}>{resource.error}</ErrorNotice>
    : <div role="status" className="loading row"><SpinnerGap className="spin" />Loading…</div>
}

export function Modal({ title, close, children, busy }: {
  title: string; close: () => void; children: ReactNode; busy?: boolean
}) {
  const ref = useRef<HTMLDialogElement>(null)
  useEffect(() => {
    const dialog = ref.current!
    dialog.showModal()
    return () => dialog.close()
  }, [])
  return <dialog ref={ref} aria-labelledby="modal-title" onCancel={event => {
    event.preventDefault()
    if (!busy) close()
  }}>
    <div className="between"><h2 id="modal-title">{title}</h2>
      <button className="icon plain" aria-label="Close" disabled={busy} onClick={close}><X /></button>
    </div>
    {children}
  </dialog>
}

export function Download({ api, path, name, children }: {
  api: Api; path: string; name: string; children: ReactNode
}) {
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const anchor = useRef<HTMLAnchorElement>(null)
  async function download() {
    setError('')
    setBusy(true)
    try {
      const file = await api.file(path)
      if (!anchor.current) return
      const url = URL.createObjectURL(file)
      anchor.current.href = url
      anchor.current.click()
      setTimeout(() => URL.revokeObjectURL(url), 10000)
    } catch (e) {
      setError(message(e))
    } finally {
      setBusy(false)
    }
  }
  return <div>
    <a hidden ref={anchor} download={name} />
    <button type="button" onClick={download} disabled={busy}>
      {busy ? <SpinnerGap className="spin" /> : <DownloadSimple />}{children}
    </button>
    <ErrorNotice>{error}</ErrorNotice>
  </div>
}
