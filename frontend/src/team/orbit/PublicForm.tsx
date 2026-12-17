import { useState } from 'react'
import { CheckCircle } from '@phosphor-icons/react'
import { createApi, useResource, type Api } from '../api'
import { Brand, ErrorNotice, Pending } from '../shared'
import { useAction } from './CollaborationData'
import './collaboration.css'

type Questions = { title: string; questions: string[] }
const guest = createApi()

export default function PublicForm({ token }: { token: string }) {
  const path = 'public/forms/' + encodeURIComponent(token)
  const form = useResource<Questions>(guest, path)
  return <main className="oc-guest">
    <Brand />
    <section className="panel">
      {form.data ? <>
        <h1>{form.data.title}</h1>
        <p>Only the project’s owners and reviewers can see guest responses.</p>
        <FormsAnswer key={token} api={guest} path={path} questions={form.data.questions} />
      </> : <Pending resource={form} />}
    </section>
  </main>
}

export function FormsAnswer({ api, path, questions, onSave }: {
  api: Api; path: string; questions: string[]; onSave?: () => void
}) {
  const [sent, setSent] = useState(false)
  const action = useAction()
  if (sent) return <div className="oc-sent" role="status">
    <CheckCircle size={26} weight="fill" />
    <strong>Response received</strong>
    {onSave && <button onClick={() => setSent(false)}>Send another response</button>}
  </div>
  return <form onSubmit={e => {
    e.preventDefault()
    const values = new FormData(e.currentTarget)
    const answers = questions.map((_, i) => values.get('answer' + i))
    void action.run(async () => {
      await api.write(path, { answers })
      setSent(true)
      onSave?.()
    })
  }}>
    {questions.map((question, i) => <label key={i}>{question}
      <textarea name={'answer' + i} required maxLength={1000} rows={2} />
    </label>)}
    <ErrorNotice>{action.error}</ErrorNotice>
    <button className="primary" disabled={action.busy}>{action.busy ? 'Submitting…' : 'Submit response'}</button>
  </form>
}
