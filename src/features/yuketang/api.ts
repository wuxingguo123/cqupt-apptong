import { request, type RequestOptions } from '../request'

export { request, RequestError } from '../request'

export const domains = [
  { host: 'pro.yuketang.cn', label: '荷塘雨课堂' },
  { host: 'www.yuketang.cn', label: '雨课堂主站' },
  { host: 'changjiang.yuketang.cn', label: '长江雨课堂' },
  { host: 'huanghe.yuketang.cn', label: '黄河雨课堂' },
] as const

export type Domain = typeof domains[number]['host']
export type Id = string | number
export type Session = { id: Id; name: string; domain: Domain; cookie: string }

export function headerValues(headers: Record<string, string | string[]> | undefined, name: string) {
  const match = Object.entries(headers ?? {}).find(([key]) => key.toLowerCase() === name.toLowerCase())
  return match ? [match[1]].flat() : []
}

export function sessionHeaders(session: Session) {
  return { Cookie: `sessionid=${session.cookie}`, Referer: `https://${session.domain}/`, 'xt-agent': 'web' }
}

export type ClassroomResponse<T> = { code: number; msg?: string; data?: T }

export function classroomRequest<T>(session: Session, path: string, options: RequestOptions = {}) {
  return request<ClassroomResponse<T>>(`https://${session.domain}${path}`, {
    ...options,
    header: { ...sessionHeaders(session), ...options.header },
  })
}

export function parseFrame<T>(data: string | ArrayBuffer): T | undefined {
  if (typeof data !== 'string') return
  try {
    const frame = JSON.parse(data)
    if (frame && typeof frame === 'object' && !Array.isArray(frame)) return frame
  } catch {
    // The server may send frames unrelated to classroom events.
  }
}

export function startLogin(domain: Domain, callbacks: {
  qr: (path: string) => void
  success: (session: Session) => void
  error: (message: string) => void
}) {
  let closed = false
  let exchanging = false
  let refresh: ReturnType<typeof setInterval> | undefined
  let deadline: ReturnType<typeof setTimeout> | undefined
  let qrSequence = 0

  const socket = uni.connectSocket({
    url: `wss://${domain}/wsapp/`,
    fail: () => Promise.resolve().then(() => fail('无法连接雨课堂，请重试。')),
  })

  function close() {
    if (closed) return
    closed = true
    clearInterval(refresh)
    clearTimeout(deadline)
    socket.close({})
  }

  function fail(message: string) {
    if (closed) return
    close()
    callbacks.error(message)
  }

  function requestQr() {
    socket.send({
      data: JSON.stringify({ op: 'requestlogin', role: 'web', version: 1.4, type: 'qrcode', from: 'web' }),
      fail: () => fail('二维码请求失败，请刷新。'),
    })
  }

  socket.onOpen(() => {
    if (closed) return
    requestQr()
    refresh = setInterval(requestQr, 55_000)
  })
  deadline = setTimeout(() => fail('加载二维码超时，请刷新。'), 15_000)

  socket.onMessage(async ({ data }) => {
    if (closed || exchanging) return
    const frame = parseFrame<{ op: string; ticket?: string; UserID?: Id; Auth?: string }>(data)
    if (frame?.op === 'requestlogin' && typeof frame.ticket === 'string' &&
      /^https:\/\/mp\.weixin\.qq\.com\//i.test(frame.ticket)) {
      const sequence = ++qrSequence
      uni.downloadFile({
        url: frame.ticket,
        timeout: 10_000,
        success: ({ statusCode, tempFilePath }) => {
          if (closed || exchanging || qrSequence !== sequence) return
          if (statusCode !== 200 || !tempFilePath) return fail('二维码下载失败，请刷新。')
          clearTimeout(deadline)
          callbacks.qr(tempFilePath)
        },
        fail: () => {
          if (!exchanging && qrSequence === sequence) fail('二维码下载失败，请刷新。')
        },
      })
    }
    if (frame?.op !== 'loginsuccess') return
    if (!frame.UserID || !frame.Auth) return fail('登录凭据不完整，请重新扫码。')
    exchanging = true
    clearInterval(refresh)
    clearTimeout(deadline)
    try {
      const response = await request(`https://${domain}/pc/web_login`, {
        method: 'POST',
        data: { UserID: frame.UserID, Auth: frame.Auth },
      })
      if (closed) return
      const cookies = [...headerValues(response.header, 'Set-Cookie'), ...(response.cookies ?? [])]
      const cookie = cookies.join(',').match(/(?:^|[,;]\s*)sessionid=([^;,\s]+)/i)?.[1]
      if (!cookie) return fail('雨课堂未返回登录凭据，请重新扫码。')
      const session: Session = { id: frame.UserID, name: '雨课堂账号', domain, cookie }
      const { data: profile } = await classroomRequest<{ id?: Id; name?: string }>(session, '/api/v3/user/basic-info')
      if (closed) return
      if (profile?.code !== 0 || !profile.data?.id) return fail('无法读取账号，请重新扫码。')
      close()
      callbacks.success({ ...session, id: profile.data.id, name: profile.data.name || session.name })
    } catch {
      fail('登录确认失败，请检查网络并重新扫码。')
    }
  })

  function socketEnded() {
    if (!exchanging) fail('登录连接已断开，请刷新二维码。')
  }
  socket.onError(socketEnded)
  socket.onClose(socketEnded)
  return close
}
