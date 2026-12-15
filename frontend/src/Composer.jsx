import { useLayoutEffect, useRef, useState } from 'react'
import { ArrowUp, Brain, CodeXml, Feather, Lightbulb, BookOpen, Square, LoaderCircle } from 'lucide-react'

const suggestions = [
  [Feather, '帮我写作', '帮我写一封简洁、真诚的邮件，主题是：'],
  [CodeXml, '编程助手', '请帮我分析下面这段代码，并给出优化建议：'],
  [Lightbulb, '灵感启发', '请从不同角度给我 5 个创意，主题是：'],
  [BookOpen, '学习计划', '请为我制定一份为期两周的学习计划，我想学习：'],
]

export default function Composer({ welcome, busy, streaming, stopping, onSend, onStop }) {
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
    onSend(text.trim(), deep)
    setText('')
  }

  return <div className="compose">
    {welcome && <div className="greeting">
      <img src="/crane.svg" alt="" />
      <h1>你好，我是 RAgent</h1>
    </div>}
    <form className="composer" onSubmit={submit}>
      <textarea ref={input} aria-label="输入问题" placeholder="有什么想问的？" rows={1}
        value={text} maxLength={500} onChange={e => setText(e.target.value)}
        onKeyDown={e => {
          if (e.key === 'Enter' && !e.shiftKey && !e.nativeEvent.isComposing && e.keyCode !== 229) submit(e)
        }} />
      <div className="row">
        <button className="deep" type="button" aria-pressed={deep} onClick={() => setDeep(!deep)}>
          <Brain />深度思考
        </button>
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
    {welcome && <div className="suggestions">
      {suggestions.map(([Icon, title, prompt]) => <button key={title} onClick={() => {
        setText(prompt)
        input.current.focus()
      }}><Icon />{title}</button>)}
    </div>}
  </div>
}
