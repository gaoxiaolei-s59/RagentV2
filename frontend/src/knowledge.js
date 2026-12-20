import { json, request, readResult } from './api.js'

export const root = '/knowledge-base'
export const extensions = ['txt', 'md', 'pdf', 'doc', 'docx', 'ppt', 'pptx', 'xls', 'xlsx', 'csv']
export const isTable = ext => ['csv', 'xls', 'xlsx'].includes(ext)
export const inline = ext => ['txt', 'md', 'csv', 'pdf'].includes(ext)
export const documentStatus = { PENDING: '待切块', PROCESSING: '入库中', READY: '已入库', FAILED: '入库失败' }

// 保留服务端字符串 ID，避免 JS Number 截断雪花 ID。
const write = (url, method, data, timeout = 15000) => json(url, {
  method, signal: AbortSignal.timeout(timeout),
  headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(data),
})

export const knowledge = {
  pages(url, pageNum, filter = {}, signal) {
    const params = new URLSearchParams({ pageNum, pageSize: 10, ...filter })
    return json(url + '?' + params, signal ? { signal: AbortSignal.any([signal, AbortSignal.timeout(30000)]) } : {})
  },
  get: url => json(url),
  create: data => write(root, 'POST', data),
  update: (url, data) => write(url, 'PUT', data),
  enable: (url, enabled) => write(url + '/enabled', 'PATCH', { enabled }),
  remove: url => json(url, { method: 'DELETE' }),
  upload(base, file) {
    const body = new FormData()
    body.set('file', file)
    return json(base + '/docs/upload', { method: 'POST', body, signal: AbortSignal.timeout(180000) })
  },
  async file(doc, action) {
    const res = await request(doc + '/' + action, { signal: AbortSignal.timeout(180000) })
    const type = res.headers.get('content-type') || ''
    if (!res.ok || type.includes('json')) await readResult(res)
    if (action === 'preview' && !/^(application\/pdf|text\/plain)\b/i.test(type)) {
      throw new Error('无法在线预览此文件，请下载原件')
    }
    return res.blob()
  },
  preview: (doc, options) => write(doc + '/chunks/preview', 'POST', options, 180000),
  confirm: (doc, previewId) => write(doc + '/chunks/confirm', 'POST', { previewId }),
  task: (doc, id) => json(doc + '/chunks/tasks/' + id),
  retry: (doc, id) => json(doc + '/chunks/tasks/' + id + '/retry', { method: 'POST' }),
}

export function canConfirm(snapshot, options) {
  return Boolean(snapshot?.previewId && new Date(snapshot.expiresAt).getTime() > Date.now()
    && ['strategy', 'chunkSize', 'chunkOverlap', 'cleanText'].every(key => snapshot[key] === options[key]))
}

export function formatSize(bytes) {
  if (bytes < 1024) return bytes + ' B'
  if (bytes < 1048576) return (bytes / 1024).toFixed(1) + ' KB'
  return (bytes / 1048576).toFixed(1) + ' MB'
}

export function dateTime(value) {
  return new Date(value).toLocaleString('zh-CN', { month: 'numeric', day: 'numeric', hour: '2-digit', minute: '2-digit' })
}
