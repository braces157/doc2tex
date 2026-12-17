import assert from 'node:assert/strict'
import { createHash, randomBytes, randomUUID } from 'node:crypto'
import { execFileSync } from 'node:child_process'
import { setTimeout as delay } from 'node:timers/promises'
import { fileURLToPath } from 'node:url'
import { createRequire } from 'node:module'
import { checkBrowser } from './browser-check.mjs'
import { checkOrbit } from './orbit-check.mjs'
import { checkPlanning } from './planning-check.mjs'
import { checkReviewedActions } from './review-check.mjs'

const { chromium } = createRequire(new URL('../frontend/package.json', import.meta.url))('@playwright/test')
process.chdir(fileURLToPath(new URL('../', import.meta.url)))
const random = () => randomBytes(32).toString('hex')
const project = 'doc2tex-check-' + random().slice(0, 12)
const env = { ...process.env, TEAM_PORT: '0', TEAM_DB_PASSWORD: random(), TEAM_RABBIT_PASSWORD: random(),
  TEAM_JWT_SECRET: random(), TEAM_AI_ENABLED: 'false' }
function compose(...args) {
  return execFileSync('docker', ['compose', '-p', project, '-f', 'compose.team.yaml', ...args],
    { env, encoding: 'utf8', windowsHide: true, stdio: ['ignore', 'pipe', 'inherit'] }).trim()
}

let url
async function request(path, token, method = 'GET', data, expected = [200, 201, 202, 204]) {
  const headers = token ? { Authorization: 'Bearer ' + token } : {}
  if (data && !(data instanceof FormData)) {
    headers['Content-Type'] = 'application/json'
    data = JSON.stringify(data)
  }
  const response = await fetch(url + '/api' + path, { method, headers, body: data, signal: AbortSignal.timeout(20000) })
  assert(expected.includes(response.status), method + ' ' + path + ' returned ' + response.status + ', expected ' + expected)
  if (response.status === 204) return
  if (!response.ok) return response.status
  if (response.headers.get('content-type').includes('application/json')) return response.json()
  return Buffer.from(await response.arrayBuffer())
}

async function register(name) {
  const credentials = { name, email: name + '@example.org', password: random() }
  const account = await request('/auth/register', null, 'POST', credentials)
  const session = await request('/auth/login', null, 'POST', credentials)
  assert.equal(account.user.id, session.user.id)
  return session
}

async function awaitExtraction(path, token, target = 'DRAFT') {
  const end = Date.now() + 90_000
  while (Date.now() < end) {
    const item = await request(path, token)
    if (item.status === target) return item
    assert(['QUEUED','PROCESSING'].includes(item.status), 'Unexpected extraction result ' + item.status)
    await delay(500)
  }
  throw Error('Extraction timed out for ' + path)
}

function upload(root, token, name, bytes) {
  const data = new FormData()
  data.set('file', new Blob([bytes]), name)
  return request(root, token, 'POST', data)
}

async function scan() {
  const browser = await chromium.launch()
  try {
    const page = await browser.newPage({ viewport: {width: 1320, height: 600} })
    await page.setContent('<main style="padding:52px;font:40px/2 sans-serif">Vendor: Northwind Supplies<br>Invoice number: INV-2048<br>Due date: 2027-01-15<br>Total: USD 1,250.00</main>')
    return await page.screenshot()
  } finally { await browser.close() }
}

async function verify() {
  await request('/workspaces', null, 'GET', undefined, [401])
  const owner = await register('Morgan')
  const author = await register('Jules')
  const reviewer = await register('Casey')
  const workspace = await request('/workspaces', owner.token, 'POST', { name: 'Workshop' })
  const base = '/workspaces/' + workspace.id
  const root = base + '/invoices'
  await request(root, author.token, 'GET', undefined, [403])
  for (const [account, role] of [[author, 'SUBMITTER'], [reviewer, 'REVIEWER']]) {
    await request(base + '/members', owner.token, 'POST', {email: account.user.email, role})
  }
  const elsewhere = await request('/workspaces', author.token, 'POST', {name: 'Other team'})
  const other = '/workspaces/' + elsewhere.id + '/invoices'
  const projects = base + '/projects'
  const plan = await request(projects + '/preview', owner.token, 'POST', {
    goal:'Organize a three-day hackathon for 200 students with $5,000.01',kind:'AUTO',useAI:false,
    startDate:'2027-05-01',endDate:'2027-05-31'
  })
  assert.equal(plan.budget,'5000.01')
  assert.equal(plan.events.length,4)
  assert.equal((await request(projects, author.token)).projects.length,0)
  const template = await request(projects + '/templates', owner.token, 'POST', plan)
  const copy = await request(projects + '/templates/' + template.id, author.token)
  assert(copy.tasks.every(t=>t.assigneeId === null))
  await request(projects, author.token, 'POST', {requestId:randomUUID(),plan:copy}, [403])
  const registration = { requestId: randomUUID(), plan }
  await request(projects, owner.token, 'POST', {requestId:randomUUID(),plan:{...plan,
    tasks:[...plan.tasks,{title:'Bad assignment',assigneeId:randomUUID(),milestone:false}]}},[400])
  const {id} = await request(projects, owner.token, 'POST', registration)
  assert.equal((await request(projects, owner.token, 'POST', registration)).id,id)
  assert.equal((await request(projects, author.token)).projects.length,1)
  const project = projects + '/' + id
  const overview = await request(project + '/overview', reviewer.token)
  assert.equal(overview.tasks,plan.tasks.length)
  assert.equal(overview.forms,1)
  assert.equal(overview.notes,1)
  assert.equal(overview.allocated,'5000.01')
  assert.equal(overview.workload.length,3)
  await request('/workspaces/'+elsewhere.id+'/projects/'+id+'/overview',author.token,'GET',undefined,[404])
  const issue = {repository:'example/demo',number:71,title:'Book demo equipment'}
  const imported = await request(project+'/integrations/github',reviewer.token,'POST',issue)
  assert(imported.id)
  await request(project+'/integrations/github',reviewer.token,'POST',issue,[409])
  assert.equal((await request(project+'/overview',author.token)).tasks,plan.tasks.length+1)
  console.log('PASS preview, atomic creation, cross-workspace isolation, templates and issue import')
  const png = await scan()
  const copies = await Promise.all(['one.png', 'two.png'].map(name => upload(root, author.token, name, png)))
  assert.deepEqual(copies.map(r => r.duplicate).sort(), [false, true])
  assert.equal(copies[0].item.id, copies[1].item.id)
  const path = root + '/' + copies[0].item.id
  const draft = await awaitExtraction(path, author.token)
  assert.match(draft.method, /OCR/)
  assert.equal(draft.amount, '1250.00')
  assert.equal(draft.currency, 'USD')
  assert.equal(draft.invoiceNumber, 'INV-2048')
  assert.equal(draft.dueDate, '2027-01-15')
  assert.equal(draft.vendor, 'Northwind Supplies')
  assert(draft.evidence.amount && draft.text.includes(draft.evidence.amount))
  assert.deepEqual(await request(path + '/original', author.token), png)
  assert.equal((await request(root + '?query=Northwind', reviewer.token)).total, 1)
  assert.equal((await request(other, author.token)).total, 0)
  await request(other + '/' + draft.id + '/original', author.token, 'GET', undefined, [404])
  console.log('PASS login, team isolation, concurrent uploads, scan OCR, evidence, search and original bytes')

  const input = {vendor:'Northwind Supplies',invoiceNumber:'INV-2048',amount:1250,currency:'USD',dueDate:'2027-01-15'}
  const update = {...input, revision:draft.revision}
  await request(path, reviewer.token, 'PUT', update, [403])
  const saved = await request(path, author.token, 'PUT', update)
  await request(path, author.token, 'PUT', update, [409])
  const text = 'Vendor: Northwind Supplies\nInvoice number: INV-2048\nTotal: USD 1,250.00\nDue date: 2027-01-15'
  const second = await upload(root, author.token, 'another.txt', text)
  const secondPath = root + '/' + second.item.id
  const secondDraft = await awaitExtraction(secondPath, author.token)
  const secondSaved = await request(secondPath, author.token, 'PUT',
    {...input, vendor:'NORTHWIND Supplies',invoiceNumber:'inv 2048',revision:secondDraft.revision})
  const submissions = await Promise.all([saved,secondSaved].map(item =>
    request(root + '/' + item.id + '/submit', author.token, 'POST', {revision:item.revision}, [200,409])))
  assert.equal(submissions.filter(value => value === 409).length, 1)
  const review = submissions.find(value => value.status === 'IN_REVIEW')
  const active = root + '/' + review.id
  const link = project + '/bills/' + review.id
  await request(link, author.token, 'POST', undefined, [403])
  await request(link, owner.token, 'POST')
  assert.equal(Number((await request(project + '/overview', owner.token)).spent),0)
  const blocked = review.id === draft.id ? secondPath : path
  assert.equal((await request(blocked, author.token)).duplicateId, review.id)
  const version = {revision:review.revision}
  await request(active + '/approve', author.token, 'POST', version, [403])
  await request(active + '/reject', reviewer.token, 'POST', version, [400])
  const rejected = await request(active + '/reject', reviewer.token, 'POST', {...version,comment:'Confirm delivery'})
  assert.equal(rejected.status, 'REJECTED')
  const corrected = await request(active, author.token, 'PUT', {...input,amount:1251,revision:rejected.revision})
  assert.equal(corrected.paymentChanged, true)
  assert.equal(corrected.extractedAmount, '1250.00')
  const resubmitted = await request(active + '/submit', author.token, 'POST', {revision:corrected.revision})
  await request(active + '/approve', reviewer.token, 'POST', {revision:resubmitted.revision}, [400])
  const approved = await request(active + '/approve', reviewer.token, 'POST', {revision:resubmitted.revision,comment:'Delivery confirmed'})
  assert.equal(approved.status,'APPROVED')
  const statement = await request(project + '/overview', author.token)
  assert.equal(statement.spent,'1251.00')
  assert.equal(statement.remaining,'3749.01')
  await request(link, owner.token, 'POST', undefined, [409])
  await request(link, owner.token, 'DELETE')
  assert.equal(Number((await request(project + '/overview', owner.token)).spent),0)
  await request(link, owner.token, 'POST')
  console.log('PASS approval applied the corrected invoice total once, unlink reversed it')
  assert(approved.events.some(event => event.actor === 'Casey' && event.comment === 'Confirm delivery'))
  const audit = await request(active + '/audit.json', owner.token)
  assert.equal(audit.sha256, createHash('sha256').update(active === path ? png : text).digest('hex'))
  assert.equal(audit.invoice.events.at(-1).fields.amount, '1251.00')
  assert.equal(audit.invoice.events.at(-1).actorId, reviewer.user.id)
  assert.equal(audit.invoice.events.find(event => event.action === 'EXTRACTED').fields.amount, '1250.00')
  await request(active, author.token, 'PUT', {...input,revision:approved.revision}, [409])
  const csv = (await request(root + '/approved.csv', owner.token)).toString()
  assert.match(csv, /INV-2048/)
  assert.equal(csv.trim().split('\r\n').length, 2)
  await checkOrbit({project,owner,reviewer,author,request,upload,scan})
  await checkPlanning({projects,request,owner,reviewer})
  await checkReviewedActions({projects,request,owner,reviewer,upload})
  await request(base + '/members/' + reviewer.user.id, owner.token, 'DELETE')
  await request(active, reviewer.token, 'GET', undefined, [403])
  await request(project + '/overview', reviewer.token, 'GET', undefined, [403])
  const orphan = await request(blocked, owner.token)
  await request(blocked + '/claim', owner.token, 'POST', {revision:orphan.revision}, [409])
  await request(base + '/members/' + author.user.id, owner.token, 'DELETE')
  const claimed = await request(blocked + '/claim', owner.token, 'POST', {revision:orphan.revision})
  assert.equal(claimed.submittedBy, owner.user.id)
  assert.equal(claimed.events.at(-1).action, 'REASSIGNED')
  const amended = await request(blocked, owner.token, 'PUT', {...input, invoiceNumber:'INV-3301',revision:claimed.revision})
  const reassigned = await request(blocked + '/submit', owner.token, 'POST', {revision:amended.revision})
  await request(base + '/members', owner.token, 'POST', {email:author.user.email,role:'REVIEWER'})
  await request(blocked + '/approve', author.token, 'POST', {revision:reassigned.revision}, [403])
  console.log('PASS orphan recovery preserves separation of duties after rejoining')
  console.log('PASS duplicate race, stale writes, independent rejection, resubmission, audit, CSV and immediate revocation')

  const broken = await upload(root, owner.token, 'broken.pdf', 'This is not a PDF')
  const failedPath = root + '/' + broken.item.id
  const failed = await awaitExtraction(failedPath, owner.token, 'FAILED')
  const retry = await request(failedPath + '/retry', owner.token, 'POST', {revision:failed.revision})
  assert.equal(retry.status,'QUEUED')
  await awaitExtraction(failedPath, owner.token, 'FAILED')
  compose('stop', 'rabbit')
  const queued = await upload(root, owner.token, 'late.txt', text.replace('2048','2049'))
  assert.equal(queued.item.status, 'QUEUED')
  await delay(3000)
  compose('start', 'rabbit')
  const recovered = await awaitExtraction(root + '/' + queued.item.id, owner.token)
  assert.equal(recovered.invoiceNumber, 'INV-2049')
  const submitted = await request(root + '/' + recovered.id + '/submit', owner.token, 'POST', {revision:recovered.revision})
  await request(root + '/' + recovered.id + '/approve', owner.token, 'POST', {revision:submitted.revision}, [403])
  assert.equal(recovered.events.filter(event => event.action === 'EXTRACTED').length, 1)
  console.log('PASS invalid file retry, broker outage recovery and owner self-approval denial')
}

try {
  compose('up', '-d', '--wait', '--no-build')
  url = 'http://' + compose('port', 'app', '8090')
  await verify()
  await checkBrowser(url)
} catch (error) {
  console.error('Team checks failed:', error.stack)
  process.exitCode = 1
} finally {
  compose('down', '--volumes')
}
