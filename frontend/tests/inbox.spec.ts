import { expect, test, type Page } from '@playwright/test'
import type { InboxItem } from '../src/inboxApi'

const bill: InboxItem = {
  id: '259625cc-ad15-405e-b170-92981e03510a', filename: 'bill.txt', title: 'bill.txt', size: 42, revision: 0,
  status: 'NEW', notes: '', createdAt: '2026-12-14T10:00:00Z', updatedAt: '2026-12-14T10:00:00Z',
  dueDate: null, snippet: 'Invoice for the December machinery rental', hasText: true,
}

async function setup(page: Page, enabled = true) {
  const state = { item: null as InboxItem | null, conflict: false, fail: false, filter: '', query: '' }
  await page.route('**/api/**', route => {
    const req = route.request()
    const url = new URL(req.url())
    const json = (body: unknown, status = 200) => route.fulfill({ status, json: body })
    if (url.pathname === '/api/system') return json({ inboxEnabled: enabled, pandoc: false, tectonic: false })
    if (url.pathname === '/api/jobs') return json([])
    if (url.pathname === '/api/inbox/deadlines.ics') return state.item?.dueDate
      ? route.fulfill({ contentType: 'text/calendar', body: 'BEGIN:VCALENDAR\r\nEND:VCALENDAR\r\n' })
      : route.fulfill({ status: 204 })
    if (url.pathname === '/api/inbox/' + bill.id + '/original') return route.fulfill({ body: bill.snippet })
    if (url.pathname === '/api/inbox' && req.method() === 'POST') {
      const duplicate = !!state.item
      state.item ??= { ...bill }
      return json({ item: state.item, duplicate })
    }
    if (url.pathname === '/api/inbox') {
      if (state.fail) return json({ message: 'Temporarily unavailable' }, 503)
      state.filter = url.searchParams.get('filter') ?? ''
      state.query = url.searchParams.get('query') ?? ''
      const all = state.item ? 1 : 0
      const done = state.item?.status === 'DONE' ? 1 : 0
      const overdue = Number(!!state.item?.dueDate && !done)
      const items = state.item && state.item.snippet.includes(state.query) && (state.filter !== 'OVERDUE' || overdue) ? [state.item] : []
      return json({ items, total: items.length, counts: { all, open: all - done, overdue, dueSoon: 0, done }, today: '2026-12-17' })
    }
    if (url.pathname === '/api/inbox/' + bill.id && req.method() === 'PUT') {
      if (state.conflict || req.postDataJSON().revision !== state.item?.revision) return json({ message: 'Conflict' }, 409)
      state.item = { ...state.item, ...req.postDataJSON(), revision: req.postDataJSON().revision + 1 }
      return json(state.item)
    }
    if (url.pathname === '/api/inbox/' + bill.id && req.method() === 'DELETE') {
      if (url.searchParams.get('revision') !== String(state.item?.revision)) return json({}, 409)
      state.item = null
      return route.fulfill({ status: 204 })
    }
    return json({}, 404)
  })
  await page.goto('/')
  if (enabled) await page.getByRole('button', { name: 'Document inbox', exact: true }).click()
  return state
}

const file = { name: bill.filename, mimeType: 'text/plain', buffer: Buffer.from(bill.snippet) }
const editor = (page: Page) => page.getByRole('dialog', { name: 'Document details' })

test('file a bill, find its text, complete it and remove the inbox copy', async ({ page }, info) => {
  const state = await setup(page)
  await expect(page.getByText('Drop files here or choose files')).toBeVisible()
  await page.getByRole('button', { name: 'Orbit team workspace' }).click()
  await expect(page.getByRole('link', { name: 'Open Orbit' })).toHaveAttribute('href', 'http://127.0.0.1:8090/')
  await page.keyboard.press('Escape')
  await page.getByLabel('Add inbox files').setInputFiles(file)
  const original = page.waitForEvent('download')
  await editor(page).getByRole('button', { name: 'Download original' }).click()
  expect((await original).suggestedFilename()).toBe('bill.txt')
  await editor(page).getByLabel('Title').fill('Rental bill')
  await editor(page).getByLabel('Due date').fill('2026-12-15')
  await editor(page).getByLabel('Notes').fill('Ask for a receipt')
  await editor(page).getByLabel('Status').selectOption('IN_PROGRESS')
  await page.screenshot({ path: info.outputPath('details.png') })
  await editor(page).getByRole('button', { name: 'Save changes' }).click()
  await expect(page.getByRole('button', { name: 'Open Rental bill' })).toBeVisible()
  await page.reload()
  await page.getByRole('button', { name: 'Overdue 1' }).click()
  await page.getByRole('searchbox', { name: 'Search inbox' }).fill('machinery')
  await expect(page.getByText('machinery', { exact: true })).toBeVisible()
  expect(state).toMatchObject({ filter: 'OVERDUE', query: 'machinery', item: { dueDate: '2026-12-15', notes: 'Ask for a receipt', status: 'IN_PROGRESS' } })
  await expect(page.getByText(/Overdue ·/)).toBeVisible()
  const calendar = page.waitForEvent('download')
  await page.getByRole('button', { name: /Export all open deadlines/ }).click()
  expect((await calendar).suggestedFilename()).toBe('deadlines.ics')
  await page.screenshot({ path: info.outputPath('inbox.png') })
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBeTruthy()
  await page.getByRole('button', { name: 'Mark done Rental bill' }).click()
  await expect(page.getByText('No matching documents')).toBeVisible()
  await page.getByRole('button', { name: 'Clear filters' }).click()
  await page.getByRole('button', { name: 'Reopen Rental bill' }).click()
  await page.getByRole('button', { name: 'Open Rental bill' }).click()
  await expect(editor(page).getByLabel('Status')).toHaveValue('IN_PROGRESS')
  await editor(page).getByRole('button', { name: 'Delete' }).click()
  await page.getByRole('button', { name: 'Delete document' }).click()
  await expect(page.getByText('Drop files here or choose files')).toBeVisible()
})

test('partial import, duplicate, stale edit and failed reload keep recovery actions available', async ({ page }) => {
  const state = await setup(page)
  await page.getByLabel('Add inbox files').setInputFiles([file, { ...file, name: 'unsupported.xls' }])
  await expect(page.getByText(/unsupported.xls/)).toBeVisible()
  await page.getByLabel('Add inbox files').setInputFiles(file)
  await expect(page.getByText(/already in inbox/)).toBeVisible()
  state.conflict = true
  await editor(page).getByLabel('Notes').fill('Keep my notes')
  await editor(page).getByRole('button', { name: 'Save changes' }).click()
  await expect(editor(page).getByRole('alert')).toContainText('changed in another tab')
  await expect(editor(page).getByLabel('Notes')).toHaveValue('Keep my notes')
  await page.keyboard.press('Escape')
  state.fail = true
  await page.getByRole('button', { name: 'Discard changes' }).click()
  await expect(page.getByText('Temporarily unavailable')).toBeVisible()
  state.fail = false
  await page.getByRole('button', { name: 'Retry', exact: true }).click()
  await expect(page.getByRole('button', { name: 'Open bill.txt' })).toBeVisible()
})

test('hide inbox when unavailable', async ({ page }) => {
  await setup(page, false)
  await expect(page.getByText('Install the document converter.')).toBeVisible()
  await expect(page.getByRole('button', { name: 'Document inbox' })).toHaveCount(0)
})
