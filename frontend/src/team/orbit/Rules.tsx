import { useState } from 'react'
import { ArrowRight, ChatCircle, CheckSquare, Lightning, Plus, Trash } from '@phosphor-icons/react'
import { date } from '../model'
import { ErrorNotice, Modal, Pending } from '../shared'
import { useAction, useBoard } from './CollaborationData'
import type { ProjectProps } from './types'

const events = {
  FORM_RESPONSE: 'Form response received',
  TASK_DONE: 'Task completed',
  EXPENSE_ADDED: 'Expense added',
  NOTE_CREATED: 'Note created',
  FILE_ADDED: 'File added',
  INVOICE_LINKED: 'Invoice linked',
}
type Rule = {
  id: string; event: keyof typeof events; action: 'TASK_CREATED' | 'MESSAGE_POSTED'
  channelId: string | null; content: string; enabled: boolean; runs: number; lastRun: string | null
}
type Board = { channels: { id: string; name: string }[]; rules: Rule[] }

export default function Rules(props: ProjectProps) {
  const { path, api, refresh, workspace, go } = props
  const board = useBoard<Board>(props, '/rules')
  const [creating, setCreating] = useState(false)
  const [remove, setRemove] = useState<Rule>()
  const [post, setPost] = useState(false)
  const change = useAction()
  const create = useAction()
  const canManage = workspace.role !== 'SUBMITTER'
  if (!board.data) return <Pending resource={board} />
  const { channels, rules } = board.data
  return <section className="panel">
    <div className="between">
      <div><h2><Lightning />Project automations</h2>
        <p>Run a task or channel action whenever an event happens in this project.</p>
      </div>
      {canManage && <button className="primary" onClick={() => setCreating(true)}><Plus />New rule</button>}
    </div>
    {!canManage && <p>Owners and reviewers can manage rules.</p>}
    {!remove && <ErrorNotice>{change.error}</ErrorNotice>}
    {!rules.length && <div className="oc-empty"><strong>No rules yet</strong>
      <p>Try posting an update when a task is completed.</p></div>}
    {rules.map(rule => <article className="oc-rule between" key={rule.id}>
      <div>
        <div className="row actions"><strong>{events[rule.event]}</strong><ArrowRight />
          {rule.action === 'TASK_CREATED' ? <span className="row"><CheckSquare />Create task</span>
            : <button className="link" onClick={() => go('chat', rule.channelId ?? undefined)}>
              <ChatCircle />Post in #{channels.find(item => item.id === rule.channelId)?.name}</button>}
        </div>
        <p>{rule.content}</p>
        <small>{rule.runs} {rule.runs === 1 ? 'run' : 'runs'} {rule.lastRun && ' · Last run ' + date(rule.lastRun, true)}</small>
      </div>
      <div className="row actions">
        <span className="oc-state" data-active={rule.enabled}>{rule.enabled ? 'Active' : 'Paused'}</span>
        {canManage && <>
          <button disabled={change.busy} onClick={() => void change.run(async () => {
            await api.write(path + '/rules/' + rule.id, { enabled: !rule.enabled }, 'PUT')
            refresh()
          })}>{rule.enabled ? 'Pause' : 'Resume'}</button>
          <button className="plain icon" aria-label="Delete rule" onClick={() => setRemove(rule)}><Trash /></button>
        </>}
      </div>
    </article>)}
    {creating && <Modal title="New rule" close={() => setCreating(false)} busy={create.busy}>
      <form onSubmit={e => {
        e.preventDefault()
        const data = Object.fromEntries(new FormData(e.currentTarget))
        void create.run(async () => {
          await api.write(path + '/rules', data)
          setCreating(false)
          refresh()
        })
      }}>
        <label>When<select name="event">{Object.entries(events).map(([value, name]) =>
          <option key={value} value={value}>{name}</option>)}</select></label>
        <label>Then<select name="action" value={post ? 'MESSAGE_POSTED' : 'TASK_CREATED'}
          onChange={e => setPost(e.target.value === 'MESSAGE_POSTED')}>
          <option value="TASK_CREATED">Create a task</option>
          <option value="MESSAGE_POSTED" disabled={!channels.length}>Post to a channel</option>
        </select></label>
        {!channels.length && <small>Create a channel in Chat to automate posts.</small>}
        {post && <label>Channel<select name="channelId">{channels.map(channel =>
          <option key={channel.id} value={channel.id}>#{channel.name}</option>)}</select></label>}
        <label>{post ? 'Message' : 'Task title'}<input required maxLength={120} name="content" /></label>
        <small>Orbit adds the event details to {post ? 'the post' : 'the task description'}.</small>
        <ErrorNotice>{create.error}</ErrorNotice>
        <button className="primary" disabled={create.busy}>Create rule</button>
      </form>
    </Modal>}
    {remove && <Modal title="Delete rule?" close={() => setRemove(undefined)} busy={change.busy}>
      <p>{remove.content}</p>
      <p>Existing tasks and posts will stay in the project.</p>
      <ErrorNotice>{change.error}</ErrorNotice>
      <button className="danger" disabled={change.busy} onClick={() => void change.run(async () => {
        await api.write(path + '/rules/' + remove.id, undefined, 'DELETE')
        setRemove(undefined)
        refresh()
      })}>Delete rule</button>
    </Modal>}
  </section>
}
