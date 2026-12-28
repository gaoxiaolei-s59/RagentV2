import { Dialog } from './Sidebar'
import { citation } from './api'
import { memo, useState } from 'react'
import { Check, Copy, RotateCcw } from 'lucide-react'
import { marked } from 'marked'
import DOMPurify from 'dompurify'

const states = { FAILED: '生成失败', CANCELLED: '已停止生成', TIMEOUT: '生成超时', GENERATING: '生成中…' }

function position(source) {
  const { startPage, endPage, heading, metadata } = source
  const range = (start, end) => end && end !== start ? start + '–' + end : start
  return [heading, startPage && '第 ' + range(startPage, endPage) + ' 页', metadata?.sheet,
    metadata?.startRow && '第 ' + range(metadata.startRow, metadata.endRow) + ' 行'].filter(Boolean).join(' · ')
}

export default memo(function Messages({ turn, retry, conversationId }) {
  const [source, setSource] = useState(null)
  const citations = turn.citations || []
  async function inspect(item) {
    setSource({ item })
    try {
      const detail = await citation(conversationId, turn.taskId, item.ref)
      setSource(current => current?.item === item ? { item, detail } : current)
    } catch (err) {
      setSource(current => current?.item === item ? { item, error: err.message } : current)
    }
  }
  const [copied, setCopied] = useState(false)
  const { answer, status, thinking, elapsedMs } = turn
  const pending = status === 'GENERATING'
  // 模型输出不可信。禁止内嵌图片、表单和自定义样式，保留常用 Markdown。
  const fragment = DOMPurify.sanitize(marked.parse(answer || '', { breaks: true }), {
    RETURN_DOM_FRAGMENT: true, ALLOW_DATA_ATTR: false,
    USE_PROFILES: { html: true },
    FORBID_TAGS: ['img', 'style', 'form', 'input', 'button', 'audio', 'video', 'source'],
    FORBID_ATTR: ['style', 'id', 'name'],
  })

  // 先净化 Markdown，再由页面为本轮服务端登记的引用生成按钮。
  const markup = document.createElement('div')
  markup.append(fragment)
  if (!pending && citations.length) {
    const walker = document.createTreeWalker(markup, NodeFilter.SHOW_TEXT)
    const nodes = []
    while (walker.nextNode()) nodes.push(walker.currentNode)
    for (const node of nodes) {
      if (node.parentElement.closest('pre,code,a')) continue
      const parts = node.textContent.split(/(\[[1-9]\d*\])/g)
      if (parts.length === 1) continue
      node.replaceWith(...parts.map((part, index) => {
        const item = index % 2 && citations.find(entry => '[' + entry.ref + ']' === part)
        if (!item) return part
        const button = document.createElement('button')
        button.type = 'button'
        button.dataset.ref = item.ref
        button.className = 'rag-ref'
        button.title = item.documentName
        button.textContent = part
        return button
      }))
    }
  }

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
    {answer && <div className="markdown" dangerouslySetInnerHTML={{ __html: markup.innerHTML }}
      onClick={event => {
        const item = citations.find(entry => String(entry.ref) === event.target.dataset.ref)
        if (item) inspect(item)
      }} />}
    {!pending && citations.length > 0 && <div className="rag-sources" aria-label="引用来源">
      {citations.map(item => <button key={item.ref} onClick={() => inspect(item)} title={position(item)}>
        <strong>[{item.ref}]</strong><span>{item.documentName}</span>
      </button>)}
    </div>}
    {source && <Dialog title={'[' + source.item.ref + '] ' + source.item.documentName} close={() => setSource(null)}>
      {source.error ? <p role="alert">{source.error}</p> : !source.detail ? <p>正在核对原文…</p> : <>
        <p>{position(source.detail)}</p>
        <div className="rag-text">{source.detail.content}</div>
        <p>切片 {source.detail.chunkId}</p>
      </>}
    </Dialog>}
    <div className="meta">
      {pending && !answer && !thinking && <span className="typing">
        {turn.knowledgeBaseId && !turn.retrieval ? '正在检索知识库…' : '正在生成…'}
      </span>}
      {turn.retrieval && <span>检索 {turn.retrieval.elapsedMs} ms · 选用 {turn.retrieval.selected} 条</span>}
      {!pending && status === 'COMPLETED' && turn.retrieval?.selected > 0 && !citations.length &&
        <span>模型未标注有效引用</span>}
      {!pending && <span role="status">{turn.error || states[status] || (!answer && '未收到回答')}</span>}
      {elapsedMs != null && <span title={turn.traceId}>用时 {(elapsedMs / 1000).toFixed(1)} 秒</span>}
      {!pending && answer && <button className="icon" title="复制回答" aria-label="复制回答"
        onClick={copy}>{copied ? <Check /> : <Copy />}</button>}
      {retry && <button className="again" onClick={retry}><RotateCcw />重试</button>}
    </div>
  </article>
})
