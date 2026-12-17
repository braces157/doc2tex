import { useCallback, useEffect, useRef, useState } from 'react'
import { ArrowBendUpLeft, At, CheckSquare, Hash, PaperPlaneRight, Plus } from '@phosphor-icons/react'
import { date } from '../model'
import { ErrorNotice, Modal, Pending } from '../shared'
import { useAction, useBoard } from './CollaborationData'
import { sourceTag, type ProjectProps } from './types'

type Message = {
  id: number; author: string; body: string; createdAt: string; focus: string
  replyTo: number | null; quote: string | null
}
type Conversation = {
  channels: { id: string; name: string }[]; title: string; focus: string; messages: Message[]; more: boolean
}

export default function Chat(props: ProjectProps) {
  const { api, path, go, refresh, focusId, members } = props
  const [history, setHistory] = useState<number[]>([])
  const initialChannel = useRef('')
  const before = history.at(-1)
  const endpoint = '/chat?' + (before ? 'before=' + before + '&' : '') + 'focus='
  const requestPath = useCallback(() => endpoint + encodeURIComponent(focusId ?? initialChannel.current), [endpoint, focusId])
  const board = useBoard<Conversation>(props, endpoint, requestPath)
  const { data } = board
  const [create, setCreate] = useState(false)
  const [task, setTask] = useState<Message>()
  const [draft, setDraft] = useState('')
  const [reply, setReply] = useState<Message>()
  const action = useAction()
  const modal = useAction()
  const compose = useRef<HTMLTextAreaElement>(null)
  const list = useRef<HTMLDivElement>(null)
  const follow = useRef(true)
  const latest = data?.messages[0]?.id
  useEffect(() => {
    if (!focusId && data?.focus) initialChannel.current = data.focus
  }, [focusId, data?.focus])
  useEffect(() => {
    if (follow.current && list.current) list.current.scrollTop = list.current.scrollHeight
  }, [latest])
  if (!data) return <div className="panel">
    <Pending resource={board} />
    {board.error && <button onClick={() => go('chat')}>Back to channels</button>}
  </div>
  const { focus, channels, messages, title } = data
  const inbox = focus === 'mentions'
  const thread = focus.startsWith('task:') || focus.startsWith('note:')
  const send = () => action.run(async () => {
    await api.write(path + '/chat', { focus, body: draft, replyTo: reply?.id })
    setDraft('')
    setReply(undefined)
    follow.current = true
    setHistory([])
    board.reload()
    refresh()
    compose.current?.focus()
  })
  return <div className="panel oc-split">
    <aside>
      <div className="between"><h2>Channels</h2>
        <button className="plain icon" aria-label="New channel" onClick={() => setCreate(true)}><Plus /></button>
      </div>
      <div className="oc-options">
        <button aria-pressed={inbox} onClick={() => go('chat', 'mentions')}><At />Mentions</button>
        {channels.map(channel => <button key={channel.id} aria-pressed={focus === channel.id}
          onClick={() => go('chat', channel.id)}><Hash /><span>{channel.name}</span></button>)}
      </div>
    </aside>
    <section>
      {!focus ? <div><h2>Start a conversation</h2><p>Create a channel to keep everyone in the loop.</p>
        <button className="primary" onClick={() => setCreate(true)}>New channel</button></div> : <>
        <div className="between">
          <h2>{!thread && (inbox ? <At /> : <Hash />)}{title}</h2>
          {thread && <button onClick={() => go(focus.startsWith('task:') ? 'tasks' : 'knowledge', focus.slice(5))}>
            Open {focus.startsWith('task:') ? 'task' : 'note'}</button>}
        </div>
        <div className="oc-stream" ref={list} role="log" aria-label={title}
          onScroll={e => { const el = e.currentTarget
            follow.current = el.scrollHeight - el.clientHeight - el.scrollTop < 50 }}>
          {data.more && <button className="plain" onClick={() => {
            follow.current = true
            setHistory([...history, messages[messages.length - 1].id])
          }}>Earlier messages</button>}
          {!messages.length && <div className="oc-empty">
            <strong>{inbox ? 'No mentions yet' : 'Start the discussion'}</strong>
            <p>{inbox ? 'When a teammate mentions you, the message will appear here.' : 'Use @ to bring a teammate into the conversation.'}</p>
          </div>}
          {[...messages].reverse().map(item => <article key={item.id} className="oc-message">
            <span className="oc-avatar" aria-hidden="true">{item.author.slice(0, 1).toUpperCase()}</span>
            <div>
              <div className="row actions"><strong>{item.author}</strong><small>{date(item.createdAt, true)}</small></div>
              {item.quote && <blockquote>{item.quote}</blockquote>}
              <div className="oc-body">{item.body.replace(sourceTag,'')}</div>
              <div className="row actions">
                {inbox ? <button className="link" onClick={() => go('chat', item.focus)}>Open conversation</button>
                  : <button className="link" onClick={() => { setReply(item); compose.current?.focus() }}>
                    <ArrowBendUpLeft /> Reply</button>}
                <button className="link" onClick={() => setTask(item)}><CheckSquare />Create task</button>
              </div>
            </div>
          </article>)}
        </div>
        {before && <button onClick={() => { follow.current = true; setHistory(history.slice(0, -1)) }}>Newer messages</button>}
        {!inbox && <form className="oc-compose" onSubmit={e => { e.preventDefault(); void send() }}>
          {reply && <div className="between"><small>Replying to {reply.author} · {reply.body.slice(0, 80)}</small>
            <button type="button" className="link" onClick={() => setReply(undefined)}>Cancel reply</button></div>}
          <textarea aria-label="Message" ref={compose} value={draft} readOnly={action.busy} maxLength={2000}
            rows={2} onChange={e => setDraft(e.target.value)} placeholder={thread ? 'Write a comment…' : 'Message #' + title + '…'}
            onKeyDown={e => {
              if (e.key === 'Enter' && !e.shiftKey && !e.nativeEvent.isComposing) {
                e.preventDefault()
                if (draft.trim()) void send()
              }
            }} />
          <div className="between">
            <select aria-label="Mention a member" value="" disabled={action.busy} onChange={e => {
              const mention = '@' + e.target.value + ' '
              const start = compose.current?.selectionStart ?? draft.length
              const end = compose.current?.selectionEnd ?? start
              const prefix = draft.slice(0, start).replace(/(\S)$/, '$1 ') + mention
              setDraft(prefix + draft.slice(end))
              requestAnimationFrame(() => {
                compose.current?.focus()
                compose.current?.setSelectionRange(prefix.length, prefix.length)
              })
            }}>
              <option value="" disabled>@ Mention</option>
              {members.map(member => <option key={member.id} value={member.email}>{member.name} · {member.email}</option>)}
            </select>
            <button className="primary" disabled={action.busy || !draft.trim() || draft.length > 2000}>
              <PaperPlaneRight />{thread ? 'Comment' : 'Send'}</button>
          </div>
          {draft.length > 2000 && <small>Shorten your message to 2,000 characters.</small>}
          <ErrorNotice>{action.error}</ErrorNotice>
        </form>}
      </>}
    </section>
    {create && <Modal title="New channel" close={() => setCreate(false)} busy={modal.busy}>
      <form onSubmit={e => {
        e.preventDefault()
        const name = new FormData(e.currentTarget).get('name')
        void modal.run(async () => {
          const result = await api.write<{ id: string }>(path + '/channels', { name })
          setCreate(false)
          refresh()
          go('chat', result.id)
        })
      }}>
        <label>Channel name<input name="name" maxLength={50} required placeholder="launch-day" /></label>
        <ErrorNotice>{modal.error}</ErrorNotice>
        <button className="primary" disabled={modal.busy}>Create channel</button>
      </form>
    </Modal>}
    {task && <Modal title="Create task from message" close={() => setTask(undefined)} busy={modal.busy}>
      <form onSubmit={e => {
        e.preventDefault()
        const title = new FormData(e.currentTarget).get('title')
        void modal.run(async () => {
          const result = await api.write<{ id: string }>(path + '/tasks/quick', {
            title, description: task.author + '\n' + task.body,
          })
          setTask(undefined)
          refresh()
          go('tasks', result.id)
        })
      }}>
        <label>Task title<input name="title" maxLength={180} required defaultValue={task.body.split('\n')[0].slice(0, 120)} /></label>
        <small>The full message and author will appear in the description.</small>
        <ErrorNotice>{modal.error}</ErrorNotice>
        <button className="primary" disabled={modal.busy}>Create task</button>
      </form>
    </Modal>}
  </div>
}
