import { useState, type FormEvent } from 'react'
import { Fingerprint, SealCheck, Signature, UploadSimple } from '@phosphor-icons/react'
import { message } from '../api'
import { date } from '../model'
import { Download, ErrorNotice, Modal } from '../shared'
import type { ProjectProps } from './types'

type Proof = {
  receipt: {
    signerId: string; signerName: string; signedAt: string; digest: string; publicKey: string; signature: string
  }
  statement: string; valid: boolean
}
export type Document = {
  id: string; title: string; body: string; author: string; updatedAt: string
} & ({ revision: number } | { digest: string; size: number; method: string; signatures: Proof[] })

export function FileUpload({ project, close, saved }: {
  project: ProjectProps; close: () => void; saved: (id: string) => void
}) {
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  async function upload(e: FormEvent<HTMLFormElement>) {
    e.preventDefault()
    const data = new FormData(e.currentTarget)
    const file = data.get('file')
    if (busy || !(file instanceof File)) return
    if (!file.size || file.size > 10485760) {
      setError('Choose a nonempty file up to 10 MB.')
      return
    }
    setBusy(true)
    setError('')
    try {
      const result = await project.api.write<{ id: string }>(project.path + '/files', data)
      project.refresh()
      saved('file:' + result.id)
      close()
    } catch (e) { setError(message(e)) }
    finally { setBusy(false) }
  }
  return <Modal title="Upload file" close={close} busy={busy}>
    <form onSubmit={upload}>
      <label>Project file
        <input type="file" name="file" required disabled={busy} accept=".pdf,.jpeg,.jpg,.png,.txt,.md,.docx" />
      </label>
      <small>Up to 10 MB. PDFs can have up to 12 pages. We read PDF text, PNG and JPEG scans, UTF-8 text,
        Markdown and the main text of Word documents. Files need readable text.</small>
      <small>Members can download and sign the original. Uploaded files stay in this project.</small>
      <ErrorNotice>{error}</ErrorNotice>
      <button className="primary" disabled={busy}><UploadSimple />{busy ? 'Reading file and scans…' : 'Upload file'}</button>
    </form>
  </Modal>
}

function saveReceipt(proof: Proof, id: string) {
  const receipt = {
    algorithm: 'Ed25519', encoding: 'UTF-8 statement, Base64 signature and X.509 SPKI public key',
    statement: proof.statement, ...proof.receipt,
  }
  const url = URL.createObjectURL(new Blob([JSON.stringify(receipt, null, 2)], { type: 'application/json' }))
  const link = document.createElement('a')
  link.href = url
  link.download = 'receipt-' + id + '-' + proof.receipt.signerId + '.json'
  link.click()
  setTimeout(() => URL.revokeObjectURL(url), 10000)
}

function VerifyCopy({ file }: { file: Extract<Document, { digest: string }> }) {
  const [result, setResult] = useState('')
  const [checking, setChecking] = useState(false)
  async function compare(copy: File | undefined) {
    if (!copy || checking) return
    setChecking(true)
    setResult('')
    try {
      const hash = copy.size === file.size && await crypto.subtle.digest('SHA-256', await copy.arrayBuffer())
      const digest = hash && Array.from(new Uint8Array(hash), byte => byte.toString(16).padStart(2, '0')).join('')
      setResult(digest === file.digest ? 'Your copy matches the signed original.' : 'Your copy differs from the signed original.')
    } catch {
      setResult('This browser could not calculate the digest.')
    } finally { setChecking(false) }
  }
  return <details>
    <summary>Verify a copy</summary>
    {window.isSecureContext ? <label>Compare SHA-256 in your browser. The file stays on your device.
      <input type="file" disabled={checking} onChange={e => { void compare(e.target.files?.[0]); e.target.value = '' }} />
    </label> : <small>Open this workspace over HTTPS or localhost to compare a local file.</small>}
    <small role="status">{checking ? 'Checking…' : result}</small>
  </details>
}

export function FilePanel({ project, file, reload }: {
  project: ProjectProps; file: Extract<Document, { digest: string }>; reload: () => void
}) {
  const [confirm, setConfirm] = useState(false)
  const [pages,setPages] = useState('')
  const [rotation,setRotation] = useState('0')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const path = project.path + '/files/' + file.id
  const signed = file.signatures.some(p => p.receipt.signerId === project.user.id)
  async function sign() {
    if (busy) return
    setBusy(true)
    setError('')
    try {
      await project.api.write(path + '/signatures', { digest: file.digest })
      setConfirm(false)
      reload()
      project.refresh()
    } catch (e) { setError(message(e)) }
    finally { setBusy(false) }
  }
  return <div className="knowledge-proof">
    <div className="between">
      <strong className="row"><Fingerprint />Original · {file.size.toLocaleString()} bytes</strong>
      <div className="row actions">
        <Download api={project.api} path={path + '/original'} name={file.title}>Download</Download>
        {!signed && <button onClick={() => setConfirm(true)}><Signature />Sign file</button>}
      </div>
    </div>
    {/\.pdf$/i.test(file.title) && <details>
      <summary>Extract or rotate pages</summary>
      <label>Page order<input placeholder="All pages, or enter 3,1,2" maxLength={40} value={pages} onChange={e=>setPages(e.target.value)}/></label>
      <label>Rotate clockwise<select value={rotation} onChange={e=>setRotation(e.target.value)}>
        {[0,90,180,270].map(r=><option key={r} value={r}>{r}°</option>)}</select></label>
      <small>Page content only. Annotations, forms and signatures stay with the original. This tool does not redact information.</small>
      <Download api={project.api} path={path+'/pages.pdf?pages='+encodeURIComponent(pages.replaceAll(' ',''))+'&rotate='+rotation}
        name={file.title.slice(0,-4)+'-pages.pdf'}>Download PDF copy</Download>
    </details>}
    <small className="knowledge-hash">SHA-256 {file.digest}</small>
    {file.signatures.map(proof => <div key={proof.receipt.signerId} className="between">
      <div>
        <strong className={proof.valid ? 'row success' : 'reject'}>
          {proof.valid && <SealCheck />}{proof.valid ? 'Verified' : 'Verification failed'} · {proof.receipt.signerName}
        </strong>
        <small>{date(proof.receipt.signedAt, true)}</small>
      </div>
      <button onClick={() => saveReceipt(proof, file.id)}>Download receipt</button>
    </div>)}
    {file.signatures.length > 0 && <small>Orbit checks the original bytes and each Ed25519 signature when this file opens.
      The server attests to the account. It does not certify a legal identity.</small>}
    {file.signatures.some(proof => proof.valid) && <VerifyCopy file={file} />}
    {confirm && <Modal title="Sign this original?" close={() => setConfirm(false)} busy={busy}>
      <p>Confirm that you reviewed “{file.title}” as {project.user.name}. Other project members can see your signature.</p>
      <p>Orbit signs a receipt with a server key for this account and the original file’s SHA-256 digest.
        This leaves the file unchanged. It is not a personal certificate or proof of legal identity.</p>
      <p className="knowledge-hash">{file.digest}</p>
      <ErrorNotice>{error}</ErrorNotice>
      <div className="between">
        <button disabled={busy} onClick={() => setConfirm(false)}>Cancel</button>
        <button className="primary" disabled={busy} onClick={sign}>Confirm signature</button>
      </div>
    </Modal>}
  </div>
}
