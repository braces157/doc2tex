// Run against disposable local Orbit instances. Each run creates test accounts and records.
import {randomUUID} from 'node:crypto'
import {setTimeout as delay} from 'node:timers/promises'

const cases = {
  select: [
    ['Host a weekend robotics hackathon for 60 students with $800.', /robot|hackathon|mentor|judg/i,
      'The photography awards will be held in Willow Hall.', 'Where are the photography awards?', 'Willow Hall',
      'Elm Street Printing\nBill ref: E-509','Elm Street Printing','E-509'],
    ['Plan a group trip to Kyoto with a $800 budget. Include a temple visit.',/Kyoto|temple/i,
      'Orchestra rehearsals begin at 18:45 on Tuesdays.', 'What time do orchestra rehearsals begin?', '18:45',
      'Merchant: Riverlight Labs\nBill ID: KL-884\nClient: Wood Co','Riverlight Labs','KL-884'],
    ['Launch our bakery website for $800 with online orders.',/bakery|baker|order/i,
      'Priya Rao coordinates the science fair volunteers.', 'Who coordinates the science fair volunteers?', 'Priya Rao',
      'Billed from: Pacific Sign Works\nPurchase order: PO-413\nInvoice ref: SG/774','Pacific Sign Works','SG/774'],
    ['Organize a student research presentation about solar energy for $800.',/solar|energy/i,
      'The cargo lift access code is 87493. The gate code is 77211.', 'What is the cargo lift access code?', '87493',
      'Buyer: West Library\nSold by: Luma Office Co\nBill no: B-622','Luma Office Co','B-622'],
    ['Move into a new apartment with a piano and two cats for $800.',/\b(pianos?|cats?|pets?)\b/i,
      'The city museum approved 38 seats for the evening tour.', 'How many seats did the city museum approve?', '38',
      'Issuer: Orbit Paint Ltd\nBill reference: 77-123\nShip to: Maple Works','Orbit Paint Ltd','77-123']
  ],
  test: [
    ['Host a chess tournament for 40 children with $800. Arrange chess clocks.',/chess|clock/i,
      'The dance workshop takes place at Birch Pavilion.', 'Where does the dance workshop take place?', 'Birch Pavilion',
      'Saffron Sound Systems\nBill ref: R-975','Saffron Sound Systems','R-975'],
    ['Plan a group trip to Lisbon with a guided boat ride and $800.',/Lisbon|boat/i,
      'Volunteer check-in starts at 07:15. Guests arrive at 09:30.', 'When does volunteer check-in start?', '07:15',
      'Bill from: Snow Peak Design\nClient: Civic Lab\nBill ID: WD/882','Snow Peak Design','WD/882'],
    ['Launch a compost pickup business with a $800 budget.',/compost|pickup/i,
      'Malik Chen is responsible for accessibility requests.', 'Who handles accessibility requests?', 'Malik Chen',
      'PO: 9999\nCompany: Finch Studio\nInvoice ref: ST.471','Finch Studio','ST.471'],
    ['Prepare a school presentation on ocean pollution with $800.',/ocean|pollution|plastic/i,
      'The workshop equipment locker number is 61037.', 'What is the equipment locker number?', '61037',
      'Order number: Z-100\nSold by: Lake View Tech\nBill number: LV-200','Lake View Tech','LV-200'],
    ['Plan a $800 community event with a jazz band and food trucks.',/jazz|band|truck/i,
      'The library reserved twenty laptops for the reading club.', 'How many laptops did the reading club reserve?', 'twenty',
      'Merchant: Polar Tea House\nBill reference: T-901\nBuyer: Campus Club','Polar Tea House','T-901']
  ]
}

async function session(port) {
  const base = 'http://127.0.0.1:'+port+'/api'
  let token
  async function call(path,data) {
    const headers = token ? {Authorization:'Bearer '+token} : {}
    let body = data
    if(data && !(data instanceof FormData)) {
      headers['Content-Type']='application/json'
      body=JSON.stringify(data)
    }
    const r=await fetch(base+path,{method:data?'POST':'GET',body,headers,signal:AbortSignal.timeout(85000)})
    if(!r.ok) throw Error(path+' HTTP '+r.status)
    return r.json()
  }
  token=(await call('/auth/register',{name:'Orbit evaluation',email:randomUUID()+'@example.org',password:randomUUID()})).token
  const workspace=await call('/workspaces',{name:'Synthetic examples'})
  const root='/workspaces/'+workspace.id
  const projects=root+'/projects'
  if(!(await call(projects)).ai) throw Error('Enable local AI before evaluating')
  const plan=await call(projects+'/preview',{kind:'BLANK',goal:'Logistics',useAI:false})
  const project=projects+'/'+(await call(projects,{requestId:randomUUID(),plan})).id
  return {
    async plan([goal,theme]) {
      const p=await call(projects+'/preview',{goal,kind:'AUTO',useAI:true})
      const tasks=p.tasks.map(t=>t.title)
      return [p.source==='Local AI + template' && p.budget==='800' && tasks.length>=4 && tasks.some(t=>theme.test(t)),p.source,tasks]
    },
    async answer([,,body,question,expected],i) {
      const note=await call(project+'/notes',{title:'Logistics '+(i+1),body})
      const a=await call(project+'/assistant',{question,local:true})
      const success=a.mode==='local' && a.claims.length>0 && a.claims.every(c=>a.sources[c.source-1]?.id===note.id && c.text.includes(expected))
      return [success,a.mode,a.claims]
    },
    async invoice([,,,,,header,vendor,number]) {
      const data=new FormData()
      data.set('file',new Blob([header+'\nTotal: USD 294.00\nDue date: 2027-07-01']),'bill.txt')
      const result=await call(root+'/invoices',data)
      const end=Date.now()+75000
      while(Date.now()<end) {
        const bill=await call(root+'/invoices/'+result.item.id)
        if(bill.status==='DRAFT') return [!!bill.method?.includes('+AI') && bill.vendor===vendor && bill.invoiceNumber===number && bill.amount==='294.00',bill.method,[bill.vendor,bill.invoiceNumber]]
        if(bill.status==='FAILED') throw Error('invoice extraction failed')
        await delay(500)
      }
      throw Error('invoice timeout')
    }
  }
}

const args=process.argv.slice(2)
const answersOnly=args[0]==='--answers'
if (answersOnly) args.shift()
const [split,...ports]=args
if (!Object.hasOwn(cases,split)||!ports.length||ports.some(p=>!/^\d{4,5}$/.test(p))) throw Error('Usage: node evaluate.mjs select|test PORT [PORT...]')
const runs=await Promise.all(ports.map(async port=>({port,api:await session(port),score:{plan:0,answer:0,invoice:0,errors:0}})))
for(const [i,row] of cases[split].entries()) {
  for(const run of i%2 ? [...runs].reverse() : runs) {
    for(const task of answersOnly ? ['answer'] : ['invoice','answer','plan']) {
      try {
        const [ok,mode,output]=await run.api[task](row,i)
        run.score[task]+=Number(ok)
        console.log(JSON.stringify({port:run.port,split,i,task,ok,mode,output}))
      } catch(error) {
        run.score.errors++
        console.error(JSON.stringify({port:run.port,split,i,task,error:error.message}))
        process.exitCode=1
      }
    }
  }
}
for (const {port,score} of runs) console.log(JSON.stringify({port,split,score}))
