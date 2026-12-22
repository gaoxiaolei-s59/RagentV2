import test from 'node:test'
import assert from 'node:assert/strict'
import * as api from '../src/api.js'

const doc = '/knowledge-base/2134545126478290946/docs/2134545127199711233'
const preview = '2134545127199711999'

test('上传、预览、确认和查询沿用 s-token，雪花 ID 在请求体中保持字符串', async t => {
  const send = t.mock.method(globalThis, 'fetch', async () => Response.json({ code: '0', data: { token: 'demo' } }))
  await api.login('alice', 'sample')
  const { knowledge } = await import('../src/knowledge.js')
  const options = { strategy: 'AUTO', chunkSize: 800, chunkOverlap: 100, cleanText: true }
  await knowledge.upload(doc.split('/docs')[0], new File(['abc'], 'demo.md'))
  await knowledge.preview(doc, options)
  await knowledge.pages(doc + '/chunks/preview/' + preview, 2)
  await knowledge.confirm(doc, preview)
  await knowledge.task(doc, preview)
  await knowledge.retry(doc, preview)
  await knowledge.pages(doc + '/chunks', 3)
  const calls = send.mock.calls.slice(1).map(call => call.arguments)
  for (const [url, options] of calls) {
    assert.equal(options.headers.get('s-token'), 'demo')
    assert.equal(url.includes('demo'), false)
  }
  assert.equal(calls[0][0], '/knowledge-base/2134545126478290946/docs/upload')
  assert.equal(calls[0][1].body.get('file').name, 'demo.md')
  assert.equal(calls[0][1].headers.has('content-type'), false)
  assert.equal(calls[1][0], doc + '/chunks/preview')
  assert.deepEqual(JSON.parse(calls[1][1].body), options)
  assert.equal(calls[2][0], doc + '/chunks/preview/' + preview + '?pageNum=2&pageSize=10')
  assert.equal(calls[3][0], doc + '/chunks/confirm')
  assert.deepEqual(JSON.parse(calls[3][1].body), { previewId: preview })
  assert.equal(calls[4][0], doc + '/chunks/tasks/' + preview)
  assert.equal(calls[5][0], doc + '/chunks/tasks/' + preview + '/retry')
  assert.equal(calls[5][1].method, 'POST')
  assert.equal(calls[6][0], doc + '/chunks?pageNum=3&pageSize=10')
  await api.logout()
})

test('文件接口遇到业务错误不能下载 JSON', async t => {
  const { knowledge } = await import('../src/knowledge.js')
  t.mock.method(globalThis, 'fetch', async () => Response.json({ code: 'A000001', message: '文档已禁用' }))
  await assert.rejects(knowledge.file(doc, 'download'), /文档已禁用/)
})

test('非表格隐藏 TABLE，过期或与当前参数不一致的快照不能确认', async () => {
  const { isTable, canConfirm } = await import('../src/knowledge.js')
  assert.equal(isTable('md'), false)
  assert.equal(isTable('xlsx'), true)
  const options = { strategy: 'AUTO', chunkSize: 20, chunkOverlap: 0, cleanText: false }
  const snapshot = { ...options, previewId: preview, expiresAt: '2099-01-01T00:00:00Z' }
  assert.ok(canConfirm(snapshot, options))
  for (const change of [{ strategy: 'FIXED_SIZE' }, { chunkOverlap: 1 }, { cleanText: true }, { chunkSize: 21 }]) {
    assert.equal(canConfirm(snapshot, { ...options, ...change }), false)
  }
  assert.equal(canConfirm({ ...snapshot, expiresAt: '2000-01-01T00:00:00Z' }, options), false)
})

test('切分和入库期间持续轮询，预览、成功与两类失败均停止', async () => {
  const { isChunkRunning, chunkStage } = await import('../src/knowledge.js')
  for (const status of ['QUEUED','SPLITTING','PENDING','PROCESSING']) assert.equal(isChunkRunning(status), true)
  for (const status of ['PREVIEW','READY','FAILED','SPLIT_FAILED']) assert.equal(isChunkRunning(status), false)
  assert.match(chunkStage({status:'PROCESSING', embedded:12, total:42}), /向量化.*12.*42/)
  assert.match(chunkStage({status:'PROCESSING', embedded:42, total:42}), /入库/)
})
