import { useEffect, useState } from 'react'
import type { ProjectProps } from './types'
import { message } from '../api'

export type Summary = {
  version:number;tasks:number;done:number;overdue:number;mine:number;milestones:number;forms:number;notes:number
  allocated:string;spent:string;remaining:string;recurring:string
  recent: {who:string;kind:string;description:string;at:string}[]
  upcoming:{id:string;title:string;due:string|null;kind:string;person:string;mine:boolean}[]
  workload:{name:string;total:number;done:number}[]
  spending:{category:string;amount:string}[]
}

const money = new Intl.NumberFormat('en',{minimumFractionDigits:2,maximumFractionDigits:2})
export function amount(value:string) {
  const [whole,fraction=''] = value.split('.')
  const sign = whole.startsWith('-') ? '-' : ''
  return sign + money.format(BigInt(whole.slice(sign.length))).split('.')[0]+'.'+fraction.padEnd(2,'0')
}
export function useSummary({api,path,version}:ProjectProps) {
  const [data,setData] = useState<Summary>()
  const [error,setError] = useState('')
  useEffect(()=>{
    const controller = new AbortController()
    void api.get<Summary>(path+'/overview',controller.signal).then(next=>{
      if(!controller.signal.aborted){setData(next); setError('')}
    }).catch(error=>{ if(!controller.signal.aborted) setError(message(error)) })
    return ()=>controller.abort()
  },[path,api,version])
  return {data,error}
}
export function report(name:string,currency:string,summary:Summary) {
  return [name, new Date().toLocaleDateString(), '',
    summary.done + ' of ' + summary.tasks + ' tasks complete · ' + summary.overdue + ' overdue',
    'Spent ' + currency + ' ' + amount(summary.spent) + ' · Remaining ' + currency + ' ' + amount(summary.remaining),
    'Monthly commitments ' + currency + ' ' + amount(summary.recurring), '', 'Coming up',
    ...summary.upcoming.map(item=>[item.due || 'No date', item.title, item.person].join(' · ')), '',
    'Workload', ...summary.workload.map(w=>w.name+' · '+w.done+' of '+w.total+' complete'),
    '', 'Spending by category', ...summary.spending.map(s=>s.category+' · '+currency+' '+amount(s.amount))].join('\n')
}
