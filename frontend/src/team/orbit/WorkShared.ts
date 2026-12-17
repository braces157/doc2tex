import { useEffect, useState } from 'react'
import { message } from '../api'
import type { ProjectProps } from './types'

export type Item = { id: string; revision: number; title: string }
export const statuses = { TODO: 'To do', DOING: 'In progress', DONE: 'Done' }
export type Task = Item & {
  description: string; assigneeId: string | null; status: keyof typeof statuses
  dueDate: string | null; dependsOn: string | null; milestone: boolean; repeatDays: number
}

export function dayKey(day: Date) {
  return [String(day.getFullYear()).padStart(4, '0'), String(day.getMonth() + 1).padStart(2, '0'),
    String(day.getDate()).padStart(2, '0')].join('-')
}

export function useToday() {
  const [today, setToday] = useState(() => dayKey(new Date()))
  useEffect(() => {
    const timer = window.setInterval(() => setToday(dayKey(new Date())), 30000)
    return () => window.clearInterval(timer)
  }, [])
  return today
}

export function useList<T>({ api, path, version }: ProjectProps, resource: string) {
  const [data, setData] = useState<T>()
  const [error, setError] = useState('')
  const [retry, setRetry] = useState(0)
  useEffect(() => {
    const controller = new AbortController()
    const { signal } = controller
    api.get<T>(path + '/' + resource, signal).then(value => {
      if (!signal.aborted) {
        setData(value)
        setError('')
      }
    }).catch(e => { if (!signal.aborted) setError(message(e)) })
    return () => controller.abort()
  }, [api, path, version, resource, retry])
  return { data, error, reload: () => setRetry(n => n + 1) }
}

export function useFocusedItem<T extends Item>(id: string | undefined, items: T[] | undefined) {
  const [draft, setDraft] = useState<T>()
  const [opened, setOpened] = useState<string>()
  if (id !== opened && items) {
    setOpened(id)
    setDraft(items.find(row => row.id === id))
  }
  return [draft, setDraft] as const
}
