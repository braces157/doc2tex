import type { ProjectProps } from './types'
import WorkBoard from './WorkBoard'
import Calendar from './Calendar'
import Finance from './Finance'
import './work.css'

export default function Work(props: ProjectProps) {
  const View = props.section === 'calendar' ? Calendar : props.section === 'finance' ? Finance : WorkBoard
  return <div className="ow"><View key={props.path} {...props} /></div>
}
