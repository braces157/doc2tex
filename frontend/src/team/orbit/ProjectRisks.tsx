import { useState } from 'react'
import { ArrowUpRight, CheckCircle, Warning } from '@phosphor-icons/react'
import { label } from '../model'
import type { ProjectRisk } from './summary'
import type { ProjectProps } from './types'
import './ProjectRisk.css'

export default function ProjectRisks({risks,go}: {risks:ProjectRisk[];go:ProjectProps['go']}) {
  const [expanded,setExpanded] = useState(false)
  if (!risks.length) return <div className="row orb-clear"><CheckCircle/> No task or budget risks detected.</div>
  return <section className="panel orb-list orb-risks" aria-labelledby="project-risks">
    <div className="between">
      <h2 id="project-risks"><Warning/>Project risks · {risks.length}</h2>
      {risks.length>3 && <button className="link" aria-expanded={expanded} onClick={()=>setExpanded(!expanded)}>
        {expanded ? 'Show fewer' : 'Show all risks'}
      </button>}
    </div>
    {(expanded ? risks : risks.slice(0,3)).map((r,i)=>
      <button key={r.kind+'-'+r.focusId+'-'+i} onClick={()=>go(r.section,r.focusId ?? undefined)}>
        <span>
          <small className={r.severity==='HIGH' ? 'orb-late' : ''}>{label(r.severity)} · {label(r.kind)}</small>
          <strong>{r.title}</strong>
          <small>{r.evidence}</small>
        </span>
        <span className="orb-risk-action">{r.action}<ArrowUpRight/></span>
      </button>)}
  </section>
}
