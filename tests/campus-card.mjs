import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { cardOrigin, createCardClient, parseLedger, SessionExpired } from '../src/features/campus-card/api.ts'
import { readStatement } from '../src/features/campus-card/statement.ts'

const origin = 'https://card.example.org'
const ok = data => ({ status: 200, text: JSON.stringify({ ok: true, data }) })
const login = ok({ sid: 'fake-session', user: { userno: '1234567' } })

async function connect(send) {
  const client = createCardClient(origin, (url, sid, body) => {
    if (url === origin + '/api/auth/login') {
      assert.equal(sid, '')
      assert.deepEqual(body, { userno: '1234567', password: 'test-only' })
      return login
    }
    assert.equal(sid, 'fake-session')
    return send(url.slice(origin.length), body)
  })
  assert.equal(await client.login('1234567', 'test-only'), '尾号 4567')
  return client
}

test('无配置或地址不可信时不提交账号，也不接受 HTTP 重定向', async () => {
  assert.equal(cardOrigin(origin + '/'), origin)
  for (const address of [undefined, 'http://card.example.org', origin + '?next=a', origin + '/api', origin + '@other.test']) {
    assert.equal(cardOrigin(address), '')
    const client = createCardClient(address, () => assert.fail())
    await assert.rejects(client.login('123', 'test-only'), /未配置/)
  }
  const client = await connect(() => ({ status: 307, text: '' }))
  await assert.rejects(client.balance(), /重定向/)
})

test('余额区分零、缺失和业务失败，退出即清除本地会话', async () => {
  let item = { accountAmount0: '0.00' }
  let status = 0
  const client = await connect(path => path === '/api/auth/logout' ? ok({ done: true }) : ok({ status, item }))
  assert.equal((await client.balance()).value, 0)
  item = {}
  await assert.rejects(client.balance())
  item = { accountAmount0: '20' }
  status = 1
  await assert.rejects(client.balance())
  await client.logout()
  await assert.rejects(client.balance(), SessionExpired)
})

test('分页支持两种页码字段，拒绝重复页和异常金额', async () => {
  const rows = [{ title: '午餐', amount: -8.5, time: '12:00' }]
  const client = await connect(path => {
    assert.equal(path, '/api/canteen?page=2&size=20')
    return ok({ page: 2, pageCount: 3, rows })
  })
  assert.equal((await client.ledger('canteen', 2)).more, true)
  assert.equal(parseLedger({ current: 1, pages: 1, rows }, 1).more, false)
  assert.throws(() => parseLedger({ page: 1, pageCount: 1, rows }, 2))
  assert.throws(() => parseLedger({ page: 1, pageCount: 1, rows: [{ amount: null }] }, 1))
})

test('认证失效不自动重试', async () => {
  let calls = 0
  const client = await connect(() => {
    calls++
    return { status: 401, text: '' }
  })
  await assert.rejects(client.orders(), SessionExpired)
  assert.equal(calls, 1)
})

test('水控只提交一次，超时和未确认不算成功', async () => {
  const calls = []
  const client = await connect((path, body) => {
    calls.push([path, body])
    if (path.endsWith('/orders')) return ok({ status: 0, item: { data: [{ ORDERSN: 'order-3' }] } })
    if (path.endsWith('/open')) return ok({ confirmed: false, ordersn: 'order-3' })
    throw new Error('timeout')
  })
  await assert.rejects(client.start('abc'))
  await assert.rejects(client.start('000123'))
  assert.deepEqual(await client.orders(), ['order-3'])
  await assert.rejects(client.settle('order-3'), /timeout/)
  assert.deepEqual(calls, [
    ['/api/water/open', { deviceno: '000123' }],
    ['/api/water/orders', undefined],
    ['/api/water/settle', { ordersn: 'order-3' }],
  ])
})

test('账单按时间倒序，零余额保留，缺少余额不推算，异常行整批拒绝', () => {
  const rows = readStatement('时间,项目,金额,余额\n2026-09-01,食堂,-8.50,0\n2026-09-02 09:00\t充值\t+50')
  assert.equal(rows[0].title, '充值')
  assert.equal(rows[0].balance, undefined)
  assert.equal(rows[1].balance, 0)
  assert.throws(() => readStatement('2026-02-30,水控,-3.30'))
  assert.throws(() => readStatement('2026-02-01,水控,-3.30\n2026-02-01,消费,NaN'), /第 2 条/)
})

test('首页嵌入面板，一卡通不打开其他页面或支付应用', () => {
  const source = path => readFileSync(new URL('../src/' + path, import.meta.url), 'utf8')
  const home = source('pages/index/index.vue')
  assert.match(home, /<CampusCardPanel /)
  assert.doesNotMatch(home, /url="\/pages\/campus-card/)
  for (const path of ['pages/campus-card/CampusCardPanel.vue', 'pages/campus-card/index.vue',
    'features/campus-card/api.ts', 'features/campus-card/transport.ts']) {
    assert.doesNotMatch(source(path), /<navigator|web-view|openURL|launchApplication|location\.href|navigateTo|redirectTo|requestPayment|recharge\/online/)
  }
})
