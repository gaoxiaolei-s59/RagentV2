import { useEffect, useState } from 'react'
import { BookOpen, Pencil, Trash2 } from 'lucide-react'
import { Dialog } from './Sidebar'
import * as api from './api'

const labels = {
  name: '称呼', occupation: '职业', language: '语言', tech_stack: '技术栈',
  coding_style: '编码风格', answer_style: '回答风格', project: '项目',
  preference: '偏好', framework: '框架', preferred_orm: 'ORM',
}

export default function MemoryDialog({ close }) {
  const [items, setItems] = useState(null)
  const [edit, setEdit] = useState(null)
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const [retry, setRetry] = useState(0)

  useEffect(() => {
    let stale = false
    api.getProfile().then(data => {
      if (!stale) setItems(Object.entries(data))
    }).catch(err => {
      if (!stale) setError(err.message)
    })
    return () => { stale = true }
  }, [retry])

  function cancel() {
    if (busy) return
    setEdit(null)
    setError('')
  }

  async function submit(event) {
    event.preventDefault()
    if (busy) return
    const { key, value, deleting } = edit
    setBusy(true)
    setError('')
    try {
      if (deleting) await api.deleteProfile(key)
      else await api.editProfile(key, value.trim())
      const others = items.filter(([name]) => name !== key)
      setItems(deleting ? others : [[key, value.trim()], ...others])
      setEdit(null)
    } catch (err) {
      setError(err.message)
    } finally {
      setBusy(false)
    }
  }

  const title = edit ? (edit.deleting ? '删除记忆' : '修改记忆') : '长期记忆'
  return <Dialog title={title} close={edit ? cancel : close}>
    {edit ? <form onSubmit={submit}>
      {edit.deleting ? <p>确定删除「{labels[edit.key]}」吗？今后的新对话将不会再读取这项记忆，原有聊天记录会保留。</p>
        : <label>{labels[edit.key]}
          <input required autoFocus maxLength={160} disabled={busy} value={edit.value}
            onChange={e => setEdit({ ...edit, value: e.target.value })} />
        </label>}
      {error && <p role="alert">{error}</p>}
      <footer>
        <button type="button" disabled={busy} onClick={cancel}>取消</button>
        <button className="primary" disabled={busy || !edit.value.trim()}>{edit.deleting ? '确认删除' : '保存'}</button>
      </footer>
    </form> : <div className="memories">
      {error ? <div role="alert">{error}
        <button className="retry" onClick={() => { setError(''); setRetry(n => n + 1) }}>重试</button>
      </div> : !items ? <p role="status">正在读取记忆…</p> : items.length ? <>
        <p>这些信息会在同一账号的新对话中使用。删除对话不会清除长期记忆。</p>
        {items.map(([key, value]) => <div key={key} className="row">
          <div><small>{labels[key] || key}</small>{value}</div>
          <button className="icon" aria-label={'修改' + labels[key]} onClick={() => setEdit({ key, value })}>
            <Pencil />
          </button>
          <button className="icon" aria-label={'删除' + labels[key]} onClick={() => setEdit({ key, value, deleting: true })}>
            <Trash2 />
          </button>
        </div>)}
      </> : <div className="no-memory">
        <BookOpen /><strong>还没有长期记忆</strong>
        <p>在对话中说“请记住我的职业是后端工程师”，保存后就能在这里查看和修改。</p>
      </div>}
    </div>}
  </Dialog>
}
