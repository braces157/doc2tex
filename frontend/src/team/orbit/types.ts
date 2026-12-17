import type { Api } from '../api'
import type { Member, User, Workspace } from '../model'

export type Section = 'overview' | 'tasks' | 'calendar' | 'finance' | 'knowledge' | 'chat' | 'forms' | 'automations' | 'assistant' | 'integrations'
export const sourceTag = /\[(note|file|form):([a-f0-9]{8}-(?:[a-f0-9]{4}-){3}[a-f0-9]{12})\]\s*$/
export type Project = {
  id: string; name: string; goal: string; currency: string; budget: string
  startDate: string; endDate: string; revision: number
}
export type ProjectProps = {
  api: Api; workspace: Workspace; user: User; members: Member[]; project: Project
  path: string; section: Section; refresh: () => void; openInvoice: (id:string) => void
  go: (section: Section, focusId?: string) => void; focusId?: string; version: number
}
