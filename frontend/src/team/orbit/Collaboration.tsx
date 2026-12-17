import type { ProjectProps } from './types'
import Chat from './Chat'
import Forms from './Forms'
import Rules from './Rules'
import './collaboration.css'

export default function Collaboration(props: ProjectProps) {
  return <div className="oc-work" key={props.path}>
    {props.section === 'chat' && <Chat {...props} key={props.focusId} />}
    {props.section === 'forms' && <Forms {...props} />}
    {props.section === 'automations' && <Rules {...props} />}
  </div>
}
