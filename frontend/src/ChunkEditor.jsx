import { useEffect, useRef, useState } from 'react'
import { Check, ChevronDown, ChevronUp, Download, Eye, Layers, LoaderCircle, RefreshCw, SlidersHorizontal } from 'lucide-react'
import { Dialog } from './Sidebar'
import { download, FileMark, Lengths, Original, Pager, Status } from './KnowledgeControls'
import { canConfirm, dateTime, formatSize, inline, isTable, knowledge } from './knowledge.js'

const strategies = { AUTO: '自动切块', RECURSIVE: '递归切块', FIXED_SIZE: '固定长度', TABLE: '表格切块' }

function hint(strategy, ext) {
  if (strategy === 'FIXED_SIZE') return '按指定字符数滑动窗口，保留相邻切块的重叠部分。'
  if (strategy === 'RECURSIVE') return '依次尝试段落、换行、句末和空白，最后按长度切分。'
  if (isTable(ext)) return '按工作表合并完整数据行，只有超长行会拆分并重叠。'
  if (ext === 'pdf') return '逐页提取文字，页内按段落切分。扫描件需先完成 OCR。'
  if (ext.startsWith('ppt')) return '每张幻灯片独立切块，超长内容在页内继续切分。'
  if (ext === 'txt') return '优先保留完整段落，超长段落按句末和空白继续切分。'
  return '按标题层级分章，保留完整章节路径。长章节按段落继续切分。'
}

function Chunk({ item }) {
  const [expanded, setExpanded] = useState(false)
  const { sheet, startRow, endRow } = item.metadata || {}
  const source = [item.heading, sheet, item.startPage && '第 ' + item.startPage + ' 页',
    startRow && '第 ' + startRow + (endRow && endRow !== startRow ? '–' + endRow : '') + ' 行'].filter(Boolean)
  const long = item.content.length > 240 || item.content.split('\n', 7).length > 6
  return <div className="kb-chunk">
    <div className="kb-chunk-meta"><b>#{String(item.chunkNo).padStart(3, '0')}</b>
      <span>{source.join(' · ')}</span><small>{item.tokenCount ?? '—'} tokens</small></div>
    <div className={long && !expanded ? 'kb-text clipped' : 'kb-text'}>{item.content}</div>
    {long && <button className="kb-link" aria-expanded={expanded} onClick={() => setExpanded(!expanded)}>
      {expanded ? <>收起<ChevronUp /></> : <>展开全文<ChevronDown /></>}</button>}
  </div>
}

export default function ChunkEditor({ path, doc, base, user }) {
  const key = 'ragent.chunk.' + (user.userId || user.userName) + '.' + path
  const [options, setOptions] = useState({ strategy: 'AUTO', chunkSize: doc.chunkSize, chunkOverlap: doc.chunkOverlap, cleanText: true })
  const [tab, setTab] = useState(doc.processStatus === 'READY' || !doc.enabled || !base.enabled ? 'live' : 'preview')
  const [preview, setPreview] = useState(null)
  const [live, setLive] = useState(null)
  const [task, setTask] = useState(null)
  const [tracking, setTracking] = useState(() => sessionStorage.getItem(key) || (doc.processStatus === 'PROCESSING' ? 'document' : ''))
  const [retryPoll, setRetryPoll] = useState(0)
  const [pollError, setPollError] = useState('')
  const [busy, setBusy] = useState('')
  const [error, setError] = useState('')
  const [dialog, setDialog] = useState('')
  const [expired, setExpired] = useState(false)
  const results = useRef(null)
  const title = useRef(null)
  const disabled = !base.enabled || !doc.enabled
  const locked = Boolean(busy || tracking)
  const params = { ...options, chunkSize: Number(options.chunkSize), chunkOverlap: Number(options.chunkOverlap) }
  const confirmable = !expired && canConfirm(preview, params)
  const data = tab === 'preview' ? preview : live
  const pagePath = path + '/chunks'

  useEffect(() => {
    // 手机端预览可能已经滚出标题区域，提交和异常时确保能看见任务反馈。
    if (tracking || error || pollError) title.current?.scrollIntoView({ block: 'start' })
  }, [tracking, error, pollError])

  useEffect(() => {
    setExpired(false)
    if (!preview) return
    const timer = setTimeout(() => setExpired(true), Math.max(0, Date.parse(preview.expiresAt) - Date.now()))
    return () => clearTimeout(timer)
  }, [preview])

  // 刷新后从服务端恢复当前用户的快照或任务。其他标签页提交的任务仅查询文档状态。
  useEffect(() => {
    if (!tracking) return
    let stale = false
    let timer
    async function poll() {
      try {
        const external = tracking === 'document'
        const result = external ? await knowledge.get(path) : await knowledge.task(path, tracking)
        if (stale) return
        const current = external ? { status: result.processStatus, errorMessage: result.errorMessage } : result
        setTask(current)
        if (current.status === 'PROCESSING' || (!external && current.status === 'PENDING')) {
          timer = setTimeout(poll, 2000)
          return
        }
        if (current.status === 'PREVIEW' && !disabled) {
          const draft = await knowledge.pages(pagePath + '/preview/' + tracking, 1)
          if (stale) return
          setPreview(draft)
          setOptions({ strategy: draft.strategy, chunkSize: draft.chunkSize, chunkOverlap: draft.chunkOverlap,
            cleanText: draft.cleanText })
          setTab('preview')
        } else if (current.status === 'READY') {
          sessionStorage.removeItem(key)
          setPreview(null)
          setLive(null)
          setTab('live')
          if (external) setOptions(prev => ({ ...prev, chunkSize: result.chunkSize, chunkOverlap: result.chunkOverlap }))
        }
        setTracking('')
      } catch (err) {
        if (!stale) setPollError(err.message)
      }
    }
    poll()
    return () => { stale = true; clearTimeout(timer) }
  }, [tracking, retryPoll, path, key, pagePath, disabled])

  useEffect(() => {
    if (tab !== 'live' || live || tracking) return
    const controller = new AbortController()
    knowledge.pages(pagePath, 1, {}, controller.signal).then(setLive).catch(err => {
      if (!controller.signal.aborted) setError(err.message)
    })
    return () => controller.abort()
  }, [tab, live, tracking, pagePath])

  function update(patch) {
    setOptions(prev => ({ ...prev, ...patch }))
    setTab('preview')
    setError('')
  }

  async function run(action, work) {
    if (locked) return
    setBusy(action)
    setError('')
    try { await work() }
    catch (e) { setError(e.name === 'TimeoutError' ? '请求超时，请检查连接后重试' : e.message) }
    finally { setBusy('') }
  }

  function showResults() {
    results.current?.scrollIntoView({ block: 'start', behavior: 'smooth' })
  }

  function generate(e) {
    e.preventDefault()
    run('preview', async () => {
      const snapshot = await knowledge.preview(path, params)
      sessionStorage.setItem(key, snapshot.previewId)
      setPreview(snapshot)
      setTask(null)
      setTab('preview')
      showResults()
    })
  }

  function publish(retry) {
    setDialog('')
    if (!retry && !canConfirm(preview, params)) return setError('请使用当前参数重新预览')
    run('submit', async () => {
      const result = retry ? await knowledge.retry(path, task.taskId) : await knowledge.confirm(path, preview.previewId)
      sessionStorage.setItem(key, result.taskId)
      setTask(result)
      setTracking(result.taskId)
      setPollError('')
    })
  }

  function go(page) {
    run('page', async () => {
      if (tab === 'preview') setPreview(await knowledge.pages(pagePath + '/preview/' + preview.previewId, page))
      else setLive(await knowledge.pages(pagePath, page))
      showResults()
    })
  }

  return <>
    <div className="kb-title kb-doc-title" ref={title}>
      <FileMark ext={doc.fileExtension} />
      <div><h1>{doc.name}</h1><p>{doc.fileExtension.toUpperCase()} · {formatSize(doc.fileSize)} · {dateTime(doc.createTime)} 上传</p></div>
      <div className="kb-tools">
        {inline(doc.fileExtension) && <button className="kb-btn" disabled={disabled} onClick={() => setDialog('view')}><Eye />原件预览</button>}
        <button className="kb-btn" disabled={disabled || locked} onClick={() => run('file', () => download(path, doc))}>
          <Download />下载</button>
      </div>
    </div>
    {disabled && <div className="kb-note">知识库或文档已停用，仅可查看已入库的切块。</div>}
    {pollError ? <div role="alert" className="kb-note">{pollError}
      <button onClick={() => { setPollError(''); setRetryPoll(n => n + 1) }}>重试查询</button>
      <button onClick={() => { setPollError(''); setTracking(''); setTask(null); sessionStorage.removeItem(key) }}>停止跟踪</button>
    </div> : tracking ? <Status>{task?.status === 'PENDING' ? '等待后台入库…' : task?.status === 'PROCESSING' ? '正在入库…' : '正在同步任务…'}</Status>
      : task?.status === 'READY' ? <div role="status" className="kb-note success"><Check />入库完成{task.published != null && ' · 共 ' + task.published + ' 块'}</div>
      : (task?.status === 'FAILED' || (!task && !preview && doc.processStatus === 'FAILED')) &&
        <div className="kb-note" role="alert">{task?.errorMessage || doc.errorMessage || '入库失败，请重新预览'}
          {task?.taskId && <button disabled={disabled || locked} onClick={() => setDialog('retry')}><RefreshCw />重试上次入库</button>}</div>}
    {error && <div className="kb-note" role="alert">{error}
      {tab === 'live' && !live && <button onClick={() => go(1)}>重新加载</button>}</div>}
    <div className="kb-editor">
      <form className="kb-settings kb-form" onSubmit={generate}>
        <h2><SlidersHorizontal />切块设置</h2>
        <label>切块策略<select value={options.strategy} disabled={disabled || locked}
          onChange={e => update({ strategy: e.target.value })}>
          {Object.entries(strategies).filter(([id]) => id !== 'TABLE' || isTable(doc.fileExtension))
            .map(([id, value]) => <option key={id} value={id}>{value}</option>)}
        </select></label>
        <p>{hint(options.strategy, doc.fileExtension)}</p>
        <Lengths options={options} update={update} disabled={disabled || locked} />
        <label className="kb-switch">文本清洗<input type="checkbox" checked={options.cleanText}
          disabled={disabled || locked} onChange={e => update({ cleanText: e.target.checked })} /></label>
        <p>统一换行，清理行尾空白和多余空行。</p>
        <button className="kb-btn primary" disabled={disabled || locked}>
          {busy === 'preview' ? <><LoaderCircle className="spin" />正在切块…</> : <><Eye />{preview ? '重新预览' : '预览切块'}</>}</button>
      </form>
      <div className="kb-results" ref={results}>
        <div className="kb-tabs">
          {[['preview', '切块预览'], ['live', '已入库']].map(([id, label]) =>
            <button key={id} disabled={locked} aria-pressed={tab === id}
              onClick={() => { setTab(id); setError('') }}>{label}</button>)}
          {data && <span>共 {data.total} 块</span>}
        </div>
        {tab === 'preview' && preview && <div className="kb-summary">
          <span>{expired ? '预览已过期，请重新预览' : !confirmable ? '参数已变化，请重新预览'
            : strategies[preview.strategy] + ' · ' + dateTime(preview.expiresAt) + ' 到期'}</span>
          <button className="kb-btn primary" disabled={disabled || !confirmable || locked || task?.status === 'FAILED'}
            onClick={() => setDialog('confirm')}><Check />确认入库</button>
        </div>}
        {busy === 'preview' || (tab === 'live' && !live && !error && !tracking) ? <Status>正在读取切块…</Status>
          : data?.records.length ? <>
            {data.records.map(row => <Chunk key={row.id} item={row} />)}
            <Pager data={data} go={go} busy={locked} />
          </> : !tracking && <div className="kb-empty"><Layers />
            <h2>{tab === 'live' ? '暂无已入库切块' : '等待切块预览'}</h2>
            <p>{tab === 'live' ? '确认预览并完成入库后，可在这里查看正式切块。' : '选择切块策略后，点击「预览切块」查看结果。'}</p>
          </div>}
      </div>
    </div>
    {dialog === 'view' ? <Original path={path} doc={doc} close={() => setDialog('')} /> : dialog &&
      <Dialog title={dialog === 'retry' ? '重试上次入库' : '确认入库'} close={() => setDialog('')}>
        <p>将「{doc.name}」的 {dialog === 'retry' ? task.total : preview.total} 个切块提交后台处理。成功后将替换此文档之前的正式切块。</p>
        <footer><button onClick={() => setDialog('')}>取消</button>
          <button className="primary" onClick={() => publish(dialog === 'retry')}>提交入库</button></footer>
      </Dialog>}
  </>
}
