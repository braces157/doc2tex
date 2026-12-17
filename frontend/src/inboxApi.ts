import { api } from './api'
import { downloadBlob } from './pdfApi'

export type InboxStatus = 'NEW' | 'IN_PROGRESS' | 'DONE'
export type InboxFilter = 'ALL' | 'OPEN' | 'OVERDUE' | 'DUE_SOON' | 'DONE'

export interface InboxDetails {
  title: string
  notes: string
  dueDate: string | null
  status: InboxStatus
}

export interface InboxItem extends InboxDetails {
  id: string
  filename: string
  size: number
  createdAt: string
  updatedAt: string
  revision: number
  snippet: string
  hasText: boolean
}

export interface InboxPage {
  items: InboxItem[]
  total: number
  counts: { all: number; open: number; overdue: number; dueSoon: number; done: number }
  today: string
}

export const pageSize = 15
export const statusLabel = { NEW: 'New', IN_PROGRESS: 'In progress', DONE: 'Done' }

export function listInbox(query: string, filter: InboxFilter, page: number, signal: AbortSignal) {
  const params = new URLSearchParams({ query, filter, page: String(page), size: String(pageSize) })
  return api<InboxPage>(`/inbox?${params}`, { signal, cache: 'no-store' })
}

export async function addToInbox(file: File) {
  if (!/\.(pdf|docx|txt|md)$/i.test(file.name)) throw new Error('Choose a PDF, DOCX, TXT or MD file.')
  if (!file.size || file.size > 20 * 1024 * 1024) throw new Error('Choose a non-empty file up to 20 MB.')
  const body = new FormData()
  body.append('file', file)
  return api<{ item: InboxItem; duplicate: boolean }>('/inbox', { method: 'POST', body })
}

export function saveItem(item: InboxItem, details: InboxDetails) {
  return api<InboxItem>(`/inbox/${item.id}`, {
    method: 'PUT', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ ...details, revision: item.revision }),
  })
}

export function deleteItem(item: InboxItem) {
  return api<void>(`/inbox/${item.id}?revision=${item.revision}`, { method: 'DELETE' })
}

export async function downloadInboxFile(item?: InboxItem) {
  const path = item ? `${item.id}/original` : 'deadlines.ics'
  const response = await fetch(`/api/inbox/${path}`, { cache: 'no-store' })
  if (!response.ok) {
    const failure = await response.json().catch(() => ({})) as { message?: string }
    throw new Error(failure.message || 'Download failed. Try again.')
  }
  if (response.status === 204) {
    throw new Error('Set a due date on an open document before exporting deadlines.')
  }
  downloadBlob(await response.blob(), item?.filename ?? 'deadlines.ics')
}
