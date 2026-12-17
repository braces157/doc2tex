import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'

export async function checkPlanning({ projects, request, owner, reviewer }) {
  const call = (route, method='GET', body, expected) => request(projects + route, owner.token, method, body, expected)
  const plan = await call('/preview','POST',{
    goal:'Tổ chức hackathon 3 ngày với 50 triệu đồng', kind:'AUTO', useAI:false,
    weekdaysOnly:true, availableMemberIds:[reviewer.user.id], startDate:'2027-05-01',endDate:'2027-05-31'
  })
  assert.equal(plan.currency,'VND')
  assert.equal(Number(plan.budget),50000000)
  assert.equal(plan.events.length,4)
  assert(plan.tasks.every(t=>t.assigneeId===reviewer.user.id))
  const tasks = plan.tasks.map((t,i)=>({...t,dependsOn:i===0?2:i===1?null:t.dependsOn}))
  const schedule = await call('/schedule','POST',{...plan,tasks})
  assert(schedule[0].dueDate>schedule[1].dueDate)
  assert.equal(new Set(schedule.map(t=>t.dueDate)).size,tasks.length)
  assert(schedule.every(t=>![0,6].includes(new Date(t.dueDate).getUTCDay())))
  const cycle={...plan,tasks:tasks.map((t,i)=>i===1?{...t,dependsOn:1}:t)}
  await call('/schedule','POST',cycle,[400])
  await call('','POST',{requestId:randomUUID(),plan:cycle},[400])
  const id=(await call('','POST',{requestId:randomUUID(),plan:{...plan,tasks:schedule}})).id
  const path='/'+id
  const saved=await call(path+'/tasks')
  const child=saved.find(t=>t.title===schedule[0].title)
  const parent=saved.find(t=>t.title===schedule[1].title)
  assert.equal(child.dependsOn,parent.id)
  await call(path+'/tasks/'+child.id,'PUT',{...child,status:'DONE'},[400])
  await call(path+'/tasks/'+child.id,'PUT',{...child,dueDate:parent.dueDate})
  const cost=await call(path+'/costs','POST',{title:'Chi phí hội trường',amount:'50000001',category:plan.allocations[0].category,kind:'EXPENSE'})
  const {risks}=await call(path+'/overview')
  assert(risks.some(r=>r.kind==='DEPENDENCY_CONFLICT' && r.focusId===parent.id))
  assert(risks.some(r=>r.kind==='WORKLOAD_COLLISION'))
  assert(risks.some(r=>r.kind==='CATEGORY_OVERSPEND' && r.focusId && r.section==='finance'))
  assert(risks.some(r=>r.kind==='BUDGET_OVERRUN' && r.evidence.includes('1.00 over')))
  await call(path+'/costs/'+cost.id,'DELETE',{revision:0})
  await call(path+'/tasks/'+child.id,'PUT',{...child,revision:child.revision+1})
  assert.deepEqual((await call(path+'/overview')).risks,[])
  console.log('PASS Vietnamese planning, availability, dependency graph, budget and scheduling risk resolution')
}
