import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'

function selection({ review, items }) {
  return { review, selected:items.map(({title,assigneeId,dueDate},index)=>({index,title,assigneeId,dueDate})) }
}

export async function checkReviewedActions({projects,owner,reviewer,request,upload}) {
  await request(projects+'/preview',owner.token,'POST',{goal:'Invalid plan',kind:'UNKNOWN'},[400])
  const plan=await request(projects+'/preview',owner.token,'POST',{
    goal:'Community studio', kind:'BLANK', startDate:'2027-05-01', endDate:'2027-05-20'
  })
  const {id}=await request(projects,owner.token,'POST',{requestId:randomUUID(),plan})
  const project=projects+'/'+id
  const call=(route,method='GET',data,expected,actor=owner)=>request(project+route,actor.token,method,data,expected)
  const preview=data=>call('/actions/preview','POST',data)
  const apply=(data,expected,actor)=>call('/actions/apply','POST',data,expected,actor)
  const note=await call('/notes','POST',{title:'Planning meeting',body:[
    'Decision: Use the east entrance.',
    'Casey sẽ gửi báo cáo trước ngày 2027-05-14.',
    'Morgan will arrange equipment by 2027-05-19.'
  ].join('\n')})
  const draft=await preview({kind:'MEETING',sourceKind:'note',sourceId:note.id,local:true})
  assert.equal(draft.mode,'disabled')
  assert.deepEqual(draft.decisions,['Decision: Use the east entrance.'])
  assert.equal(draft.items[0].assigneeId,reviewer.user.id)
  assert.equal(draft.items[1].assigneeId,owner.user.id)
  assert.equal((await call('/tasks')).length,0)
  const approved=selection(draft)
  await apply(approved,[409],reviewer)
  const [first,retry]=await Promise.all([apply(approved),apply(approved)])
  assert.deepEqual(first,retry)
  assert.equal(first.taskIds.length,2)
  assert.equal((await call('/knowledge/note/'+note.id+'/tasks')).length,2)
  const tasks=await call('/tasks')
  const child=tasks.find(t=>t.id===first.taskIds[1])
  await call('/tasks/'+child.id,'PUT',{...child,dependsOn:first.taskIds[0]})
  const change=await preview({kind:'RESCHEDULE',text:'Casey is sick this week. Move their unfinished tasks to next week, check which deadlines are affected and prepare an update for the team.'})
  assert.equal(change.items.length,1)
  assert.equal(change.items[0].dueDate,'2027-05-21')
  assert(change.items[0].warnings.some(w=>w.includes(child.title)))
  assert(!change.draft.includes('sick'))
  assert(!(await call('/calendar.ics')).toString().includes('20270521'))
  await apply(selection(change))
  assert.match((await call('/calendar.ics')).toString(),/20270521/)
  const risks=(await call('/overview')).risks.map(r=>r.kind)
  assert(risks.includes('DEPENDENCY_CONFLICT') && risks.includes('DATE_CONFLICT'))
  const body='Cancel in writing 30 days before renewal on 2027-06-15.'
  const file=await upload(project+'/files',owner.token,'terms.txt',body)
  const obligation=await preview({kind:'DOCUMENT',sourceKind:'file',sourceId:file.id})
  assert.equal(obligation.items[0].evidence,body)
  assert.equal(obligation.items[0].dueDate,'2027-05-16')
  await apply(selection(obligation))
  assert.equal((await call('/knowledge/file/'+file.id+'/tasks')).length,1)
  assert.equal((await call('/chat')).messages.length,0)
  console.log('PASS reviewed actions, evidence, replay, rescheduling, calendar, risks and cancellation notice')
}
