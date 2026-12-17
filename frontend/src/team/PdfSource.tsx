import { useEffect, useRef, useState } from 'react'
import type { PDFDocumentProxy, RenderTask } from 'pdfjs-dist'
import { loadPdfProxy, releasePdfProxy } from '../pdfWorker'
import type { Api } from './api'

export default function PdfSource({ api, path }: { api: Api; path: string }) {
  const ref = useRef<HTMLCanvasElement>(null)
  const [pdf, setPdf] = useState<PDFDocumentProxy>()
  const [page, setPage] = useState(1)
  const [error, setError] = useState(false)
  useEffect(() => {
    const controller = new AbortController()
    let file: File | undefined
    void api.file(path, controller.signal).then(async blob => {
      if (controller.signal.aborted) return
      file = new File([blob], 'invoice.pdf')
      const doc = await loadPdfProxy(file)
      if (!controller.signal.aborted) setPdf(doc)
    }).catch(() => { if (!controller.signal.aborted) setError(true) })
    return () => {
      controller.abort()
      if (file) releasePdfProxy(file)
    }
  }, [api, path])

  useEffect(() => {
    const canvas = ref.current
    if (!pdf || !canvas) return
    let active = true
    let render: RenderTask | undefined
    canvas.hidden = true
    void pdf.getPage(page).then(async sheet => {
      if (!active) return
      const bounds = sheet.getViewport({ scale: 1 })
      const viewport = sheet.getViewport({ scale: Math.min(1280 / bounds.width, 2000 / bounds.height) })
      canvas.width = Math.ceil(viewport.width)
      canvas.height = Math.ceil(viewport.height)
      render = sheet.render({ canvas, viewport })
      await render.promise
      if (active) canvas.hidden = false
    }).catch(() => { if (active) setError(true) })
    return () => { active = false; render?.cancel() }
  }, [page, pdf])

  if (error) return <p>Preview unavailable. Download the original or check the extracted text.</p>
  if (!pdf) return <p role="status">Loading PDF…</p>
  return <>
    {pdf.numPages > 1 && <div className="between">
      <button disabled={page === 1} onClick={() => setPage(page - 1)}>Previous</button>
      <small>{page} of {pdf.numPages}</small>
      <button disabled={page === pdf.numPages} onClick={() => setPage(page + 1)}>Next</button>
    </div>}
    <canvas ref={ref} aria-label={`Invoice page ${page}`} style={{width:'100%', height:'auto'}} />
  </>
}
