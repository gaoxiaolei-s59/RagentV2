import { useEffect, useState } from 'react'
import { ArrowLeft, ChevronRight, Download, Ellipsis, Eye, FolderOpen, FolderPlus, Layers,
  Library, Pencil, Plus, Power, RefreshCw, Search, Trash2, UploadCloud } from 'lucide-react'
import { dateTime, documentStatus, formatSize, inline, knowledge, root } from './knowledge.js'
import { download, FileMark, Manage, Original, Pager, Status, Upload } from './KnowledgeControls'
import ChunkEditor from './ChunkEditor'
import './knowledge.css'

function Actions({ item, isDoc, blocked, act }) {
  const [open, setOpen] = useState(false)
  return <div className="kb-actions" onBlur={e => { if (!e.currentTarget.contains(e.relatedTarget)) setOpen(false) }}
    onKeyDown={e => { if (e.key === 'Escape') setOpen(false) }}>
    <button className="icon" aria-label={item.name + ' 的操作'} aria-expanded={open}
      onClick={() => setOpen(!open)}><Ellipsis /></button>
    {open && <div className="kb-menu" onMouseDown={e => e.preventDefault()} onClick={() => setOpen(false)}>
      {isDoc && <>
        {inline(item.fileExtension) && <button disabled={blocked} onClick={() => act('view')}><Eye />预览原件</button>}
        <button disabled={blocked} onClick={() => act('download')}><Download />下载原件</button>
      </>}
      <button onClick={() => act('edit')}><Pencil />{isDoc ? '重命名' : '编辑'}</button>
      <button onClick={() => act('toggle')}><Power />{item.enabled ? '停用' : '启用'}</button>
      <button className="kb-danger" onClick={() => act('delete')}><Trash2 />删除</button>
    </div>}
  </div>
}

function Listing({ base, kb }) {
  const isDoc = Boolean(kb)
  const basePath = root + '/' + kb
  const path = isDoc ? basePath + '/docs' : root
  const [query, setQuery] = useState('')
  const [filter, setFilter] = useState({})
  const [page, setPage] = useState(1)
  const [version, setVersion] = useState(0)
  const [data, setData] = useState(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [dialog, setDialog] = useState(null)
  const reload = () => setVersion(n => n + 1)
  const disabled = isDoc && !base.enabled
  const label = isDoc ? '文档' : '知识库'
  const searching = Boolean(filter.name || filter.processStatus)
  const create = () => setDialog({ action: isDoc ? 'upload' : 'new' })

  useEffect(() => {
    if (query.trim() === (filter.name || '')) return
    const timer = setTimeout(() => {
      setFilter(prev => ({ ...prev, name: query.trim() }))
      setPage(1)
    }, 250)
    return () => clearTimeout(timer)
  }, [query, filter.name])

  useEffect(() => {
    const controller = new AbortController()
    let timer
    setLoading(true)
    setError('')
    knowledge.pages(path, page, filter, controller.signal).then(result => {
      if (controller.signal.aborted) return
      if (!result.records.length && page > 1) {
        setPage(page - 1)
        return
      }
      setData(result)
      if (result.records.some(row => row.processStatus === 'PROCESSING')) timer = setTimeout(reload, 4000)
    }).catch(e => { if (!controller.signal.aborted) setError(e.message) })
      .finally(() => { if (!controller.signal.aborted) setLoading(false) })
    return () => { controller.abort(); clearTimeout(timer) }
  }, [path, page, filter, version])

  function actions(item) {
    const url = path + '/' + item.id
    return <Actions item={item} isDoc={isDoc} blocked={disabled || !item.enabled} act={action => {
      if (action === 'download') download(url, item).catch(e => setError(e.message))
      else setDialog({ action, item, path: url })
    }} />
  }
  const close = () => setDialog(null)
  return <>
    <div className="kb-title">
      <div><h1>{isDoc ? base.name : '知识库管理'}</h1>
        <p>{isDoc ? (base.description || '管理原始文档与已入库的切块') : '集中管理文档，预览并发布切块。'}</p></div>
      <button className="kb-btn primary" disabled={disabled} onClick={create}>
        {isDoc ? <><UploadCloud />上传文档</> : <><Plus />新建知识库</>}</button>
    </div>
    {disabled && <div className="kb-note">知识库已停用，请在知识库列表中启用后再上传或切块。</div>}
    <div className="kb-toolbar">
      <label className="kb-search"><Search /><input type="search" placeholder={'搜索' + label}
        aria-label={'搜索' + label} maxLength={255} value={query} onChange={e => setQuery(e.target.value)} /></label>
      {isDoc && <select aria-label="入库状态" value={filter.processStatus || ''} onChange={e => {
        const next = { ...filter }
        if (e.target.value) next.processStatus = e.target.value
        else delete next.processStatus
        setFilter(next)
        setPage(1)
      }}><option value="">全部状态</option>
        {Object.entries(documentStatus).map(([key, value]) => <option key={key} value={key}>{value}</option>)}
      </select>}
      <button className="icon" disabled={loading} title="刷新" aria-label="刷新" onClick={reload}>
        <RefreshCw className={loading ? 'spin' : ''} /></button>
      {data && <span>共 {data.total} {isDoc ? '份文档' : '个知识库'}</span>}
    </div>
    {error && <Status retry={reload}>{error}</Status>}
    {!data ? !error && <Status>正在加载{label}…</Status> : !data.records.length ?
      <div className="kb-empty">
        {searching ? <Search /> : isDoc ? <UploadCloud /> : <FolderPlus />}
        <h2>{searching ? '没有匹配的' + label : isDoc ? '还没有文档' : '创建第一个知识库'}</h2>
        <p>{searching ? '试试其他关键词或筛选条件。' : isDoc ? '支持 PDF、Word、Markdown、表格、幻灯片和纯文本。' : '新建知识库后，就可以上传文档并按文件结构切块。'}</p>
        {!searching && !disabled && <button className="kb-btn" onClick={create}><Plus />{isDoc ? '选择文档' : '创建知识库'}</button>}
      </div> : <>
        {isDoc ? <div className="kb-files">
          <div className="kb-file kb-columns"><span>文档名称</span><span>入库状态</span><span>上传时间</span><span>操作</span></div>
          {data.records.map(item => {
            const href = '#knowledge/' + kb + '/' + item.id
            return <div className="kb-file" key={item.id}>
              <a href={href} className="kb-file-name"><FileMark ext={item.fileExtension} />
                <div><strong title={item.name}>{item.name}</strong>
                  <small>{item.fileExtension.toUpperCase()} · {formatSize(item.fileSize)}</small></div></a>
              <span className={'kb-badge ' + (item.enabled ? item.processStatus : '')}>
                {item.enabled ? documentStatus[item.processStatus] : '已停用'}</span>
              <time>{dateTime(item.createTime)}</time>
              <div className="kb-tools"><a className="kb-link" href={href}><Layers />
                {item.processStatus === 'PENDING' ? '切块' : '查看'}</a>{actions(item)}</div>
            </div>
          })}
        </div> : <div className="kb-grid">
          {data.records.map(item => <div className="kb-folder" key={item.id}>
            <div className="kb-folder-top"><span className="kb-mark"><FolderOpen /></span>
              <span className={'kb-badge ' + (item.enabled ? 'READY' : '')}>{item.enabled ? '已启用' : '已停用'}</span>
              {actions(item)}</div>
            <a href={'#knowledge/' + item.id}>
              <strong title={item.name}>{item.name}</strong>
              <p>{item.description || '暂无描述'}</p>
              <div><Layers />{item.chunkSize} 字符 · 重叠 {item.chunkOverlap}<ChevronRight /></div>
            </a>
          </div>)}
        </div>}
        <Pager data={data} go={setPage} busy={loading} />
      </>}
    {dialog && (dialog.action === 'upload' ? <Upload base={basePath} kb={kb} close={close} />
      : dialog.action === 'view' ? <Original path={dialog.path} doc={dialog.item} close={close} />
      : <Manage {...dialog} isDoc={isDoc} close={close} done={id => {
        close()
        if (id) location.hash = 'knowledge/' + id
        else reload()
      }} />)}
  </>
}

export default function Knowledge({ kb, doc, expand, theme, user }) {
  const [base, setBase] = useState(null)
  const [file, setFile] = useState(null)
  const [error, setError] = useState('')
  const [version, setVersion] = useState(0)
  const basePath = root + '/' + kb
  const path = basePath + '/docs/' + doc
  useEffect(() => {
    if (!kb) return
    let stale = false
    setError('')
    Promise.all([knowledge.get(basePath), doc ? knowledge.get(path) : null]).then(([base, file]) => {
      if (!stale) { setBase(base); setFile(file) }
    }).catch(e => { if (!stale) setError(e.message) })
    return () => { stale = true }
  }, [kb, basePath, doc, path, version])

  return <main className="kb">
    <header className="row">{expand}
      <div className="kb-crumbs">
        <a href="#knowledge"><Library />知识库</a>
        {kb && <><ChevronRight /><a href={'#knowledge/' + kb}>{base?.name || '文档'}</a></>}
        {doc && <><ChevronRight /><span>文档切块</span></>}
      </div>
      <div className="tools"><a className="kb-back" href="#" title="返回对话" aria-label="返回对话">
        <ArrowLeft /><span>返回对话</span></a>{theme}</div>
    </header>
    <div className="kb-scroll"><div className="kb-body">
      {error ? <Status retry={() => setVersion(n => n + 1)}>{error}</Status>
        : kb && !base ? <Status>正在加载…</Status>
        : doc ? <ChunkEditor path={path} base={base} doc={file} user={user} />
        : <Listing base={base} kb={kb} />}
    </div></div>
  </main>
}
