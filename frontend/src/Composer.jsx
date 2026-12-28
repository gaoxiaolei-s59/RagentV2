import { useEffect, useLayoutEffect, useRef, useState } from 'react'
import { Dialog } from './Sidebar'
import { knowledge, root } from './knowledge'
import { ArrowUp, Library, Check, Brain, CodeXml, Feather, Lightbulb, BookOpen, Square, LoaderCircle } from 'lucide-react'

const suggestions = [
  [Feather, '帮我写作', '帮我写一封简洁、真诚的邮件，主题是：'],
  [CodeXml, '编程助手', '请帮我分析下面这段代码，并给出优化建议：'],
  [Lightbulb, '灵感启发', '请从不同角度给我 5 个创意，主题是：'],
  [BookOpen, '学习计划', '请为我制定一份为期两周的学习计划，我想学习：'],
]

function BasePicker({ current, choose, close }) {
  const [term, setTerm] = useState('')
  const [page, setPage] = useState(1)
  const [result, setResult] = useState(null)
  const [error, setError] = useState('')
  useEffect(() => {
    const controller = new AbortController()
    setResult(null)
    setError('')
    const timer = setTimeout(() => {
      knowledge.pages(root, page, { enabled: true, name: term.trim() }, controller.signal)
        .then(data => { if (!controller.signal.aborted) setResult(data) })
        .catch(err => { if (!controller.signal.aborted) setError(err.message) })
    }, 150)
    return () => { clearTimeout(timer); controller.abort() }
  }, [page, term])

  return <Dialog title="选择知识库" close={close}>
    <input aria-label="搜索知识库" placeholder="搜索知识库" value={term}
      onChange={e => { setTerm(e.target.value); setPage(1) }} />
    <div className="rag-options">
      <button type="button" onClick={() => choose(null)}>普通对话{!current && <Check />}</button>
      {result?.records.map(item => <button key={item.id} type="button" onClick={() => choose(item)}>
        <Library /><span>{item.name}</span>{item.id === current?.id && <Check />}
      </button>)}
    </div>
    {error ? <p role="alert">{error}</p> : !result ? <p>正在加载…</p>
      : !result.records.length ? <p>没有匹配的已启用知识库</p> : null}
    {result?.total > 10 && <div className="row">
      <button disabled={page === 1} onClick={() => setPage(page - 1)}>上一页</button>
      <span>{page} / {Math.ceil(result.total / 10)}</span>
      <button disabled={page * 10 >= result.total} onClick={() => setPage(page + 1)}>下一页</button>
    </div>}
  </Dialog>
}

export default function Composer({ welcome, busy, streaming, stopping, onSend, onStop, canSearch, base, onBase }) {
  const [choosing, setChoosing] = useState(false)
  const [text, setText] = useState('')
  const [deep, setDeep] = useState(false)
  const input = useRef(null)

  useLayoutEffect(() => {
    input.current.style.height = 'auto'
    input.current.style.height = input.current.scrollHeight + 'px'
  }, [text, welcome])

  function submit(e) {
    e.preventDefault()
    if (busy || !text.trim()) return
    onSend(text.trim(), deep, base?.id)
    setText('')
  }

  return <div className="compose">
    {welcome && <div className="greeting">
      <img src="/crane.svg" alt="" />
      <h1>你好，我是 RAgent</h1>
    </div>}
    <form className="composer" onSubmit={submit}>
      <textarea ref={input} aria-label="输入问题" placeholder={base ? '根据所选知识库提问…' : '有什么想问的？'} rows={1}
        value={text} maxLength={500} onChange={e => setText(e.target.value)}
        onKeyDown={e => {
          if (e.key === 'Enter' && !e.shiftKey && !e.nativeEvent.isComposing && e.keyCode !== 229) submit(e)
        }} />
      <div className="row">
        <button className="deep" type="button" aria-pressed={deep} onClick={() => setDeep(!deep)}>
          <Brain />深度思考
        </button>
        {canSearch && <button className="deep rag-picker" type="button" aria-pressed={Boolean(base)}
          disabled={busy} title={base?.name || '选择知识库'} onClick={() => setChoosing(true)}>
          <Library /><span>{base?.name || '知识库'}</span>
        </button>}
        <span className="count">{text.length} / 500</span>
        {streaming
          ? <button type="button" key="stop" title="停止生成" aria-label="停止生成" className="send"
              disabled={stopping} onClick={onStop}>
              {stopping ? <LoaderCircle className="spin" /> : <Square size={16} fill="currentColor" />}
            </button>
          : <button type="submit" key="send" title="发送" aria-label="发送" className="send"
              disabled={busy || !text.trim()}><ArrowUp size={23} strokeWidth={2.4} /></button>}
      </div>
    </form>
    {choosing && <BasePicker current={base} close={() => setChoosing(false)}
      choose={item => { onBase(item); setChoosing(false); input.current?.focus() }} />}
    {welcome && <div className="suggestions">
      {suggestions.map(([Icon, title, prompt]) => <button key={title} onClick={() => {
        setText(prompt)
        input.current.focus()
      }}><Icon />{title}</button>)}
    </div>}
  </div>
}
