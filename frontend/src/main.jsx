import { useEffect, useLayoutEffect, useRef, useState } from 'react'
import { createRoot } from 'react-dom/client'
import { Moon, PanelLeftOpen, SquarePen, Sun } from 'lucide-react'
import Sidebar, { Dialog } from './Sidebar'
import Composer from './Composer'
import Messages from './Messages'
import AuthGate from './AuthGate'
import MemoryDialog from './MemoryDialog'
import * as api from './api'
import './style.css'

const small = window.matchMedia('(max-width: 760px)')

function App({ user, logout }) {
  const [sidebar, setSidebar] = useState(!small.matches)
  const [dark, setDark] = useState(localStorage.getItem('theme') === 'dark')
  const [help, setHelp] = useState(false)
  const [memoryOpen, setMemoryOpen] = useState(false)
  const [refresh, setRefresh] = useState(0)
  const [session, setSession] = useState(null)
  const [turns, setTurns] = useState([])
  const [nextPage, setNextPage] = useState(null)
  const [loading, setLoading] = useState(false)
  const [streaming, setStreaming] = useState(false)
  const [stopping, setStopping] = useState(false)
  const [notice, setNotice] = useState('')
  const [draftKey, setDraftKey] = useState(0)
  const transcript = useRef(null)
  const stick = useRef(true)
  const beforeHeight = useRef(0)
  const request = useRef(null)
  const active = useRef(null)
  const welcome = !session && !turns.length

  useEffect(() => {
    const resize = () => setSidebar(!small.matches)
    small.addEventListener('change', resize)
    return () => {
      small.removeEventListener('change', resize)
      request.current?.abort()
      active.current?.controller.abort()
    }
  }, [])

  useLayoutEffect(() => {
    const box = transcript.current
    if (!box) return
    if (beforeHeight.current) {
      box.scrollTop += box.scrollHeight - beforeHeight.current
      beforeHeight.current = 0
    } else if (stick.current) box.scrollTop = box.scrollHeight
  }, [turns])

  async function load(item, page) {
    request.current?.abort()
    const controller = new AbortController()
    request.current = controller
    setLoading(true)
    setNotice('')
    try {
      const { records, total } = await api.history(item.conversationId, page, controller.signal)
      if (controller.signal.aborted) return
      if (page > 1) beforeHeight.current = transcript.current.scrollHeight
      setTurns(rows => {
        // 新增轮次会使服务端分页边界后移，按任务 ID 去掉重复记录。
        const ids = new Set(rows.map(row => row.taskId))
        return [...records.filter(row => !ids.has(row.taskId)).reverse(), ...rows]
      })
      setNextPage(page * 20 < total ? page + 1 : null)
    } catch (err) {
      if (!controller.signal.aborted) {
        setNotice(err.message)
        setNextPage(page)
      }
    } finally {
      if (!controller.signal.aborted) setLoading(false)
    }
  }

  function select(item) {
    if (active.current) return
    request.current?.abort()
    setLoading(false)
    setSession(item)
    setTurns([])
    setNextPage(null)
    setNotice('')
    setDraftKey(n => n + 1)
    stick.current = true
    if (small.matches) setSidebar(false)
    if (item) load(item, 1)
  }

  async function cancel() {
    const task = active.current
    if (!task) return
    task.stopRequested = true
    setStopping(true)
    if (!task.id) return // meta 到达后立即补发停止请求，等待 cancelled 事件。
    try {
      await api.stop(task.id)
    } catch (err) {
      if (active.current === task) {
        setStopping(false)
        setNotice('停止失败：' + err.message)
      }
    }
  }

  async function send(question, deepThinking) {
    if (active.current || loading) return
    const task = { controller: new AbortController() }
    active.current = task
    stick.current = true
    setStreaming(true)
    setNotice('')
    const turn = { question, deepThinking, status: 'GENERATING', answer: '', thinking: '' }
    setTurns(rows => [...rows, { ...turn }])
    function update() {
      const snapshot = { ...turn }
      setTurns(rows => [...rows.slice(0, -1), snapshot])
    }
    try {
      await api.streamChat({ question, deepThinking, conversationId: session?.conversationId }, (event, data) => {
        switch (event) {
          case 'meta':
            task.id = data.taskId
            Object.assign(turn, data)
            if (!session) setSession({ conversationId: data.conversationId, title: [...question].slice(0, 32).join('') })
            setRefresh(n => n + 1)
            if (task.stopRequested) cancel()
            break
          case 'thinking': turn.thinking += data.delta; break
          case 'content': turn.answer += data.delta; break
          case 'done':
          case 'cancelled':
            turn.status = event === 'done' ? 'COMPLETED' : 'CANCELLED'
            turn.elapsedMs = data.elapsedMs
            turn.profileUpdate = data.profileUpdate
            break
        }
        update()
      }, task.controller.signal)
    } catch (err) {
      turn.status = 'FAILED'
      turn.error = err.message
      update()
    } finally {
      active.current = null
      setStreaming(false)
      setStopping(false)
    }
  }

  return <div className={'app' + (dark ? ' dark' : '') + (sidebar ? ' expanded' : '')}>
    <Sidebar user={user} logout={logout} current={session?.conversationId} disabled={streaming} select={select}
      openMemory={() => setMemoryOpen(true)}
      hide={() => setSidebar(false)} refresh={refresh} help={() => setHelp(true)}
      onRename={title => setSession({ ...session, title })} />
    {sidebar && <button className="scrim" aria-label="关闭侧栏" onClick={() => setSidebar(false)} />}
    <main className={welcome ? 'welcome' : 'chat'}>
      <header className="row">
        {!sidebar && <button className="icon" title="展开侧栏" aria-label="展开侧栏" onClick={() => setSidebar(true)}>
          <PanelLeftOpen /></button>}
        {!welcome && <strong>{session?.title || '新对话'}</strong>}
        <div className="tools">
          {!sidebar && <button className="icon" title="新建对话" aria-label="新建对话" disabled={streaming}
            onClick={() => select(null)}><SquarePen /></button>}
          <button className="icon" title="切换主题" aria-label="切换主题" onClick={() => {
            setDark(!dark)
            localStorage.setItem('theme', dark ? 'light' : 'dark')
          }}>{dark ? <Sun /> : <Moon />}</button>
        </div>
      </header>
      {!welcome && <div className="transcript" ref={transcript} onScroll={e => {
        const box = e.currentTarget
        stick.current = box.scrollHeight - box.scrollTop - box.clientHeight < 60
      }}>
        <div className="thread">
          {loading ? <p className="loading">正在加载对话…</p>
            : nextPage && <button className="older" disabled={streaming}
                onClick={() => load(session, nextPage)}>{nextPage === 1 ? '重新加载' : '查看更早的消息'}</button>}
          {turns.map((turn, i) => <Messages key={turn.taskId || i} turn={turn}
            retry={i === turns.length - 1 && !streaming && !loading && ['FAILED', 'TIMEOUT'].includes(turn.status)
              ? () => send(turn.question, turn.deepThinking) : null} />)}
        </div>
      </div>}
      {notice && <div role="alert">{notice}</div>}
      <Composer key={draftKey} welcome={welcome} busy={loading || streaming || nextPage === 1}
        streaming={streaming} stopping={stopping} onSend={send} onStop={cancel} />
      <div className="disclaimer">内容由 AI 生成，请注意甄别</div>
    </main>
    {memoryOpen && <MemoryDialog close={() => setMemoryOpen(false)} />}
    {help && <Dialog title="使用帮助" close={() => setHelp(false)}>
      <p>按 Enter 发送，Shift + Enter 换行。每次最多输入 500 个字符。</p>
      <p>开启深度思考后可展开查看模型返回的思考过程。点击方形停止按钮可中止生成。</p>
      <p>历史对话保存在当前账号下，使用同一账号重新登录后可以继续提问。</p>
      <p>发送“请记住我的职业是后端工程师”可以保存长期记忆。在侧栏的“长期记忆”中查看、修改或删除。</p>
    </Dialog>}
  </div>
}

createRoot(document.getElementById('root')).render(
  <AuthGate>{(user, logout) => <App user={user} logout={logout} />}</AuthGate>
)
