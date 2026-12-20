import { useEffect, useRef, useState } from 'react'
import { ChevronLeft, ChevronRight, CloudUpload, FileSpreadsheet, FileText, LoaderCircle, Presentation } from 'lucide-react'
import { Dialog } from './Sidebar'
import { extensions, formatSize, isTable, knowledge } from './knowledge.js'

export function Pager({ data, go, busy }) {
  const pages = Math.ceil(data.total / data.pageSize)
  if (pages <= 1) return null
  return <div className="kb-pager">
    <span>共 {data.total} 条</span>
    <button className="icon" aria-label="上一页" disabled={busy || data.pageNum <= 1}
      onClick={() => go(data.pageNum - 1)}><ChevronLeft /></button>
    {data.pageNum} / {pages}
    <button className="icon" aria-label="下一页" disabled={busy || data.pageNum >= pages}
      onClick={() => go(data.pageNum + 1)}><ChevronRight /></button>
  </div>
}

export function FileMark({ ext }) {
  const Icon = isTable(ext) ? FileSpreadsheet : ['ppt', 'pptx'].includes(ext) ? Presentation : FileText
  return <span className={'kb-mark ' + (isTable(ext) ? 'sheet' : ext)}><Icon /></span>
}

export function Status({ children, retry }) {
  return <div className="kb-status" role={retry ? 'alert' : 'status'}>
    {!retry && <LoaderCircle className="spin" />}{children}
    {retry && <button className="kb-btn" onClick={retry}>重新加载</button>}
  </div>
}

export function Lengths({ options, update, disabled }) {
  return <div className="kb-lengths">
    <label>切块长度（字符）<input type="number" min="1" max="100000" required disabled={disabled}
      value={options.chunkSize} onChange={e => update({ chunkSize: e.target.value })} /></label>
    <label>重叠长度（字符）<input type="number" min="0" max={Number(options.chunkSize) - 1}
      required disabled={disabled} value={options.chunkOverlap}
      onChange={e => update({ chunkOverlap: e.target.value })} /></label>
  </div>
}

// 只在组件存活期间保留本地预览 URL，纯文本由 React 转义显示。
export function Original({ path, doc, close }) {
  const [file, setFile] = useState(null)
  const [error, setError] = useState('')
  useEffect(() => {
    let stale = false
    let url
    knowledge.file(path, 'preview').then(async blob => {
      if (stale) return
      if (doc.fileExtension === 'pdf') {
        url = URL.createObjectURL(blob)
        setFile({ url })
      } else {
        const text = await blob.text()
        if (!stale) setFile({ text })
      }
    }).catch(e => { if (!stale) setError(e.message) })
    return () => {
      stale = true
      if (url) URL.revokeObjectURL(url)
    }
  }, [path, doc.fileExtension])
  return <Dialog title="原文件预览" close={close}>
    <div className="kb-original"><p>{doc.originalFilename}</p>
      {error ? <p role="alert">{error}</p> : !file ? <Status>正在读取原件…</Status>
        : file.url ? <iframe title="PDF 预览" src={file.url} /> : <pre>{file.text}</pre>}
    </div>
  </Dialog>
}

export async function download(path, doc) {
  const file = await knowledge.file(path, 'download')
  const link = document.createElement('a')
  link.href = URL.createObjectURL(file)
  link.download = doc.originalFilename
  link.click()
  setTimeout(() => URL.revokeObjectURL(link.href), 30000)
}

export function Upload({ base, kb, close }) {
  const [selected, setSelected] = useState(null)
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const [drag, setDrag] = useState(false)
  const picker = useRef(null)

  function choose(files) {
    setSelected(null)
    const file = files[0]
    if (files.length !== 1) return setError('每次请选择一个文件')
    if (!file.size || file.size > 50 * 1024 * 1024) return setError('文件不能为空或超过 50 MB')
    if (!extensions.some(ext => file.name.toLowerCase().endsWith('.' + ext))) return setError('暂不支持该文件类型')
    setSelected(file)
    setError('')
  }

  async function submit() {
    setBusy(true)
    setError('')
    try {
      const doc = await knowledge.upload(base, selected)
      if (location.hash === '#knowledge/' + kb) location.hash += '/' + doc.id
    } catch (e) {
      setError(e.message)
      setBusy(false)
    }
  }

  return <Dialog title="上传文档" close={() => !busy && close()}>
    <input hidden type="file" ref={picker} accept={extensions.map(ext => '.' + ext).join(',')}
      onChange={e => { if (e.target.files.length) choose(e.target.files); e.target.value = '' }} />
    <button className={'kb-drop' + (drag ? ' dragging' : '')} disabled={busy} onClick={() => picker.current.click()}
      onDragOver={e => { e.preventDefault(); setDrag(true) }} onDragLeave={() => setDrag(false)}
      onDrop={e => { e.preventDefault(); setDrag(false); if (!busy) choose(e.dataTransfer.files) }}>
      <CloudUpload /><strong>{selected ? selected.name : '点击选择或拖入文档'}</strong>
      <span>{selected ? formatSize(selected.size) + ' · 点击更换' : '单个文件最大 50 MB'}</span>
    </button>
    <p>支持 TXT、Markdown、PDF、Word、PPT、Excel 和 CSV。上传后可调整切块参数并预览。</p>
    {error && <p role="alert">{error}</p>}
    <footer><button disabled={busy} onClick={close}>取消</button>
      <button className="primary" disabled={!selected || busy} onClick={submit}>
        {busy ? <><LoaderCircle className="spin" />上传中</> : '上传并配置切块'}</button></footer>
  </Dialog>
}

export function Manage({ action, item, path, isDoc, close, done }) {
  const [form, setForm] = useState({ name: '', description: '', chunkSize: 800, chunkOverlap: 100, ...item })
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const target = isDoc ? '文档' : '知识库'
  const title = { new: '新建知识库', edit: isDoc ? '重命名文档' : '编辑知识库',
    delete: '删除' + target, toggle: (item?.enabled ? '停用' : '启用') + target }[action]
  const update = patch => setForm(prev => ({ ...prev, ...patch }))

  async function submit(e) {
    e.preventDefault()
    if (busy) return
    setBusy(true)
    setError('')
    try {
      let id
      if (action === 'delete') await knowledge.remove(path)
      else if (action === 'toggle') await knowledge.enable(path, !item.enabled)
      else {
        const data = { name: form.name.trim() }
        if (!isDoc) Object.assign(data, { description: form.description?.trim(), chunkSize: Number(form.chunkSize),
          chunkOverlap: Number(form.chunkOverlap), embeddingModelId: form.embeddingModelId,
          embeddingDimension: form.embeddingDimension })
        if (action === 'new') id = await knowledge.create(data)
        else await knowledge.update(path, data)
      }
      done(id)
    } catch (err) {
      setError(err.message)
      setBusy(false)
    }
  }

  return <Dialog title={title} close={() => !busy && close()}>
    <form className="kb-form" onSubmit={submit}>
      {action === 'delete' ? <p>确定删除「{item.name}」及其{isDoc ? '切块' : '全部文档和切块'}吗？删除后无法在页面恢复。</p>
        : action === 'toggle' ? <p>确定{item.enabled ? '停用' : '启用'}「{item.name}」吗？停用后暂停文件读取和切块。</p>
        : <>
          <label>{target}名称<input required autoFocus maxLength={255} placeholder={'输入' + target + '名称'}
            value={form.name} onChange={e => update({ name: e.target.value })} /></label>
          {!isDoc && <>
            <label>描述（可选）<textarea rows={3} maxLength={16000} placeholder="简要说明知识库的内容"
              value={form.description ?? ''} onChange={e => update({ description: e.target.value })} /></label>
            <Lengths options={form} update={update} />
          </>}
        </>}
      {error && <p role="alert">{error}</p>}
      <footer><button type="button" disabled={busy} onClick={close}>取消</button>
        <button className="primary" disabled={busy || !form.name.trim()}>
          {busy && <LoaderCircle className="spin" />}{action === 'edit' ? '保存' : title}</button></footer>
    </form>
  </Dialog>
}
