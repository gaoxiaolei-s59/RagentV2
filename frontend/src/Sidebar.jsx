import { useEffect, useRef, useState } from 'react'
import { CircleHelp, Library, LogOut, MessageSquare, MessagesSquare, PanelLeftClose, Pencil, Plus,
  Search, Trash2, UserRound, X } from 'lucide-react'
import * as api from './api'

export function Dialog({ title, close, children }) {
  const ref = useRef(null)
  useEffect(() => {
    const dialog = ref.current
    dialog.showModal()
    return () => dialog.close()
  }, [])
  return <dialog ref={ref} onCancel={e => { e.preventDefault(); close() }} aria-label={title}
    onClick={e => { if (e.target === ref.current) close() }}>
    <section>
      <div className="row">
        <h2>{title}</h2>
        <button className="icon" aria-label="关闭" onClick={close}><X /></button>
      </div>
      {children}
    </section>
  </dialog>
}

export default function Sidebar({ user, logout, current, disabled, select, hide, refresh, onRename, help, library, openLibrary }) {
  const [list, setList] = useState([])
  const [query, setQuery] = useState('')
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [retry, setRetry] = useState(0)
  const [edit, setEdit] = useState(null)
  const [saving, setSaving] = useState(false)
  const [saveError, setSaveError] = useState('')

  useEffect(() => {
    let stale = false
    async function load() {
      setError('')
      setLoading(true)
      try {
        const all = []
        for (let page = 1; ; page++) {
          const { records, total } = await api.listSessions(page)
          if (stale) return
          all.push(...records)
          if (!records.length || all.length >= total) break
        }
        setList(all)
      } catch (err) {
        if (!stale) setError(err.message)
      } finally {
        if (!stale) setLoading(false)
      }
    }
    load()
    return () => { stale = true }
  }, [refresh, retry])

  function change(item, deleting) {
    setEdit({ ...item, deleting })
    setSaveError('')
  }

  async function save(event) {
    event.preventDefault()
    if (saving || disabled) return
    const { conversationId: id, deleting, title } = edit
    setSaving(true)
    try {
      if (deleting) {
        await api.remove(id)
        if (current === id) select(null)
      } else {
        await api.rename(id, title.trim())
        if (current === id) onRename(title.trim())
      }
      setEdit(null)
      setRetry(n => n + 1)
    } catch (err) {
      setSaveError(err.message)
    } finally {
      setSaving(false)
    }
  }

  const filtered = list.filter(s => s.title.toLowerCase().includes(query.trim().toLowerCase()))
  const close = () => { if (!saving) setEdit(null) }
  return <aside aria-label="会话侧栏">
    <div className="row brand">
      <img src="/crane.svg" alt="" />RAgent
      <button className="icon" title="收起侧栏" aria-label="收起侧栏" onClick={hide}><PanelLeftClose /></button>
    </div>
    <button className="new" disabled={disabled} onClick={() => { setQuery(''); select(null) }}>
      <Plus />新建对话
    </button>
    <button className="library-link" aria-current={library ? 'page' : undefined}
      disabled={disabled} onClick={openLibrary}><Library />知识库</button>
    <label className="search">
      <Search />
      <input type="search" placeholder="搜索对话" aria-label="搜索对话" value={query}
        onChange={e => setQuery(e.target.value)} />
    </label>
    <h2 className="history-label">历史对话</h2>
    <nav aria-label="历史对话">
      {error ? <button className="retry" onClick={() => setRetry(n => n + 1)}>会话加载失败，点击重试</button>
        : !filtered.length && <div className="empty"><MessagesSquare />
          {loading ? '正在加载…' : query ? '没有匹配的对话' : '暂无历史对话'}
        </div>}
      {filtered.map(item => <div key={item.conversationId}
        className={'session' + (!library && item.conversationId === current ? ' selected' : '')}>
        <button disabled={disabled} className="open" title={item.title} onClick={() => select(item)}>
          <MessageSquare /><span>{item.title}</span>
        </button>
        <button className="icon" title="重命名" aria-label="重命名" disabled={disabled}
          onClick={() => change(item, false)}><Pencil /></button>
        <button className="icon" title="删除对话" aria-label="删除对话" disabled={disabled}
          onClick={() => change(item, true)}><Trash2 /></button>
      </div>)}
    </nav>
    <div className="row account">
      <span><UserRound /></span>
      <strong title={user.userName}>{user.userName}</strong>
      <button className="icon" title="使用帮助" aria-label="使用帮助" onClick={help}><CircleHelp /></button>
      <button className="icon" title={disabled ? '请先停止生成' : '退出登录'} aria-label="退出登录"
        disabled={disabled} onClick={logout}><LogOut /></button>
    </div>
    {edit && <Dialog title={edit.deleting ? '删除对话' : '重命名对话'} close={close}>
      <form onSubmit={save}>
        {edit.deleting ? <p>确定删除「{edit.title}」及全部消息吗？删除后无法恢复。</p>
          : <input aria-label="对话标题" required maxLength={128} value={edit.title}
              onChange={e => setEdit({ ...edit, title: e.target.value })} />}
        {saveError && <p role="alert">{saveError}</p>}
        <footer><button type="button" onClick={close}>取消</button>
          <button className="primary" disabled={saving || !edit.title.trim()}>{edit.deleting ? '删除' : '保存'}</button>
        </footer>
      </form>
    </Dialog>}
  </aside>
}
