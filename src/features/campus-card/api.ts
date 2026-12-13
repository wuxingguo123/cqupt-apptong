export type Ledger = 'transactions' | 'canteen' | 'water/history'
export interface Entry {
  title: string
  time: string
  amount: number
  scene?: string
  balance?: number
}
export type Transport = (url: string, sid: string, body?: Record<string, string>) =>
  Promise<{ status: number; text: string }>

export class CardError extends Error {}
export class SessionExpired extends CardError {
  constructor() { super('一卡通登录已过期，请重新登录。') }
}

export function cardOrigin(value: unknown) {
  if (typeof value !== 'string' || !/^https:\/\/(?:[a-z0-9-]+\.)+[a-z]{2,}(?::\d{1,5})?\/?$/i.test(value)) return ''
  return value.replace(/\/$/, '')
}

function invalid(): never {
  throw new CardError('一卡通返回的数据不完整，请刷新核对。')
}

function fields(value: unknown): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value)) invalid()
  return value as Record<string, unknown>
}

function label(value: unknown) {
  return typeof value === 'string' ? value.trim() : ''
}

function amount(value: unknown) {
  if (typeof value !== 'string' && typeof value !== 'number') invalid()
  if (!/^[+-]?\d{1,10}(?:\.\d{1,2})?$/.test(String(value))) invalid()
  return Number(value)
}

function serial(value: unknown) {
  if (typeof value === 'number' && Number.isSafeInteger(value)) value = String(value)
  if (!/^[a-zA-Z0-9_-]{1,80}$/.test(label(value))) invalid()
  return label(value)
}

export function parseLedger(data: unknown, requested: number) {
  const page = fields(data)
  const current = Number(page.page ?? page.current)
  const pages = Number(page.pageCount ?? page.pages)
  if (current !== requested || !Number.isSafeInteger(pages) || pages < 0 || !Array.isArray(page.rows)) invalid()
  const rows: Entry[] = page.rows.map(item => {
    const row = fields(item)
    return {
      title: label(row.title) || '一卡通交易', time: label(row.time),
      scene: label(row.scene), amount: amount(row.amount),
    }
  })
  return { rows, more: current < pages && rows.length > 0 }
}

// Only the configured HTTPS service receives the separately entered card credentials.
export function createCardClient(origin: string, send: Transport) {
  const base = cardOrigin(origin)
  let sid = ''
  async function request(path: string, body?: Record<string, string>) {
    if (!base) throw new CardError('此版本未配置一卡通服务。')
    if (!sid && path !== 'auth/login') throw new SessionExpired()
    const reply = await send(base + '/api/' + path, sid, body)
    const login = path === 'auth/login'
    if (reply.status === 401 && !login) throw new SessionExpired()
    if (reply.status >= 300 && reply.status < 400) throw new CardError('已拦截服务重定向，请检查一卡通服务地址。')
    let payload: unknown
    try { payload = JSON.parse(reply.text) } catch { invalid() }
    const result = fields(payload)
    if (reply.status !== 200 || result.ok !== true) {
      const code = result.error && typeof result.error === 'object' ? fields(result.error).code : ''
      if (!login && (code === 'NEED_LOGIN' || code === 'SESSION_EXPIRED')) throw new SessionExpired()
      throw new CardError(login ? '一卡通登录失败，请核对账号和一卡通密码。' : '一卡通服务未完成请求，请稍后核对。')
    }
    return fields(result.data)
  }

  return {
    async login(account: string, password: string) {
      const userno = account.trim()
      if (!userno || !password) throw new CardError('请输入统一认证码和一卡通密码。')
      const data = await request('auth/login', { userno, password })
      const user = fields(data.user)
      if (String(user.userno) !== userno || !/^[\w.~-]{1,512}$/.test(label(data.sid))) invalid()
      sid = label(data.sid)
      return '尾号 ' + userno.slice(-4)
    },
    async logout() {
      if (!sid) return
      const pending = request('auth/logout', {})
      sid = ''
      await pending
    },
    async balance() {
      const data = await request('balance')
      if (data.status !== 0) invalid()
      const item = fields(data.item)
      return { value: amount(item.accountAmount0), status: label(item.accountStatusStr) }
    },
    async ledger(kind: Ledger, page: number) {
      return parseLedger(await request(kind + '?page=' + page + '&size=20'), page)
    },
    async orders() {
      const data = await request('water/orders')
      if (data.status !== 0) invalid()
      const list = fields(data.item).data
      if (!Array.isArray(list)) invalid()
      return list.map(value => {
        const row = fields(value)
        return serial(row.ordersn ?? row.ORDERSN ?? row.orderno ?? row.id)
      })
    },
    async start(device: string) {
      if (!/^\d{6,20}$/.test(device)) throw new CardError('设备号应为 6 至 20 位数字。')
      const result = await request('water/open', { deviceno: device })
      if (result.confirmed !== true) invalid()
      return serial(result.ordersn)
    },
    async settle(order: string) {
      const result = await request('water/settle', { ordersn: serial(order) })
      if (result.status !== 0) invalid()
    },
  }
}
