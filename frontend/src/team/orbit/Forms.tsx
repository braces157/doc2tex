import { useState } from 'react'
import { ClipboardText, Copy, Link, LinkBreak, Plus, X } from '@phosphor-icons/react'
import { date, label } from '../model'
import { Download, ErrorNotice, Modal, Pending } from '../shared'
import { useAction, useBoard } from './CollaborationData'
import { FormsAnswer } from './PublicForm'
import type { ProjectProps } from './types'

type Form = { id: string; title: string; questions: string[]; open: boolean; shared: boolean; responses: number }
type Response = {
  id: string; author: string; answers: string[]; status: 'PENDING' | 'APPROVED' | 'REJECTED'
  reviewer: string | null; createdAt: string
}
type Detail = ProjectProps & { form: Form }
const templates = {
  Registration: ['Full name', 'Email address', 'How many people will attend?'],
  Survey: ['How would you rate your experience?', 'What worked well?', 'What could we improve?'],
  Custom: [''],
}

export default function Forms(props: ProjectProps) {
  const board = useBoard<Form[]>(props, '/forms')
  if (!board.data) return <Pending resource={board} />
  return <FormsList {...props} data={board.data} />
}

function FormsList({ data, ...props }: ProjectProps & { data: Form[] }) {
  const [create, setCreate] = useState(false)
  const [initial] = useState(data[0]?.id)
  const active = data.find(item => item.id === (props.focusId?.replace(/^responses:/,'') ?? initial)) ?? data[0]
  return <div className="panel oc-split">
    <aside>
      <div className="between"><h2>Forms</h2>
        <button className="plain" onClick={() => setCreate(true)}><Plus />New form</button>
      </div>
      <div className="oc-options">
        {data.map(item => <button key={item.id} aria-pressed={active.id === item.id}
          onClick={() => props.go('forms', item.id)}>
          <ClipboardText />
          <span>{item.title}<small>{item.open ? 'Open' : 'Closed'} · {item.responses} {item.responses === 1 ? 'response' : 'responses'}</small></span>
        </button>)}
      </div>
    </aside>
    {active ? <FormsDetail {...props} key={active.id} form={active} /> :
      <div className="oc-empty"><h2>Collect registrations or feedback</h2>
        <p>Choose a template or write your own questions.</p>
        <button className="primary" onClick={() => setCreate(true)}>Create a form</button></div>}
    {create && <FormsBuilder {...props} close={() => setCreate(false)} />}
  </div>
}

function FormsBuilder({ api, path, go, refresh, close }: ProjectProps & { close: () => void }) {
  const [questions, setQuestions] = useState(templates.Registration)
  const [template, setTemplate] = useState('Registration')
  const action = useAction()
  return <Modal title="New form" busy={action.busy} close={close}>
    <form className="oc-builder" onSubmit={e => {
      e.preventDefault()
      const title = new FormData(e.currentTarget).get('title')
      void action.run(async () => {
        const result = await api.write<{ id: string }>(path + '/forms', { title, questions })
        close()
        refresh()
        go('forms', result.id)
      })
    }}>
      <label>Title<input name="title" required maxLength={120} placeholder="Workshop registration" /></label>
      <div className="row actions">{Object.entries(templates).map(([name, fields]) =>
        <button type="button" key={name} aria-pressed={template === name} onClick={() => {
          setQuestions(fields)
          setTemplate(name)
        }}>{name}</button>)}</div>
      {questions.map((question, i) => <div key={i} className="row">
        <input required aria-label={'Question ' + (i + 1)} value={question} maxLength={180} placeholder="Write a question"
          onChange={e => setQuestions(questions.with(i, e.target.value))} />
        <button type="button" className="plain icon" aria-label={'Remove question ' + (i + 1)}
          disabled={questions.length === 1} onClick={() => setQuestions(questions.filter((_, index) => index !== i))}><X /></button>
      </div>)}
      {questions.length < 20 && <button type="button" onClick={() => setQuestions([...questions, ''])}><Plus />Add question</button>}
      <small>All questions are required. Only members can respond until a reviewer or owner shares a link.</small>
      <ErrorNotice>{action.error}</ErrorNotice>
      <button className="primary" disabled={action.busy}>Create form</button>
    </form>
  </Modal>
}

function FormsDetail(props: Detail) {
  const { form, workspace, api, path, refresh } = props
  const url = path + '/forms/' + form.id
  const canManage = workspace.role !== 'SUBMITTER'
  const [tab, setTab] = useState(form.open && !props.focusId?.startsWith('responses:') ? 'Respond' : 'Responses')
  const [sharing, setSharing] = useState(false)
  const action = useAction()
  return <section>
    <div className="between">
      <h2>{form.title}</h2>
      <span className="oc-state" data-active={form.open}>{form.open ? 'Open' : 'Closed'}</span>
    </div>
    {canManage && <div className="row actions oc-controls">
      <button disabled={action.busy} onClick={() => void action.run(async () => {
        await api.write(url, { open: !form.open }, 'PUT')
        setTab(form.open ? 'Responses' : 'Respond')
        refresh()
      })}>{form.open ? 'Close form' : 'Reopen form'}</button>
      {(form.open || form.shared) && <button onClick={() => setSharing(true)}><Link />
        {form.shared ? 'Manage link' : 'Share link'}</button>}
      <Download api={api} path={url + '/responses.csv'} name="responses.csv">Export CSV</Download>
    </div>}
    <ErrorNotice>{action.error}</ErrorNotice>
    <div className="row actions oc-tabs">
      <button aria-pressed={tab === 'Respond'} onClick={() => setTab('Respond')}>Respond</button>
      <button aria-pressed={tab === 'Responses'} onClick={() => setTab('Responses')}>
        {canManage ? 'Responses' : 'My responses'} ({form.responses})</button>
    </div>
    <div hidden={tab !== 'Respond'}>
      {form.open ? <FormsAnswer api={api} path={url + '/responses'} questions={form.questions} onSave={refresh} />
        : <p>This form is closed.</p>}
    </div>
    {tab === 'Responses' && <FormsResponses {...props} />}
    {sharing && <FormsLink {...props} close={() => setSharing(false)} />}
  </section>
}

function FormsLink({ form, api, path, refresh, close }: Detail & { close: () => void }) {
  const url = path + '/forms/' + form.id + '/link'
  const [link, setLink] = useState('')
  const [copy, setCopy] = useState('Copy link')
  const action = useAction()
  return <Modal title="Private form link" close={close} busy={action.busy}>
    <div className="oc-share">
      <p>Anyone with the link can read questions and respond without an account. They cannot see other responses.</p>
      {link ? <>
        <label>Save this link now. It is shown only once.
          <input readOnly value={link} onFocus={e => e.target.select()} />
        </label>
        <button onClick={async () => {
          try {
            await navigator.clipboard.writeText(link)
            setCopy('Copied')
          } catch { setCopy('Select the link above to copy it') }
        }}><Copy />{copy}</button>
      </> : form.open && <>
        {form.shared && <small>Replacing the link immediately disables the previous one.</small>}
        <button className="primary" disabled={action.busy} onClick={() => void action.run(async () => {
          const result = await api.write<{ token: string }>(url, {})
          setLink(location.origin + location.pathname + '#/form/' + result.token)
          refresh()
        })}>{form.shared ? 'Replace link' : 'Create private link'}</button>
      </>}
      {(form.shared || link) && <button className="reject" disabled={action.busy} onClick={() => void action.run(async () => {
        await api.write(url, undefined, 'DELETE')
        refresh()
        close()
      })}><LinkBreak />Revoke link</button>}
      <ErrorNotice>{action.error}</ErrorNotice>
    </div>
  </Modal>
}

function FormsResponses(props: Detail) {
  const { form, api, path, workspace, refresh } = props
  const [offset, setOffset] = useState(0)
  const endpoint = '/forms/' + form.id + '/responses'
  const board = useBoard<Response[]>(props, endpoint + '?offset=' + offset)
  const action = useAction()
  if (!board.data) return <Pending resource={board} />
  return <>
    <ErrorNotice>{action.error}</ErrorNotice>
    {!board.data.length && <p>No responses yet.</p>}
    {board.data.map(response => <article className="oc-response" key={response.id}>
      <div className="between"><strong>{response.author}</strong>
        <span className="oc-state" data-active={response.status === 'APPROVED'}>{label(response.status)}</span></div>
      <small>{date(response.createdAt, true)} · #{response.id.slice(0, 8)} {response.reviewer && ' · Reviewed by ' + response.reviewer}</small>
      <dl>{form.questions.map((question, i) => <div key={i}><dt>{question}</dt><dd>{response.answers[i]}</dd></div>)}</dl>
      {workspace.role !== 'SUBMITTER' && response.status === 'PENDING' &&
        <div className="row actions">{['APPROVED', 'REJECTED'].map(status =>
          <button key={status} className={status === 'APPROVED' ? 'primary' : 'reject'} disabled={action.busy}
            onClick={() => void action.run(async () => {
              await api.write(path + endpoint + '/' + response.id, { status }, 'PUT')
              refresh()
            })}>{status === 'APPROVED' ? 'Approve' : 'Reject'}</button>)}</div>}
    </article>)}
    {form.responses > 20 && <div className="between">
      <button disabled={!offset} onClick={() => setOffset(offset - 20)}>Previous</button>
      <small>Page {offset / 20 + 1}</small>
      <button disabled={offset + 20 >= form.responses} onClick={() => setOffset(offset + 20)}>Next</button>
    </div>}
  </>
}
