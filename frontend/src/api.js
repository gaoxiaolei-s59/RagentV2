import { EventSourceParserStream } from 'eventsource-parser/stream'

const base = '/rag/v3'
const conversations = base + '/conversations'
const path = id => conversations + '/' + encodeURIComponent(id)
const storageKey = 'ragent.s-token'
let token = globalThis.sessionStorage?.getItem(storageKey)
const sessionEvents = new EventTarget()

export const hasSession = () => Boolean(token)

export function onSessionExpired(listener) {
  sessionEvents.addEventListener('expired', listener)
  return () => sessionEvents.removeEventListener('expired', listener)
}

function clearSession() {
  token = null
  globalThis.sessionStorage?.removeItem(storageKey)
}

async function request(url, options = {}) {
  const headers = new Headers(options.headers)
  const sentToken = url === '/auth/login' ? null : token
  if (sentToken) headers.set('s-token', sentToken)
  let response
  try {
    response = await fetch(url, { ...options, headers, credentials: 'omit', cache: 'no-store' })
  } catch (error) {
    if (error.name === 'AbortError' || error.name === 'TimeoutError') throw error
    throw new Error('无法连接后端，请检查服务是否已启动')
  }
  // 旧请求的迟到响应不能注销刚登录的新账号。
  if (response.status === 401 && sentToken && sentToken === token) {
    clearSession()
    sessionEvents.dispatchEvent(new Event('expired'))
  }
  return response
}

async function readResult(response) {
  const result = await response.json().catch(() => null)
  if (!response.ok || String(result?.code) !== '0') {
    throw new Error(result?.message || '请求失败，请检查后端连接')
  }
  return result.data
}

function json(url, options) {
  return request(url, { signal: AbortSignal.timeout(15000), ...options }).then(readResult)
}

export async function login(userName, password) {
  const data = await json('/auth/login', {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ userName, password }),
  })
  if (!data?.token) throw new Error('登录响应缺少凭证')
  globalThis.sessionStorage?.setItem(storageKey, data.token)
  token = data.token
}

export const currentUser = () => json('/api/user')

const profile = base + '/memory/profile'
export const getProfile = () => json(profile)
export const editProfile = (key, value) => json(profile + '/' + encodeURIComponent(key), {
  method: 'PUT', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ value }),
})
export const deleteProfile = key => json(profile + '/' + encodeURIComponent(key), { method: 'DELETE' })

export async function logout() {
  const previous = token
  try {
    await json('/auth/logout', { method: 'POST' })
  } finally {
    if (previous === token) clearSession()
  }
}

export const listSessions = page => json(conversations + '?pageNum=' + page + '&pageSize=100')
export const history = (id, page, signal) => json(path(id) + '/messages?pageNum=' + page + '&pageSize=20', {
  signal: AbortSignal.any([signal, AbortSignal.timeout(15000)]),
})
export const remove = id => json(path(id), { method: 'DELETE' })
export const rename = (id, title) => json(path(id), {
  method: 'PUT', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ title }),
})
export const stop = taskId => json(base + '/chat/stop?' + new URLSearchParams({ taskId }), { method: 'POST' })

// 使用 fetch 读取 SSE，避免 EventSource 断线重连时重复提交同一问题。
export async function streamChat({ question, conversationId, deepThinking = false }, onEvent, signal) {
  const params = new URLSearchParams({ question, deepThinking })
  if (conversationId) params.set('conversationId', conversationId)
  const res = await request(base + '/chat?' + params, { signal, headers: { Accept: 'text/event-stream' } })
  if (!res.ok || !res.headers.get('content-type')?.includes('text/event-stream')) {
    await readResult(res)
    throw new Error('未收到流式响应')
  }
  const reader = res.body.pipeThrough(new TextDecoderStream())
    .pipeThrough(new EventSourceParserStream()).getReader()
  try {
    while (true) {
      const { done, value } = await reader.read()
      if (done) throw new Error('回答中断，请重新打开会话查看结果')
      const data = JSON.parse(value.data)
      if (value.event === 'error') throw new Error(data.message || '生成失败')
      onEvent(value.event, data)
      if (value.event === 'done' || value.event === 'cancelled') return
    }
  } finally {
    await reader.cancel().catch(() => {})
  }
}
