import test from 'node:test'
import assert from 'node:assert/strict'
import * as api from '../src/api.js'

const { streamChat } = api

test('长期记忆按登录账号读取、修改和删除，字段值只在请求体传输', async t => {
  const path = '/rag/v3/memory/profile'
  const send = t.mock.method(globalThis, 'fetch', async url => {
    const data = url === '/auth/login' ? { token: 'profile-test' } : url === path ? { language: '中文' } : null
    return Response.json({ code: '0', data })
  })
  await api.login('alice', 'sample')
  try {
    assert.deepEqual(await api.getProfile(), { language: '中文' })
    await api.editProfile('language', '英文')
    await api.deleteProfile('language')
    const calls = send.mock.calls.slice(1).map(call => call.arguments)
    assert.deepEqual(calls.map(([url, options]) => [url, options.method || 'GET']), [
      [path, 'GET'], [path + '/language', 'PUT'], [path + '/language', 'DELETE'],
    ])
    assert.deepEqual(JSON.parse(calls[1][1].body), { value: '英文' })
    for (const [, options] of calls) assert.equal(options.headers.get('s-token'), 'profile-test')
  } finally {
    await api.logout()
  }
})

test('登录、读取当前用户、流式问答、停止和退出共用请求头，退出后清除凭证', async t => {
  const responses = [{ token: 'test-token' }, { userName: 'alice' }, null, null]
  const send = t.mock.method(globalThis, 'fetch', async url => {
    if (url.startsWith('/rag/v3/chat?')) {
      return new Response('event:done\ndata:{}\n\n', { headers: { 'Content-Type': 'text/event-stream' } })
    }
    return Response.json({ code: '0', data: responses.shift() })
  })
  await api.login('alice', 'sample')
  assert.equal((await api.currentUser()).userName, 'alice')
  await streamChat({ question: '你好' }, () => {})
  await api.stop('task-1')
  await api.logout()
  const calls = send.mock.calls.map(call => call.arguments)
  assert.equal(calls[0][0], '/auth/login')
  assert.deepEqual(JSON.parse(calls[0][1].body), { userName: 'alice', password: 'sample' })
  assert.equal(new Headers(calls[0][1].headers).has('s-token'), false)
  assert.equal(calls[1][0], '/api/user')
  assert.equal(calls[3][0], '/rag/v3/chat/stop?taskId=task-1')
  assert.equal(calls[4][0], '/auth/logout')
  for (const [url, options] of calls.slice(1)) {
    assert.equal(new Headers(options.headers).get('s-token'), 'test-token')
    assert.ok(!url.includes('test-token'))
  }
  assert.equal(api.hasSession(), false)
})

test('登录过期时识别 SSE 请求返回的 JSON 错误，清除失效令牌', async t => {
  t.mock.method(globalThis, 'fetch', async url => url === '/auth/login'
    ? Response.json({ code: '0', data: { token: 'expired' } })
    : Response.json({ code: 'A000001', message: '未登录或登录已过期' }, { status: 401 }))
  await api.login('alice', 'sample')
  await assert.rejects(streamChat({ question: 'test' }, () => {}), /登录已过期/)
  assert.equal(api.hasSession(), false)
})

function stream(t, frames) {
  // 逐字节切分，覆盖中文字符和事件边界被拆到不同数据块的情况。
  const bytes = new TextEncoder().encode(frames.map(([event, data]) =>
    'event:' + event + '\r\ndata:' + JSON.stringify(data) + '\r\n\r\n').join(''))
  t.mock.method(globalThis, 'fetch', async () => new Response(new ReadableStream({
    start(controller) {
      for (const byte of bytes) controller.enqueue(Uint8Array.of(byte))
      controller.close()
    },
  }), { headers: { 'Content-Type': 'text/event-stream;charset=UTF-8' } }))
}

test('首次提问不传空会话 ID，中文和思考增量按顺序到达', async t => {
  const frames = [
    ['meta', { conversationId: 'c', taskId: 't', traceId: 'trace' }],
    ['thinking', { delta: '思考' }], ['content', { delta: '你好\n' }], ['done', { elapsedMs: 9 }],
  ]
  stream(t, frames)
  const received = []
  await streamChat({ question: '中文 & ?', deepThinking: true }, (...args) => received.push(args))
  assert.deepEqual(received, frames)
  const url = new URL(fetch.mock.calls[0].arguments[0], 'http://localhost')
  assert.deepEqual(Object.fromEntries(url.searchParams), { question: '中文 & ?', deepThinking: 'true' })
})

test('追问携带会话 ID，取消后忽略迟到的正文', async t => {
  stream(t, [['cancelled', { taskId: 't' }], ['content', { delta: 'late' }]])
  const events = []
  await streamChat({ question: '继续', conversationId: 'abc' }, event => events.push(event))
  assert.deepEqual(events, ['cancelled'])
  assert.match(fetch.mock.calls[0].arguments[0], /conversationId=abc/)
})

test('meta 前的错误可以直接展示', async t => {
  stream(t, [['error', { message: '会话不存在' }]])
  await assert.rejects(streamChat({ question: 'a' }, () => {}), /会话不存在/)
})

test('没有终态就断开时，不能把回答当成完成，也不能自动重发', async t => {
  stream(t, [['content', { delta: '半句' }]])
  await assert.rejects(streamChat({ question: 'a' }, () => {}), /中断/)
  assert.equal(fetch.mock.callCount(), 1)
})
