export type User = { id: string; name: string; email: string }
export type Role = 'OWNER' | 'SUBMITTER' | 'REVIEWER'
export type Workspace = { id: string; name: string; role: Role }
export type Member = User & { role: Role }

export const statuses = {
  DRAFT: 'Draft', IN_REVIEW: 'In review', APPROVED: 'Approved', REJECTED: 'Rejected',
  QUEUED: 'Queued', PROCESSING: 'Processing', FAILED: 'Failed',
}
export type Status = keyof typeof statuses
export type Invoice = {
  id: string
  filename: string
  createdAt: string
  updatedAt: string
  submittedBy: string
  submitterName: string
  status: Status
  revision: number
  vendor: string | null
  invoiceNumber: string | null
  amount: string | null
  currency: string | null
  dueDate: string | null
  method: string | null
  error: string | null
  duplicateId: string | null
  extractedAmount: string | null
  uploaderRemoved: boolean
  extractedCurrency: string | null
  paymentChanged: boolean
}
export type Detail = Invoice & {
  text: string
  evidence: Record<string, string>
  events: { action: string; actor: string; actorId: string | null; at: string; comment: string; fields: Record<string,string> }[]
}
export type Page = { items: Invoice[]; total: number; counts: Record<Status, number> }

export function processing(status: Status) {
  return status === 'QUEUED' || status === 'PROCESSING'
}

export function permission(item: Detail, user: User, role: Role) {
  if (item.uploaderRemoved && role === 'OWNER' && ['DRAFT','REJECTED','FAILED'].includes(item.status)) return 'claim'
  if (item.submittedBy === user.id) {
    if (item.status === 'DRAFT' || item.status === 'REJECTED') return 'edit'
    if (item.status === 'FAILED') return 'retry'
  } else if (item.status === 'IN_REVIEW' && role !== 'SUBMITTER') {
    const contributed = item.events.some(event => event.actorId === user.id &&
      ['UPLOADED', 'EDITED', 'SUBMITTED', 'REASSIGNED'].includes(event.action))
    if (!contributed) return 'review'
  }
  return 'read'
}

export function label(value: string) {
  const words = value.replaceAll('_', ' ').toLowerCase()
  return words.charAt(0).toUpperCase() + words.slice(1)
}

export function date(value: string | null, time = false) {
  if (!value) return '—'
  return new Date(time ? value : value + 'T00:00:00').toLocaleString('en', {
    dateStyle: 'medium', timeStyle: time ? 'short' : undefined,
  })
}

export function total(item: Pick<Invoice, 'currency' | 'amount'>) {
  if (item.amount == null) return '—'
  const [whole, fraction] = item.amount.split('.')
  return [item.currency, BigInt(whole).toLocaleString('en') + '.' + fraction].filter(Boolean).join(' ')
}
