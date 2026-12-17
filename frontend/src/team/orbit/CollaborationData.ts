import { useEffect, useState } from 'react'
import { message } from '../api'
import type { ProjectProps } from './types'

export function useBoard<T>({ api, path, version }: ProjectProps, endpoint: string, requestPath?: () => string) {
  const [result, setResult] = useState<{ endpoint: string; data?: T; error?: string }>()
  const [attempt, setAttempt] = useState(0)
  useEffect(() => {
    const controller = new AbortController()
    const { signal } = controller
    api.get<T>(path + (requestPath?.() ?? endpoint), signal).then(data => {
      if (!signal.aborted) setResult({ endpoint, data })
    }).catch(error => {
      if (!signal.aborted) setResult({ endpoint, error: message(error) })
    })
    return () => controller.abort()
  }, [api, path, endpoint, version, attempt, requestPath])
  return {
    data: result?.endpoint === endpoint ? result.data : undefined,
    error: result?.endpoint === endpoint ? result.error : undefined,
    reload: () => setAttempt(value => value + 1),
  }
}

export function useAction() {
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  async function run(action: () => Promise<void>) {
    if (busy) return
    setBusy(true)
    setError('')
    try {
      await action()
    } catch (e) {
      setError(message(e))
    } finally {
      setBusy(false)
    }
  }
  return { run, busy, error }
}
