import { useCallback, useEffect, useEffectEvent, useRef, useState } from 'react'
import { toast } from 'sonner'
import type { ConversionReview, Job, LayoutOptions, SystemStatus } from './api'
import { api, DEFAULT_LAYOUT, downloadText, isWorking, isMissingDocument, savedLayout, validLayout } from './api'
import { WorkspaceView, type StudioMode } from './WorkspaceView'
import { useDiscardConfirmation } from './components/DiscardConfirmation'
import { useSourceDocument } from './useSourceDocument'
import { clearJobDrafts, DELETED_JOB } from './drafts'
import type { LatexEditorHandle } from './LatexEditor'

const MAX_FILE = 20 * 1024 * 1024
const ACTIVE_JOB = 'doc2tex:active-job'
const INBOX_OPEN = 'doc2tex:inbox-open'

export default function App() {
  const [system, setSystem] = useState<SystemStatus | null>(null)
  const [history, setHistory] = useState<Job[]>([])
  const [job, setJob] = useState<Job | null>(null)
  const [file, setFile] = useState<File | null>(null)
  const [template, setTemplate] = useState('article')
  const [layout, setLayout] = useState<LayoutOptions>({ ...DEFAULT_LAYOUT })
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const [saving, setSaving] = useState(false)
  const [previewStarting, setPreviewStarting] = useState(false)
  const [dragging, setDragging] = useState(false)
  const [copied, setCopied] = useState(false)
  const [autoPrepare, setAutoPrepare] = useState(true)
  const [mode, setMode] = useState<StudioMode>('convert')
  const [view, setView] = useState<'source' | 'pdf' | 'review'>('source')
  const [reviewResult, setReviewResult] = useState<{ key: string; data: ConversionReview | null; error: string } | null>(null)
  const [reviewAttempt, setReviewAttempt] = useState(0)
  const [reviewSaving, setReviewSaving] = useState(false)
  const [bibliographySaving, setBibliographySaving] = useState(false)
  const [deletedId, setDeletedId] = useState<string | null>(null)
  const currentId = useRef<string | null>(null)
  const autoLandPreviewId = useRef<string | null>(null)
  const navigationVersion = useRef(0)
  const editorRef = useRef<LatexEditorHandle>(null)
  const [diagnosticTarget, setDiagnosticTarget] = useState<{ id: string; line: number; revision: number } | null>(null)
  const [citationTarget, setCitationTarget] = useState<{ id: string; key: string; revision: number } | null>(null)
  const composition = useRef({ active: false, endedAt: 0 })
  const commandKey = /Mac|iPhone|iPad/.test(navigator.platform) ? '⌘' : 'Ctrl'
  const copyTimer = useRef<ReturnType<typeof setTimeout> | null>(null)
  const sourceDocument = useSourceDocument(job, setJob)
  const { source, dirty, loading: sourceLoading } = sourceDocument
  const missingDocument = Boolean(job && (deletedId === job.id || sourceDocument.missing))
  const converting = busy || Boolean(job && isWorking(job.status))
  const compiling = previewStarting || Boolean(job && isWorking(job.previewStatus))
  const completed = job?.status === 'COMPLETED'
  const switchingDisabled = busy || saving || previewStarting
  const jobId = job?.id
  const jobStatus = job?.status
  const previewStatus = job?.previewStatus
  const reviewKey = job ? `${job.id}|${job.revision}|${job.previewStatus}|${job.updatedAt}|${reviewAttempt}` : ''
  const review = reviewResult?.key === reviewKey ? reviewResult.data : null
  const reviewError = reviewResult?.key === reviewKey ? reviewResult.error : ''
  const { confirmDiscard, dialog } = useDiscardConfirmation(dirty)
  const noteMissing = useCallback((id: string, error: unknown) => {
    if (!isMissingDocument(error)) return
    setDeletedId(id)
    if (error.status === 404) {
      try { if (sessionStorage.getItem(ACTIVE_JOB) === id) sessionStorage.removeItem(ACTIVE_JOB) }
      catch { /* In-memory text stays downloadable when browser storage is unavailable. */ }
    }
  }, [])
  const rememberJob = (id: string | null) => {
    try {
      if (id) sessionStorage.setItem(ACTIVE_JOB, id)
      else sessionStorage.removeItem(ACTIVE_JOB)
    } catch { /* Opening documents still works when browser storage is disabled. */ }
  }

  useEffect(() => {
    const controller = new AbortController()
    const initialNavigation = navigationVersion.current
    void Promise.all([api<SystemStatus>('/system', { signal: controller.signal }),
      api<Job[]>('/jobs', { signal: controller.signal })])
      .then(async ([status, jobs]) => {
        if (controller.signal.aborted) return
        setSystem(status); setHistory(jobs)
        let id: string | null
        try {
          if (status.inboxEnabled && sessionStorage.getItem(INBOX_OPEN) && navigationVersion.current === initialNavigation) setMode('inbox')
          id = sessionStorage.getItem(ACTIVE_JOB)
        }
        catch { return /* History remains available when session storage is disabled. */ }
        if (!id) return
        try {
          const previous = await api<Job>(`/jobs/${encodeURIComponent(id)}`, { signal: controller.signal })
          if (!controller.signal.aborted && navigationVersion.current === initialNavigation) {
            currentId.current = previous.id; setJob(previous); setTemplate(previous.template)
            setLayout(savedLayout(previous.layout))
          }
        } catch (e) {
          if (!controller.signal.aborted && navigationVersion.current === initialNavigation)
            setError(e instanceof Error ? `Could not reopen your active document: ${e.message}` : 'Could not reopen your active document. Find it in All documents.')
        }
      })
      .catch((e: Error) => { if (e.name !== 'AbortError') setError('Could not connect to the conversion service. Check that Spring Boot is running.') })
    return () => { controller.abort(); if (copyTimer.current) clearTimeout(copyTimer.current) }
  }, [])

  useEffect(() => {
    if (!system?.inboxEnabled) return
    try {
      if (mode === 'inbox') sessionStorage.setItem(INBOX_OPEN, '1')
      else sessionStorage.removeItem(INBOX_OPEN)
    } catch { /* Navigation still works without tab storage. */ }
  }, [mode, system?.inboxEnabled])

  useEffect(() => {
    if (!dirty) return
    const onLeave = (event: BeforeUnloadEvent) => { event.preventDefault() }
    window.addEventListener('beforeunload', onLeave)
    return () => window.removeEventListener('beforeunload', onLeave)
  }, [dirty])

  useEffect(() => {
    if (!jobId) return
    const controller = new AbortController()
    const check = () => {
      void api<Job>(`/jobs/${jobId}`, { signal: controller.signal }).catch(error => {
        if (!controller.signal.aborted && currentId.current === jobId) noteMissing(jobId, error)
      })
    }
    const onStorage = (event: StorageEvent) => {
      if (event.key !== DELETED_JOB || !event.newValue) return
      try {
        if ((JSON.parse(event.newValue) as { id?: string }).id === jobId) check()
      } catch { /* Ignore malformed browser notices. Confirm deletion with the server. */ }
    }
    window.addEventListener('focus', check)
    window.addEventListener('storage', onStorage)
    return () => { controller.abort(); window.removeEventListener('focus', check); window.removeEventListener('storage', onStorage) }
  }, [jobId, noteMissing])

  const maybeAutoLandPreview = useCallback((next: Job) => {
    if (autoLandPreviewId.current !== next.id) return
    if (next.status === 'COMPLETED' && (next.previewStatus === 'COMPILING' || next.previewStatus === 'READY')) {
      autoLandPreviewId.current = null
      setView('pdf')
    } else if (next.status === 'FAILED' || next.previewStatus === 'FAILED') {
      autoLandPreviewId.current = null
    }
  }, [])

  useEffect(() => {
    if (!jobId || (!isWorking(jobStatus ?? '') && !isWorking(previewStatus ?? ''))) return
    const controller = new AbortController()
    let timeout: ReturnType<typeof setTimeout>
    const poll = async () => {
      try {
        const next = await api<Job>(`/jobs/${jobId}`, { signal: controller.signal })
        if (controller.signal.aborted || currentId.current !== next.id) return
        setJob(next)
        setHistory(previous => previous.map(item => item.id === next.id ? next : item))
        maybeAutoLandPreview(next)
        if (isWorking(next.status) || isWorking(next.previewStatus)) timeout = setTimeout(poll, 1200)
      } catch (e) {
        if (!controller.signal.aborted) {
          if (isMissingDocument(e)) { noteMissing(jobId, e); return }
          setError(e instanceof Error ? e.message : 'Could not check progress.')
          timeout = setTimeout(poll, 4000)
        }
      }
    }
    timeout = setTimeout(poll, 500)
    return () => { controller.abort(); clearTimeout(timeout) }
  }, [jobId, jobStatus, previewStatus, noteMissing, maybeAutoLandPreview])

  useEffect(() => {
    if (!jobId || jobStatus !== 'COMPLETED') return
    const controller = new AbortController()
    void api<ConversionReview>(`/jobs/${jobId}/review`, { signal: controller.signal })
      .then(data => { if (!controller.signal.aborted) setReviewResult({ key: reviewKey, data, error: '' }) })
      .catch((error: Error) => { if (!controller.signal.aborted) setReviewResult({ key: reviewKey, data: null, error: error.message }) })
    return () => controller.abort()
  }, [jobId, jobStatus, reviewKey])

  const selectView = (nextView: 'source' | 'pdf' | 'review') => {
    autoLandPreviewId.current = null
    setView(nextView)
  }

  const discardChanges = async () => {
    if (!(await confirmDiscard())) return false
    sourceDocument.discardEdits()
    return true
  }

  const selectFile = (next: File | undefined) => {
    if (!next) return
    if (!next.name.toLowerCase().endsWith('.docx')) { setError('Choose a Word .docx document. For PDFs or legacy .doc files, switch to PDF Studio or Format Hub.'); return }
    if (next.size === 0 || next.size > MAX_FILE) { setError('Choose a non-empty DOCX file smaller than 20 MB.'); return }
    setError(''); setFile(next)
  }

  const startConversion = async (selected = file) => {
    if (!validLayout(layout)) { setError('Choose valid layout options before converting.'); return }
    if (!selected || switchingDisabled || !(await confirmDiscard())) return
    setBusy(true); setError('')
    try {
      const body = new FormData()
      body.append('file', selected); body.append('template', template)
      body.append('layout', JSON.stringify(layout))
      body.append('autoPrepare', String(autoPrepare))
      const next = await api<Job>('/jobs', { method: 'POST', body })
      sourceDocument.discardEdits()
      navigationVersion.current++
      currentId.current = next.id
      autoLandPreviewId.current = autoPrepare ? next.id : null
      rememberJob(next.id)
      setJob(next); setReviewResult(null); setView('source')
      maybeAutoLandPreview(next)
      setLayout(next.layout ?? layout)
      setHistory(previous => [next, ...previous.filter(item => item.id !== next.id)])
    } catch (e) { setError(e instanceof Error ? e.message : 'Upload failed. Try again.') }
    finally { setBusy(false) }
  }

  const openJob = async (next: Job) => {
    if (switchingDisabled) return
    if (next.id === job?.id) { setMode('convert'); return }
    if (!(await discardChanges())) return
    setMode('convert')
    navigationVersion.current++
    currentId.current = next.id
    autoLandPreviewId.current = null
    rememberJob(next.id)
    setReviewResult(null)
    setJob(next); setFile(null); setTemplate(next.template); setError(''); setView('source')
    setLayout(savedLayout(next.layout))
  }

  const copyLayout = async () => {
    if (!job || missingDocument || !sourceDocument.ready || sourceDocument.recovery || dirty || switchingDisabled || compiling || !validLayout(layout)) return false
    setBusy(true); setError('')
    try {
      const next = await api<Job>(`/jobs/${job.id}/layout-copy`, { method: 'POST', headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ revision: job.revision, template, layout }) })
      if (currentId.current !== job.id) return false
      navigationVersion.current++; currentId.current = next.id; autoLandPreviewId.current = null; rememberJob(next.id)
      setJob(next); setFile(null); setReviewResult(null); setView('source')
      setLayout(next.layout ?? layout)
      setHistory(previous => [next, ...previous.filter(item => item.id !== next.id)])
      toast.success('Created a separate layout copy from the original Word document')
      return true
    } catch (error) { noteMissing(job.id, error); throw error }
    finally { setBusy(false) }
  }

  const reset = async () => {
    if (switchingDisabled || !(await discardChanges())) return
    setMode('convert')
    navigationVersion.current++
    currentId.current = null
    autoLandPreviewId.current = null
    rememberJob(null)
    setReviewResult(null)
    setJob(null); setFile(null); setError(''); setView('source')
    setLayout({ ...DEFAULT_LAYOUT })
  }

  const trySample = async () => {
    setError('')
    try {
      const response = await fetch('/api/sample.docx')
      if (!response.ok) throw new Error('Could not load the sample document.')
      const sample = new File([await response.blob()], 'field-notes.docx', { type: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document' })
      setFile(sample)
      await startConversion(sample)
    } catch (e) { setError(e instanceof Error ? e.message : 'Could not load the sample.') }
  }

  const save = async () => {
    if (!job || missingDocument || !source.trim() || !sourceDocument.ready || sourceDocument.recovery || saving || compiling || busy) return null
    setSaving(true); setError('')
    try {
      const next = await api<Job>(`/jobs/${job.id}/source`, { method: 'PUT',
        headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ source, revision: sourceDocument.revision }) })
      if (currentId.current !== next.id) return null
      setJob(next); sourceDocument.markSaved(next, source)
      setHistory(previous => previous.map(item => item.id === next.id ? next : item))
      toast.success('Your source is saved')
      return next
    } catch (e) { noteMissing(job.id, e); setError(e instanceof Error ? e.message : 'Could not save changes.'); return null }
    finally { setSaving(false) }
  }

  const buildPreview = async () => {
    if (!job || missingDocument || !source.trim() || compiling || saving || !system?.tectonic || !sourceDocument.ready || sourceDocument.recovery || busy) return
    if (!dirty && job.previewStatus === 'READY') { selectView('pdf'); return }
    setError(''); setPreviewStarting(true)
    try {
      const next = dirty ? await save() : job
      if (!next) return
      setJob(await api<Job>(`/jobs/${next.id}/preview`, { method: 'POST' }))
      selectView('pdf')
    } catch (e) { noteMissing(job.id, e); setError(e instanceof Error ? e.message : 'Could not start PDF compilation.') }
    finally { setPreviewStarting(false) }
  }

  const verifyPreview = async () => {
    if (!job || missingDocument || dirty || compiling || saving || busy || job.previewStatus !== 'READY') return
    setError(''); setPreviewStarting(true)
    try {
      const next = await api<Job>(`/jobs/${job.id}/preview`, { method: 'POST' })
      if (currentId.current !== next.id) return
      setJob(next)
      setHistory(previous => previous.map(item => item.id === next.id ? next : item))
      setReviewAttempt(attempt => attempt + 1)
    } catch (e) { noteMissing(job.id, e); setError(e instanceof Error ? e.message : 'Could not verify the PDF preview.') }
    finally { setPreviewStarting(false) }
  }

  const copy = async () => {
    try {
      await navigator.clipboard.writeText(source)
      setCopied(true)
      toast.success('LaTeX source copied')
      if (copyTimer.current) clearTimeout(copyTimer.current)
      copyTimer.current = setTimeout(() => setCopied(false), 2000)
    } catch { setError('Clipboard access is unavailable. Select the source and copy it manually.') }
  }

  const download = async () => {
    if (!job || missingDocument || !source.trim() || !sourceDocument.ready || sourceDocument.recovery || busy) return
    const next = dirty ? await save() : job
    if (next) window.location.assign(`/api/jobs/${next.id}/download`)
  }

  const renamed = (next: Job) => {
    if (currentId.current === next.id) setJob(next)
    setHistory(previous => previous.map(item => item.id === next.id ? next : item))
  }

  const restoreVersion = async (version: number) => {
    if (!job || missingDocument || !sourceDocument.ready || sourceDocument.recovery || saving || compiling || busy || !(await confirmDiscard())) return false
    setSaving(true); setError('')
    try {
      const result = await api<{ job: Job; source: string }>(`/jobs/${job.id}/versions/${version}/restore`, {
        method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ revision: sourceDocument.revision }),
      })
      if (currentId.current !== result.job.id) return false
      setJob(result.job); sourceDocument.markSaved(result.job, result.source)
      setHistory(previous => previous.map(item => item.id === result.job.id ? result.job : item))
      selectView('source'); toast.success(`Version ${version} restored as version ${result.job.revision}`)
      return true
    } catch (error) { noteMissing(job.id, error); throw error }
    finally { setSaving(false) }
  }

  const applyCaptionRepairs = async (revision: number, sourceHash: string, proposalIds: string[]) => {
    if (!job || missingDocument || !sourceDocument.ready || sourceDocument.recovery || dirty || saving || compiling || busy || job.revision !== revision) return false
    setSaving(true); setError('')
    try {
      const result = await api<{ job: Job; source: string }>(`/jobs/${job.id}/caption-repairs`, { method: 'POST',
        headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ revision, sourceHash, proposalIds }) })
      if (currentId.current !== result.job.id) return false
      setJob(result.job); sourceDocument.markSaved(result.job, result.source)
      setHistory(previous => previous.map(item => item.id === result.job.id ? result.job : item))
      selectView('source'); toast.success(`Caption repairs saved as version ${result.job.revision}`)
      return true
    } catch (error) { noteMissing(job.id, error); throw error }
    finally { setSaving(false) }
  }

  const updateBibliography = async (run: (job: Job) => Promise<{ job: Job; source: string }>) => {
    if (!job || missingDocument || !sourceDocument.ready || sourceDocument.recovery || dirty || saving || compiling || busy || editorRef.current?.isComposing()) return false
    setSaving(true); setBibliographySaving(true); setError('')
    try {
      const result = await run(job)
      if (currentId.current !== result.job.id) return false
      setJob(result.job); sourceDocument.markSaved(result.job, result.source)
      setHistory(previous => previous.map(item => item.id === result.job.id ? result.job : item))
      toast.success(`Bibliography changes saved as version ${result.job.revision}`); return true
    } catch (error) { noteMissing(job.id, error); throw error }
    finally { setSaving(false); setBibliographySaving(false) }
  }
  const importBibliography = (file: File) => updateBibliography(job => {
    const body = new FormData(); body.append('file', file); body.append('revision', String(job.revision))
    return api<{ job: Job; source: string }>(`/jobs/${job.id}/bibliography`, { method: 'POST', body })
  })
  const setupBibliography = (revision: number, sourceHash: string) => updateBibliography(job =>
    api<{ job: Job; source: string }>(`/jobs/${job.id}/bibliography/setup`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ revision, sourceHash }) }))

  const deleted = (removed: Job) => {
    // This callback runs only after the server confirms all job-owned files are gone.
    try { clearJobDrafts(removed.id) }
    catch { toast.warning('Document removed. Browser draft cleanup is unavailable; clear local storage manually if needed.') }
    navigationVersion.current++
    try { if (sessionStorage.getItem(ACTIVE_JOB) === removed.id) sessionStorage.removeItem(ACTIVE_JOB) }
    catch { /* Server deletion has succeeded; storage cleanup cannot undo it. */ }
    setHistory(previous => previous.filter(item => item.id !== removed.id))
    if (currentId.current === removed.id) {
      currentId.current = null; autoLandPreviewId.current = null; rememberJob(null)
      setJob(null); setFile(null); setReviewResult(null); setView('source'); setError('')
    }
  }

  const readyForActions = completed && !missingDocument && sourceDocument.ready && !sourceDocument.recovery && !busy && Boolean(source.trim())
  const decideFinding = async (findingId: string, status: 'reviewed' | 'needs-work' | 'unreviewed') => {
    if (!job || !readyForActions || dirty || saving || compiling || reviewSaving || review?.revision !== job.revision || review.decisionError) return
    const item = review.items?.find(item => item.id === findingId)
    if (!item) return
    const id = job.id, navigation = navigationVersion.current, key = reviewKey
    setReviewSaving(true)
    try {
      const data = await api<ConversionReview>(`/jobs/${id}/review/decisions/${findingId}`, { method: 'PUT',
        headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ revision: job.revision, status, fingerprint: item.fingerprint }) })
      if (currentId.current === id && navigationVersion.current === navigation) setReviewResult({ key, data, error: '' })
    } catch (error) {
      if (currentId.current === id && navigationVersion.current === navigation) setReviewResult({ key, data: review, error: error instanceof Error ? error.message : 'Could not save the review decision.' })
    } finally { setReviewSaving(false) }
  }
  const revealDiagnostic = useEffectEvent((id: string, line: number, revision: number) => {
    if (currentId.current !== id || job?.revision !== revision || dirty || !readyForActions || saving || compiling) return
    editorRef.current?.goToLine(line)
  })
  const navigateSource = (line: number, revision: number) => {
    if (!job || dirty || job.revision !== revision || !readyForActions || saving || compiling) return
    setDiagnosticTarget({ id: job.id, line, revision })
    selectView('source')
  }
  const revealCitation = useEffectEvent((id: string, key: string, revision: number) => {
    if (currentId.current !== id || job?.revision !== revision || !readyForActions || saving || compiling || !/^[A-Za-z0-9_][A-Za-z0-9:._+-]{0,127}$/.test(key)) {
      toast.error('Citation was not inserted. Wait for the document to finish updating, then try again.'); return
    }
    if (composition.current.active || !editorRef.current?.insertText(`\\cite{${key}}`)) toast.error('Citation was not inserted. Finish text composition and wait for the source editor, then try again.')
  })
  const insertCitation = (key: string, revision: number) => {
    if (!job || job.revision !== revision || !readyForActions || saving || compiling) return
    setCitationTarget({ id: job.id, key, revision }); selectView('source')
  }
  useEffect(() => {
    if (!citationTarget || view !== 'source') return
    const frame = requestAnimationFrame(() => { revealCitation(citationTarget.id, citationTarget.key, citationTarget.revision); setCitationTarget(current => current === citationTarget ? null : current) })
    return () => cancelAnimationFrame(frame)
  }, [citationTarget, view])
  useEffect(() => {
    if (!diagnosticTarget || view !== 'source') return
    const frame = requestAnimationFrame(() => {
      revealDiagnostic(diagnosticTarget.id, diagnosticTarget.line, diagnosticTarget.revision)
      setDiagnosticTarget(current => current === diagnosticTarget ? null : current)
    })
    return () => cancelAnimationFrame(frame)
  }, [diagnosticTarget, view])

  useEffect(() => {
    const start = () => { composition.current.active = true }
    const end = () => { composition.current.active = false; composition.current.endedAt = Date.now() }
    window.addEventListener('compositionstart', start, true)
    window.addEventListener('compositionend', end, true)
    return () => { window.removeEventListener('compositionstart', start, true); window.removeEventListener('compositionend', end, true) }
  }, [])

  const shortcut = useEffectEvent((event: KeyboardEvent) => {
      if (mode !== 'convert') return
      const modifier = commandKey === '⌘' ? event.metaKey : event.ctrlKey
      if (!modifier || event.altKey || event.shiftKey || event.repeat || event.defaultPrevented
        || event.isComposing || event.keyCode === 229 || composition.current.active
        || Date.now() - composition.current.endedAt < 50 || editorRef.current?.isComposing()
        || document.querySelector('[role="dialog"][data-state="open"], [role="alertdialog"][data-state="open"]')) return
      const key = event.key.toLowerCase()
      if (key !== 's' && key !== 'enter') return
      event.preventDefault(); event.stopPropagation()
      if (!readyForActions || saving || compiling) return
      if (key === 's' && dirty) void save()
      if (key === 'enter') void buildPreview()
    })
  useEffect(() => {
    window.addEventListener('keydown', shortcut, true)
    return () => window.removeEventListener('keydown', shortcut, true)
  }, [])

  return <>
    <WorkspaceView model={{ system, setSystem, history, job, file, template, layout, setLayout, copyLayout, source, sourceLoading, error, saving,
      dragging, copied, mode, setMode, view, dirty, converting, compiling, switchingDisabled, completed, readyForActions, review,
      autoPrepare, setAutoPrepare,
      sourceError: sourceDocument.loadError, storageError: sourceDocument.storageError,
      recovery: sourceDocument.recovery, sourceRevision: sourceDocument.revision,
      missingDocument, renamed, deleted,
      versionsAvailable: completed && sourceDocument.ready && !sourceDocument.recovery && !missingDocument && !busy,
      restoreVersion,
      editorRef, commandKey,
      navigateSource,
      reviewSaving, reviewError, retryReview: () => setReviewAttempt(value => value + 1), decideFinding,
      applyCaptionRepairs,
      bibliographySaving, importBibliography, setupBibliography, insertCitation,
      retrySource: sourceDocument.retry, restoreDraft: sourceDocument.restoreDraft, discardDraft: sourceDocument.discardDraft,
      selectFile, setDragging, setTemplate, setView: selectView, setSource: sourceDocument.changeSource, setError,
      reset: () => void reset(), openJob: next => void openJob(next), trySample: () => void trySample(),
      startConversion: () => void startConversion(), save: () => void save(), copy: () => void copy(),
      download: () => void download(), downloadTex: () => downloadText(source, 'main.tex'),
      buildPreview: () => void buildPreview(), verifyPreview: () => void verifyPreview() }} />
    {dialog}
  </>
}
