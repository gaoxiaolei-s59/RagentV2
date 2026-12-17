import { memo, useState } from 'react'
import { Check, Copy, RotateCcw } from 'lucide-react'
import { marked } from 'marked'
import DOMPurify from 'dompurify'

const states = { FAILED: '生成失败', CANCELLED: '已停止生成', TIMEOUT: '生成超时', GENERATING: '生成中…' }

export default memo(function Messages({ turn, retry }) {
  const [copied, setCopied] = useState(false)
  const { answer, status, thinking, elapsedMs } = turn
  const pending = status === 'GENERATING'
  // 模型输出不可信。禁止内嵌图片、表单和自定义样式，保留常用 Markdown。
  const html = DOMPurify.sanitize(marked.parse(answer || '', { breaks: true }), {
    USE_PROFILES: { html: true },
    FORBID_TAGS: ['img', 'style', 'form', 'input', 'button', 'audio', 'video', 'source'],
    FORBID_ATTR: ['style', 'id', 'name'],
  })

  async function copy() {
    try {
      await navigator.clipboard.writeText(answer)
      setCopied(true)
      setTimeout(() => setCopied(false), 1800)
    } catch {
      window.alert('无法访问剪贴板，请手动复制回答')
    }
  }

  return <article>
    <div className="question">{turn.question}</div>
    <div className="assistant"><img src="/crane.svg" alt="" />RAgent</div>
    {thinking && <details open={pending && !answer}>
      <summary>{pending && !answer ? '正在思考…' : '思考过程'}</summary>
      {thinking}
    </details>}
    {answer && <div className="markdown" dangerouslySetInnerHTML={{ __html: html }} />}
    {turn.profileUpdate === 'SAVED' && <div className="memory-result" role="status"><Check />已保存到长期记忆</div>}
    {turn.profileUpdate === 'NOT_SAVED' && <div className="memory-result" role="status">本次未保存长期记忆，请检查内容或稍后重试。</div>}
    <div className="meta">
      {pending && !answer && !thinking && <span className="typing">正在生成…</span>}
      {!pending && <span role="status">{turn.error || states[status] || (!answer && '未收到回答')}</span>}
      {elapsedMs != null && <span title={turn.traceId}>用时 {(elapsedMs / 1000).toFixed(1)} 秒</span>}
      {!pending && answer && <button className="icon" title="复制回答" aria-label="复制回答"
        onClick={copy}>{copied ? <Check /> : <Copy />}</button>}
      {retry && <button className="again" onClick={retry}><RotateCcw />重试</button>}
    </div>
  </article>
})
