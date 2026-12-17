import { useEffect, useRef, useState } from 'react'
import { BookOpen, ChatCircle, CheckSquare, FileText, MagnifyingGlass, NotePencil, PencilSimple,
  Plus, Sparkle, Trash, UploadSimple } from '@phosphor-icons/react'
import { useResource } from '../api'
import { date, label } from '../model'
import { Download, ErrorNotice, Pending } from '../shared'
import type { ProjectProps } from './types'
import { FilePanel, FileUpload, type Document } from './FilePanel'
import { KnowledgeDraft, type Draft } from './KnowledgeDraft'
import Assistant from './Assistant'
import './knowledge.css'

type Item = { kind: 'note' | 'file'; id: string; title: string; updatedAt: string; author: string; excerpt: string }
type Page = { items: Item[]; more: boolean }
type Task = { id: string; title: string; status: string }

function keyFor(item: Item) {
  return item.kind === 'file' ? 'file:' + item.id : item.id
}

function Reader({ project, item, open }: {
  project: ProjectProps; item: string; open: (draft: Draft) => void
}) {
  const { api, path, go, version } = project
  const kind = item.startsWith('file:') ? 'file' : 'note'
  const id = encodeURIComponent(kind === 'file' ? item.slice(5) : item)
  const detail = useResource<Document>(api, path + '/' + kind + 's/' + id + '?v=' + version)
  const tasks = useResource<Task[]>(api, path + '/knowledge/' + kind + '/' + id + '/tasks?v=' + version)
  const content = useRef<HTMLDivElement>(null)
  const [selected, setSelected] = useState('')
  function selectText() {
    const selection = window.getSelection()
    const inside = selection && content.current?.contains(selection.anchorNode) && content.current.contains(selection.focusNode)
    setSelected(inside ? selection.toString().trim().slice(0, 3600) : '')
  }
  const doc = detail.data
  if (!doc) return <Pending resource={detail} />
  const note = 'revision' in doc
  return <>
    <div>
      <small>{note ? 'Note · Version ' + (doc.revision + 1) : 'File · ' + doc.method} · {doc.author} · {date(doc.updatedAt, true)}</small>
      <h2 className="knowledge-title">{doc.title}</h2>
    </div>
    <div className="row actions">
      {note && <>
        <button onClick={() => open({ ...doc, kind: 'edit' })}><PencilSimple />Edit</button>
        <button onClick={() => go('chat', 'note:' + doc.id)}><ChatCircle />Discuss</button>
      </>}
      <button onClick={() => open({
        kind: 'task', title: (selected || doc.title).replace(/\s+/g, ' ').slice(0, 160),
        body: selected || doc.body.slice(0, 3600), reference: doc.title + ' [' + kind + ':' + doc.id + ']',
      })}><Plus />{selected ? 'Task from selection' : 'Create task'}</button>
      <button onClick={() => go('assistant', 'action:' + kind + ':' + doc.id)}>
        <Sparkle />{note ? 'Find action items' : 'Find obligations'}
      </button>
      {note && <button className="plain reject" onClick={() => open({ ...doc, kind: 'delete' })}><Trash />Delete</button>}
    </div>
    <details className="knowledge-proof">
      <summary>Export text{!note && ' or edit a copy'}</summary>
      <p>These copies contain plain text only. The original stays unchanged.</p>
      <div className="row actions">
        <Download api={api} path={path+'/knowledge/'+kind+'/'+id+'/text.docx'} name={doc.title+'.docx'}>Word document</Download>
        <a className="orb-download" download={doc.title+'.md'} href={'data:text/markdown;charset=utf-8,'+encodeURIComponent(doc.body)}>Markdown</a>
        {!note && <button disabled={!selected && doc.body.length>50000}
          onClick={()=>open({kind:'note', title:doc.title.slice(0,160), body:selected || doc.body})}>
          <PencilSimple/>{selected ? 'Edit selection as note' : 'Edit as note'}</button>}
      </div>
      {!note && doc.body.length>50000 && <small>For files longer than 50,000 characters, select an excerpt to edit.</small>}
    </details>
    {!note && <>
      <FilePanel project={project} file={doc} reload={detail.reload} />
      {doc.method.includes('PARTIAL') && <div className="notice">Only part of this file could be indexed. Check the original.</div>}
    </>}
    <div>
      <small>{note ? '' : 'Extracted text · '}Select up to 3,600 characters to use in a task.</small>
      <div className="knowledge-content" ref={content} onMouseUp={selectText} onKeyUp={selectText}
        onTouchEnd={selectText} tabIndex={0}>{doc.body}</div>
    </div>
    {!!tasks.data?.length && <div className="knowledge-links">
      <strong>Linked tasks</strong>
      {tasks.data.map(task => <button key={task.id} onClick={() => go('tasks', task.id)}>
        <CheckSquare /><span>{task.title}</span><small>{label(task.status)}</small>
      </button>)}
    </div>}
    <ErrorNotice retry={tasks.reload}>{tasks.error}</ErrorNotice>
  </>
}

function Library(project: ProjectProps) {
  const [query, setQuery] = useState('')
  const [search, setSearch] = useState('')
  const [page, setPage] = useState(0)
  const [chosen, setChosen] = useState(project.focusId)
  const [draft, setDraft] = useState<Draft | 'upload'>()
  const [reload, setReload] = useState(0)
  const { api, path, version } = project
  useEffect(() => {
    const timer = setTimeout(() => setSearch(query.trim()), 200)
    return () => clearTimeout(timer)
  }, [query])
  const library = useResource<Page>(api, path + '/knowledge?query=' + encodeURIComponent(search) +
    '&page=' + page + '&v=' + version + '&reload=' + reload)
  const items = library.data?.items
  const current = chosen || (items?.length ? keyFor(items[0]) : undefined)
  function saved(id?: string) {
    setChosen(id)
    setQuery('')
    setSearch('')
    setPage(0)
    setReload(v => v + 1)
  }
  function reset() {
    setChosen(undefined)
    setPage(0)
  }
  return <section className="knowledge">
    <div className="between">
      <h2><BookOpen />Project library</h2>
      <div className="row actions">
        <button onClick={() => setDraft('upload')}><UploadSimple />Upload file</button>
        <button className="primary" onClick={() => setDraft({ kind: 'note', title: '', body: '' })}><Plus />New note</button>
      </div>
    </div>
    <div className="knowledge-layout">
      <aside className="panel knowledge-list">
        <label className="knowledge-find"><MagnifyingGlass />
          <input type="search" aria-label="Search notes and files" placeholder="Search notes and files"
            value={query} maxLength={160} onChange={e => { setQuery(e.target.value); reset() }} />
        </label>
        {!items ? <Pending resource={library} /> : <>
          {!items.length && <p>{search ? 'No matches. Try a different phrase.' : 'No items on this page.'}</p>}
          <div className="knowledge-items">
            {items.map(item => <button key={keyFor(item)} aria-pressed={current === keyFor(item)}
              onClick={() => setChosen(keyFor(item))}>
              {item.kind === 'file' ? <FileText /> : <NotePencil />}
              <span><strong>{item.title}</strong><small>{item.excerpt}</small><small>{item.author} · {date(item.updatedAt, true)}</small></span>
            </button>)}
          </div>
          {(page > 0 || library.data?.more) && <div className="between">
            <button disabled={!page} onClick={() => { setPage(page - 1); setChosen(undefined) }}>Previous</button>
            <small>{page + 1}</small>
            <button disabled={!library.data?.more} onClick={() => { setPage(page + 1); setChosen(undefined) }}>Next</button>
          </div>}
        </>}
      </aside>
      <article className="panel knowledge-reader">
        {current ? <Reader key={current + reload} project={project} item={current} open={setDraft} />
          : items && <div className="knowledge-empty">
            <BookOpen size={36} />
            <h2>{search ? 'No results' : 'Keep project decisions together'}</h2>
            <p>{search ? 'Search a title or text inside a document.' : 'Write a note or upload a document. Anyone in this project can search the text and turn a passage into a task.'}</p>
          </div>}
      </article>
    </div>
    {draft === 'upload' ? <FileUpload project={project} saved={saved} close={() => setDraft(undefined)} />
      : draft && <KnowledgeDraft project={project} draft={draft} close={() => setDraft(undefined)} saved={saved} />}
  </section>
}

export default function Knowledge(props: ProjectProps) {
  return props.section === 'assistant'
    ? <Assistant key={props.path} {...props} />
    : <Library key={props.path + (props.focusId ?? '')} {...props} />
}
