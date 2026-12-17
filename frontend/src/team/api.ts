import { useEffect, useState } from 'react'

export class ApiError extends Error {
  status: number
  constructor(status: number, message: string) {
    super(message)
    this.status = status
  }
}

export function message(error: unknown) {
  return error instanceof ApiError ? error.message : 'Could not reach the server. Check your connection and try again.'
}

export function createApi(token?: string, expire?: () => void) {
  async function request(path: string, method: string, data?: unknown, signal?: AbortSignal) {
    const headers = new Headers()
    if (token) headers.set('Authorization', 'Bearer ' + token)
    const multipart = data instanceof FormData
    if (data && !multipart) headers.set('Content-Type', 'application/json')
    const response = await fetch('/api/' + path, {
      method, headers, signal, cache: 'no-store', redirect: 'error',
      body: multipart ? data : JSON.stringify(data),
    })
    if (response.status === 401) expire?.()
    if (!response.ok) {
      const body = await response.json().catch(() => null)
      throw new ApiError(response.status, body?.message || 'Request failed. Please try again.')
    }
    return response
  }

  return {
    async get<T>(path: string, signal?: AbortSignal): Promise<T> {
      return (await request(path, 'GET', undefined, signal)).json()
    },
    async write<T>(path: string, data: unknown, method = 'POST'): Promise<T> {
      return (await request(path, method, data)).json()
    },
    async changeMember(path: string, account?: Record<string, FormDataEntryValue>) {
      await request(path, account ? 'POST' : 'DELETE', account)
    },
    async file(path: string, signal?: AbortSignal) {
      return (await request(path, 'GET', undefined, signal)).blob()
    },
  }
}

export type Api = ReturnType<typeof createApi>

export function useResource<T>(api: Api, path: string, interval?: (data: T) => number) {
  const [result, setResult] = useState<{ path: string; data?: T; error?: string }>()
  const [version, setVersion] = useState(0)
  useEffect(() => {
    const controller = new AbortController()
    const { signal } = controller
    let timer: number
    async function read() {
      try {
        const data = await api.get<T>(path, signal)
        if (signal.aborted) return
        setResult({ path, data })
        const delay = interval?.(data)
        if (delay) timer = window.setTimeout(read, delay)
      } catch (error) {
        if (!signal.aborted) setResult({ path, error: message(error) })
      }
    }
    void read()
    return () => {
      controller.abort()
      window.clearTimeout(timer)
    }
  }, [api, path, version, interval])

  return {
    data: result?.path === path ? result.data : undefined,
    error: result?.path === path ? result.error : undefined,
    reload() {
      setResult(undefined)
      setVersion(current => current + 1)
    },
  }
}
