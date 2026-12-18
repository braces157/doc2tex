// Run only against a disposable local database. Creates a user and several projects.
import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'

const port = process.argv[2]
if (!/^\d{4,5}$/.test(port)) throw Error('Usage: node team/ai/live.mjs PORT')
let token
async function call(path, data, method = data ? 'POST' : 'GET') {
  const upload = data instanceof FormData
  const response = await fetch('http://127.0.0.1:' + port + '/api' + path, {
    method, headers: { ...(!upload && { 'Content-Type': 'application/json' }), ...(token && { Authorization: 'Bearer ' + token }) },
    body: upload ? data : JSON.stringify(data), signal: AbortSignal.timeout(85000),
  })
  assert(response.ok, method + ' ' + path + ' returned ' + response.status)
  if (response.status !== 204) return response.json()
}

const account = await call('/auth/register', { name: 'Minh', email: randomUUID() + '@example.org', password: randomUUID() })
token = account.token
const workspace = await call('/workspaces', { name: 'Local model check' })
const projects = '/workspaces/' + workspace.id + '/projects'
assert((await call(projects)).ai)
async function create(goal) {
  const plan = await call(projects + '/preview', { kind: 'BLANK', goal })
  return projects + '/' + (await call(projects, { requestId: randomUUID(), plan })).id
}

if (process.argv[3] === '--documents') {
  const { documents } = await import('./v3/documents.mjs')
  await documents(call, create)
} else if (process.argv[3] === '--challenge') {
  const { challenge } = await import('./challenge.mjs')
  await challenge(call, create)
} else {
  await verifyWorkflow()
}

async function verifyWorkflow() {
  const project = await create('Workshop')
  const other = await create('Other event')
  const ask = (question, local = true) => call(project + '/assistant', { question, local })
  const title = 'Minutes'
  await call(other + '/notes', { title, body: 'Bảo Trân phụ trách đăng ký.' })
  const note = await call(project + '/notes', { title, body: 'Ngọc Anh phụ trách đăng ký.' })
  const question = 'Who is responsible for registration?'
  const plain = await ask(question, false)
  assert(!plain.semantic && !plain.sources.some(s => s.id === note.id))
  async function checkAnswer(query, expected) {
    const answer = await ask(query)
    console.log(query, answer.mode, 'semantic', answer.semantic, answer.claims)
    assert.equal(answer.mode, 'local', 'A search fallback cannot verify model inference')
    assert(answer.semantic)
    assert(!JSON.stringify(answer).includes('Bảo Trân'))
    assert(answer.sources.some(s => s.id === note.id && s.snippet.includes(expected)))
    assert(answer.claims.some(c => answer.sources[c.source - 1]?.id === note.id && c.text.includes(expected)))
  }
  await checkAnswer(question, 'Ngọc Anh')
  const path = project + '/notes/' + note.id
  await call(path, { title, body: 'Quốc Huy phụ trách đăng ký.', revision: (await call(path)).revision }, 'PUT')
  await checkAnswer('Ai phụ trách đăng ký?', 'Quốc Huy')
  console.log('PASS cross-language search, citations, edited notes and project isolation')

  const preview = data => call(project + '/actions/preview', { ...data, local: true })
  const meeting = await preview({ kind: 'MEETING', text: 'Decision: Book Cedar Hall.\nMinh sẽ gửi lịch trình trước ngày 2027-05-10.' })
  assert.equal(meeting.decisions.length, 1)
  assert.equal(meeting.items.length, 1)
  const { title: action, dueDate, assigneeId } = meeting.items[0]
  assert.equal(assigneeId, account.user.id)
  assert.equal(dueDate, '2027-05-10')
  const clause = 'Cancel in writing 30 days before renewal on 2027-06-15.'
  const contract = await preview({ kind: 'DOCUMENT', text: clause })
  assert.equal(contract.items[0].evidence, clause)
  assert.equal(contract.items[0].dueDate, '2027-05-16')
  assert.equal((await call(project + '/tasks')).length, 0)
  await call(project + '/actions/apply', { review: meeting.review, selected: [{ index: 0, title: action, dueDate, assigneeId }] })
  const move = await preview({ kind: 'RESCHEDULE', text: 'Move Minh’s unfinished tasks to next week.' })
  assert.equal(move.items[0].dueDate, '2027-05-17')
  assert.deepEqual((await call(project + '/tasks')).map(task => task.dueDate), [dueDate])
  console.log('PASS meeting, notice calculation and approval boundary', { meeting: meeting.mode, contract: contract.mode })
}
