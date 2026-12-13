import { libraryConfirmationCode, libraryLoginUrl, libraryTicketUrl, libraryUrl } from '../library'
import {
  isSportsAttachmentsPath, isSportsReadPath, SportsConnectionUnavailable, sportsAppealAttachmentService, sportsAppealSubmitPath,
  sportsAppealRemovePhotoPath, sportsAppealUploadPath, sportsCallback, sportsLoginUrl, sportsOrigin, sportsRecognitionPhotoOrigin,
  sportsRecognitionPhotoPath, sportsRunAttachmentsPath, sportsSavedPhotoName, sportsSavedPhotoPath, sportsTermId,
  type SportsAppealPayload, type SportsAppealPhoto,
} from '../zhihuitiyu/portal'

const lmsHost = 'lms.tc.cqupt.edu.cn'
const identityHost = 'identity.tc.cqupt.edu.cn'
const casHost = 'ids.cqupt.edu.cn'
const lmsOrigin = 'http://' + lmsHost
const casOrigin = 'https://' + casHost
const casPath = '/authserver/login'
const academicHost = 'jwzx.cqupt.edu.cn'
const academicOrigin = 'https://' + academicHost
const academicPages = {
  courses: '/tysfrz/navication.php?id=stuKb',
  exams: '/tysfrz/navication.php?id=stuKsap',
  grades: '/tysfrz/navication.php?id=stuCj',
  finals: '/student/chengjiQm.php',
  profile: '/student/xj.php',
  comparison: '/student/chengjiPyfaDz.php',
  directory: '/pyfa2024/data/json_getReaderZyList.php',
  catalog: '/pyfa2024/showpyfa.php',
  quality: '/pyfa2024/showSzjy.php',
  arts: '/pyfa2024/showMy.php',
} as const
const academicPagePaths = new Set([
  ...Object.values(academicPages).map(path => path.split('?')[0]),
  '/student/chengjiPm.php', '/student/chengjiPyfaDz2024.php',
  '/student/kebiao.php', '/student/ksap.php',
  '/kebiao/kb_stu.php', '/ksap/showKsap.php',
])
const apiPath = /^\/api\/(profile|my-semesters|my-courses|todos|courses\/[0-9]+\/homework-activities|radar\/rollcalls|course\/[0-9]+\/student\/[0-9]+\/rollcalls|activities\/[0-9]+(?:\/(?:students|groups)\/[0-9]+\/submission_list)?|uptoken)(\?[a-zA-Z0-9_.,=%&-]+)?$/
const writePath = /^\/api\/(?:course\/activities\/[0-9]+\/submissions|uploads(?:\/[0-9]+\/callback)?)$/

export type JavaObject = PlusAndroidInstanceObject
interface SchoolUrl {
  text: string
  uri: JavaObject
  scheme: string
  host: string
  path: string
  query: string
}
interface SchoolResponse {
  url: SchoolUrl
  status: number
  location: string
  text: string
}
export interface LearningReply {
  status: number
  data?: unknown
  message?: string
}

interface NativeWrite {
  method: 'POST' | 'PUT' | 'DELETE'
  body: JavaObject | null
  timeout?: number
  sendCampusSession?: boolean
}

export interface HomeworkFile {
  file: JavaObject
  name: string
  mimeType: string
  size: number
}

let standardClient: JavaObject | undefined
let session: Map<string, JavaObject> | undefined
let sportsSession: { owner: Map<string, JavaObject>; token: string } | undefined
const maxSportsPhotoBytes = 10 * 1024 * 1024

export function invoke(target: string | JavaObject, method: string, ...args: unknown[]) {
  const { android } = plus
  const call = android.invoke.bind(android) as (object: typeof target, name: string, ...parameters: unknown[]) => any
  return call(target, method, ...args)
}

export function create(className: string, ...args: unknown[]): JavaObject {
  const { android } = plus
  const construct = android.newObject.bind(android) as (name: string, ...parameters: unknown[]) => JavaObject
  const object = construct(className, ...args)
  if (!object) throw new Error('Android 网络组件暂不可用。')
  return object
}

export function standardLearningAvailable() {
  try {
    if (standardClient) return true
    const builder = create('okhttp3.OkHttpClient$Builder')
    invoke(builder, 'followRedirects', false)
    invoke(builder, 'followSslRedirects', false)
    invoke(builder, 'retryOnConnectionFailure', false)
    standardClient = invoke(builder, 'build')
    return Boolean(standardClient)
  } catch {
    return false
  }
}

function parseUrl(text: string): SchoolUrl {
  const uri = create('java.net.URI', text)
  const host = invoke(uri, 'getHost')
  const scheme = invoke(uri, 'getScheme')
  const port = Number(invoke(uri, 'getPort'))
  const webOrigin = scheme === 'https' && (port === -1 || port === 443)
    || scheme === 'http' && (port === -1 || port === 80)
  if (!host || !webOrigin || invoke(uri, 'getRawUserInfo') != null || invoke(uri, 'getRawFragment') != null) {
    throw new Error('学校接口返回的地址异常。')
  }
  return { text, uri, scheme, host, path: invoke(uri, 'getRawPath') || '', query: invoke(uri, 'getRawQuery') || '' }
}

function schoolUrl(text: string): SchoolUrl {
  const url = parseUrl(text)
  const { host, scheme } = url
  const campusHost = host === lmsHost || host === identityHost
  if (!campusHost && (host !== casHost || scheme !== 'https')) throw new Error('学校登录跳转地址异常。')
  return url
}

function resolve(url: SchoolUrl, location: string) {
  return schoolUrl(String(invoke(invoke(url.uri, 'resolve', location), 'toString')))
}

function casLogin(url: SchoolUrl) {
  return url.host === casHost && url.path === casPath
}

function redirectLocation(response: SchoolResponse) {
  return response.location && [301, 302, 303, 307, 308].includes(response.status)
    ? response.location : undefined
}

function redirect(response: SchoolResponse) {
  const location = redirectLocation(response)
  return location ? resolve(response.url, location) : undefined
}

function cookieHeader(jar: JavaObject, uri: JavaObject) {
  const cookieMap = invoke(jar, 'get', uri, create('java.util.HashMap'))
  const cookieValues = invoke(cookieMap, 'get', 'Cookie')
  const fields: string[] = []
  for (let index = 0; cookieValues && index < Number(invoke(cookieValues, 'size')); index++) {
    fields.push(String(invoke(cookieValues, 'get', index)))
  }
  return fields.join('; ')
}

async function send(
  cookies: Map<string, JavaObject>, url: SchoolUrl, api = false, write?: string | NativeWrite,
  headers?: Record<string, string>, downloadTo?: JavaObject,
): Promise<SchoolResponse> {
  if (!standardClient) throw new Error('Android 网络组件暂不可用。')
  const jar = cookies.get(url.host) ?? create('java.net.CookieManager')
  cookies.set(url.host, jar)
  const request = create('okhttp3.Request$Builder')
  invoke(request, 'url', url.text)
  invoke(request, 'header', 'Accept', api ? 'application/json' : 'text/html')
  for (const [name, value] of Object.entries(headers ?? {})) invoke(request, 'header', name, value)
  const cookie = cookieHeader(jar, url.uri)
  if (cookie) invoke(request, 'header', 'Cookie', cookie)
  const library = url.text.startsWith(libraryUrl)
  const sports = url.text.startsWith(sportsOrigin + '/')
  const campusUpload = typeof write === 'object' && write.sendCampusSession
  if (api || campusUpload) {
    invoke(request, 'header', 'X-Requested-With', 'XMLHttpRequest')
    const lmsJar = campusUpload ? cookies.get(lmsHost) : undefined
    const sessionCookies = lmsJar ? cookieHeader(lmsJar, schoolUrl(lmsOrigin + '/api/uploads').uri) : cookie
    const token = /(?:^|;\s*)session=([A-Za-z0-9._~+/=-]{1,512})(?:;|$)/.exec(sessionCookies)?.[1]
    if (token) {
      invoke(request, 'header', 'X-SESSION-ID', token)
      invoke(request, 'header', 'SESSION', token)
    }
  }
  if (typeof write === 'string') {
    if (!casLogin(url)) throw new Error('学校登录提交地址异常。')
    const type = invoke('okhttp3.MediaType', 'parse', 'application/x-www-form-urlencoded')
    const body = invoke('okhttp3.RequestBody', 'create', type, write)
    invoke(request, 'header', 'Origin', casOrigin)
    invoke(request, 'header', 'Referer', url.text)
    invoke(request, 'post', body)
  } else if (write) {
    invoke(request, 'method', write.method, write.body)
  }
  const call = invoke(standardClient, 'newCall', invoke(request, 'build'))
  return new Promise((resolve, reject) => {
    const timeout = setTimeout(() => {
      invoke(call, 'cancel')
      reject(sports ? new SportsConnectionUnavailable() : new Error('连接超时，请重试。'))
    }, typeof write === 'object' ? write.timeout ?? 18_000 : 18_000)
    const callbacks = plus.android.implements('okhttp3.Callback', {
      onFailure() {
        clearTimeout(timeout)
        if (sports) {
          reject(new SportsConnectionUnavailable())
          return
        }
        const message = url.host === academicHost ? '无法连接教务在线，请检查网络或校园 VPN。'
          : url.host === casHost ? '无法连接重邮统一身份认证，请检查网络或稍后再试。'
            : library ? '无法连接图书馆预约服务，请检查网络或稍后再试。'
              : '无法连接学在重邮，请检查网络或稍后再试。'
        reject(new Error(message))
      },
      onResponse(_: JavaObject, response: JavaObject) {
        try {
          const status = Number(invoke(response, 'code'))
          const location = invoke(response, 'header', 'Location') || ''
          const setCookies = invoke(invoke(response, 'headers'), 'values', 'Set-Cookie')
          if (Number(invoke(setCookies, 'size'))) {
            const headers = create('java.util.HashMap')
            invoke(headers, 'put', 'Set-Cookie', setCookies)
            invoke(jar, 'put', url.uri, headers)
          }
          let text = ''
          if (status === 200 && downloadTo) {
            saveSportsPhoto(invoke(response, 'body'), downloadTo)
          } else if (status === 200 || (library && url.path.startsWith('/api/') && status !== 204)
            || (typeof write === 'object' && status !== 204 && (status < 300 || status >= 400))) {
            const body = invoke(response, 'peekBody', 2_000_001)
            if (Number(invoke(body, 'contentLength')) > 2_000_000) throw new Error('学校接口返回内容过长。')
            text = String(invoke(body, 'string'))
          }
          resolve({ url, status, location, text })
        } catch (error) {
          reject(error)
        } finally {
          clearTimeout(timeout)
          invoke(response, 'close')
        }
      },
    })
    if (!callbacks) {
      clearTimeout(timeout)
      reject(new Error('Android 网络组件暂不可用。'))
      return
    }
    invoke(call, 'enqueue', callbacks)
  })
}

function saveSportsPhoto(body: JavaObject, file: JavaObject) {
  if (!body || Number(invoke(body, 'contentLength')) > maxSportsPhotoBytes) throw new Error('识别照片无法下载或过大。')
  const input = invoke(body, 'byteStream')
  let output: JavaObject | undefined
  try {
    output = create('java.io.FileOutputStream', file)
    const source = invoke('java.nio.channels.Channels', 'newChannel', input)
    const target = invoke(output, 'getChannel')
    let size = 0
    while (size <= maxSportsPhotoBytes) {
      const bytes = Number(invoke(target, 'transferFrom', source, size, Math.min(65_536, maxSportsPhotoBytes + 1 - size)))
      if (!Number.isFinite(bytes) || bytes < 0) throw new Error('无法读取学校的识别照片。')
      if (bytes === 0) break
      size += bytes
    }
    if (!size || size > maxSportsPhotoBytes) throw new Error('识别照片为空或过大。')
  } finally {
    if (output) invoke(output, 'close')
    invoke(input, 'close')
  }
}

async function follow(cookies: Map<string, JavaObject>, response: SchoolResponse, targetOf = redirect) {
  for (let hop = 0; hop < 8; hop++) {
    const target = targetOf(response)
    if (!target) return response
    response = await send(cookies, target)
  }
  if (!targetOf(response)) return response
  throw new Error('学校登录跳转次数过多，请重试。')
}

function attributes(tag: string) {
  const attributes = new Map<string, string>()
  const pattern = /([\w:-]+)(?:\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'=<>]+)))?/g
  for (const attribute of tag.matchAll(pattern)) {
    const value = attribute[2] ?? attribute[3] ?? attribute[4] ?? ''
    attributes.set(attribute[1].toLowerCase(), value.replace(/&quot;/g, '"').replace(/&#39;/g, "'").replace(/&amp;/g, '&'))
  }
  return attributes
}

function loginForm(page: SchoolResponse) {
  for (const [, tag, content] of page.text.matchAll(/<form\b([^>]*)>([\s\S]*?)<\/form\s*>/gi)) {
    const form = attributes(tag)
    if (form.get('id') !== 'pwdFromId') continue
    const action = resolve(page.url, form.get('action') || casPath)
    if (form.get('method')?.toLowerCase() !== 'post' || !casLogin(action)) break
    const fields = new Map<string, string>()
    let salt = ''
    for (const [, tag] of content.matchAll(/<input\b([^>]*)>/gi)) {
      const field = attributes(tag)
      if (field.get('type')?.toLowerCase() !== 'hidden' || field.has('disabled')) continue
      const value = field.get('value') ?? ''
      const name = field.get('name')
      if (field.get('id') === 'pwdEncryptSalt') salt = value.trim()
      if (name) fields.set(name, value)
    }
    if (fields.get('execution') && salt) return { action: action.query ? action : page.url, fields, salt }
  }
  throw new Error('学校登录参数暂不可用，请重试。')
}

function encryptedPassword(password: string, salt: string) {
  const random = () => String(invoke(invoke('java.util.UUID', 'randomUUID'), 'toString')).replace(/-/g, '')
  const bytes = (value: string) => invoke(create('java.lang.String', value), 'getBytes', 'UTF-8')
  const key = create('javax.crypto.spec.SecretKeySpec', bytes(salt), 'AES')
  const iv = create('javax.crypto.spec.IvParameterSpec', bytes(random().slice(0, 16)))
  const cipher = invoke('javax.crypto.Cipher', 'getInstance', 'AES/CBC/PKCS5Padding')
  invoke(cipher, 'init', 1, key, iv)
  const encrypted = invoke(cipher, 'doFinal', bytes(random() + random() + password))
  const encoded = invoke('android.util.Base64', 'encodeToString', encrypted, 2)
  if (typeof encoded !== 'string' || encoded.length < 108) throw new Error('学校登录加密参数暂不可用，请重试。')
  return encoded
}

async function getApi(cookies: Map<string, JavaObject>, path: string): Promise<LearningReply> {
  if (!apiPath.test(path)) return { status: 400 }
  const url = schoolUrl(lmsOrigin + path)
  let response = await send(cookies, url, true)
  let target = redirect(response)
  if (target?.scheme === 'https' && target.host === lmsHost && target.path === url.path && target.query === url.query) {
    response = await send(cookies, target, true)
    target = redirect(response)
  }
  if (target && (target.host !== lmsHost || /^\/login(?:\/|$)/.test(target.path))) return { status: 401 }
  if (response.status !== 200) return { status: response.status }
  try {
    return { status: 200, data: JSON.parse(response.text) }
  } catch {
    return { status: 502 }
  }
}

async function submitCasLogin(cookies: Map<string, JavaObject>, page: SchoolResponse, username: string, password: string) {
  if (page.status !== 200 || !casLogin(page.url)) throw new Error('学校未返回账号密码登录表单，请重试。')
  const { action, fields, salt } = loginForm(page)
  fields.set('username', username)
  fields.set('password', encryptedPassword(password, salt))
  const form = [...fields].map(([key, value]) => encodeURIComponent(key) + '=' + encodeURIComponent(value)).join('&')
  const submitted = await send(cookies, action, false, form)
  if (submitted.status === 307 || submitted.status === 308) throw new Error('学校认证提交地址已变化，请重试。')
  return submitted
}

function schoolLoginServerError(response: SchoolResponse): LearningReply | undefined {
  if (response.status < 500 || response.status > 599) return
  const service = response.url.host === lmsHost ? '学在重邮' : '重邮统一身份认证'
  return { status: response.status, message: `${service}服务暂时不可用（HTTP ${response.status}），请稍后重试。` }
}

export async function loginWithStandardAndroid(username: string, password: string): Promise<LearningReply> {
  const candidate = new Map<string, JavaObject>()
  let page = await follow(candidate, await send(candidate, schoolUrl(lmsOrigin + '/login')))
  if (casLogin(page.url) && [502, 503, 504].includes(page.status)) {
    page = await follow(candidate, await send(candidate, page.url))
  }
  const pageError = schoolLoginServerError(page)
  if (pageError) return pageError

  const submitted = await submitCasLogin(candidate, page, username, password)
  const result = await follow(candidate, submitted)
  const resultError = schoolLoginServerError(result)
  if (resultError) return resultError
  if (result.url.host === casHost || result.status === 401 || result.status === 403) {
    throw new Error('学校未通过账号密码登录，请检查后重试。')
  }
  if (result.status !== 200 || result.url.host !== lmsHost) throw new Error('学校认证未回到学在重邮，请重试。')
  const profile = await getApi(candidate, '/api/profile')
  if (profile.status >= 500 && profile.status <= 599) {
    return { status: profile.status, message: `学在重邮服务暂时不可用（HTTP ${profile.status}），请稍后重试。` }
  }
  const data = profile.data as { profile?: { id?: unknown }; id?: unknown } | undefined
  if (profile.status !== 200 || !/^\d+$/.test(String(data?.profile?.id ?? data?.id ?? ''))) {
    throw new Error('学校认证后未建立学在重邮会话，请重试。')
  }
  session = candidate
  sportsSession = undefined
  return profile
}

function academicRedirect(response: SchoolResponse) {
  const location = redirectLocation(response)
  if (!location) return
  const target = parseUrl(String(invoke(invoke(response.url.uri, 'resolve', location), 'toString')))
  if (target.scheme === 'https' && casLogin(target)) return target
  if (target.host === academicHost && target.path.startsWith('/rump_frontend/access_forbidden')) {
    throw new Error('教务在线限制校外访问，请连接校园网或校园 VPN 后重试。')
  }
  if (target.host === academicHost && academicPagePaths.has(target.path)) {
    // The official CAS service value uses HTTP. Retrieve its callback over HTTPS.
    return target.scheme === 'https' ? target : parseUrl(academicOrigin + target.path + (target.query ? '?' + target.query : ''))
  }
  const path = /^[A-Za-z0-9/._-]{1,120}$/.test(target.path) ? target.path : ''
  throw new Error(`教务在线返回了无法识别的跳转地址（HTTP ${response.status}，${target.host}${path}）。`)
}

export function academicPageReader(username: string, password: string) {
  if (!standardLearningAvailable()) throw new Error('Android 网络组件暂不可用。')
  const cookies = new Map<string, JavaObject>()
  let submitted = false
  return async (kind: keyof typeof academicPages, planId?: number) => {
    if (kind === 'catalog' && (!planId || !Number.isSafeInteger(planId) || planId < 1)) {
      throw new Error('培养方案编号无效。')
    }
    const url = parseUrl(academicOrigin + academicPages[kind] + (kind === 'catalog' ? '?pId=' + planId : ''))
    let response = await follow(cookies, await send(cookies, url), academicRedirect)
    if (casLogin(response.url) && !submitted) {
      submitted = true
      response = await follow(cookies, await submitCasLogin(cookies, response, username, password), academicRedirect)
    }
    if (response.status === 403 || /您是在校外访问本网站|rump_frontend\/access_forbidden/.test(response.text)) {
      throw new Error('教务在线限制访问，请检查校园网、校园 VPN 或账号权限。')
    }
    if (casLogin(response.url) || response.status === 401) {
      throw new Error('教务在线未通过校园账号认证，请检查个人页的账号和密码。')
    }
    if (response.status !== 200) throw new Error('教务在线暂未返回数据。')
    return response.text
  }
}

export async function getWithStandardAndroid(path: string): Promise<LearningReply> {
  return session ? getApi(session, path) : { status: 401 }
}

export async function openLibraryWithStandardAndroid(username: string, password: string) {
  const cookies = new Map<string, JavaObject>()
  const url = schoolUrl(libraryLoginUrl)
  let login = await send(cookies, url)
  if ([502, 503, 504].includes(login.status)) login = await send(cookies, url)
  if (login.status === 200) login = await submitCasLogin(cookies, login, username, password)
  const failure = schoolLoginServerError(login)
  if (failure) throw new Error(failure.message)
  if ([200, 401, 403].includes(login.status)) {
    throw new Error('学校未通过账号密码登录，请检查校园账号或在学校登录页认证。')
  }
  const ticketUrl = libraryTicketUrl(redirectLocation(login) ?? '')
  if (!ticketUrl) throw new Error('统一身份认证未返回图书馆预约票据。')

  // The registered CAS service uses HTTP. Send the ticket to its HTTPS endpoint.
  const callback = await send(new Map(), parseUrl(ticketUrl))
  const code = libraryConfirmationCode(redirectLocation(callback) ?? '')
  if (!code) throw new Error('学校未完成图书馆认证，请重试或在浏览器中登录。')
  return code
}

export async function requestLibraryWithStandardAndroid(
  path: string, method: 'GET' | 'POST' | 'DELETE', token: string | undefined, payload?: object,
) {
  const url = parseUrl(`${libraryUrl}api${path}`)
  const headers: Record<string, string> = { Accept: 'application/json' }
  if (token) headers.Authorization = `Bearer ${token}`
  let write: NativeWrite | undefined
  if (method === 'POST') {
    const type = invoke('okhttp3.MediaType', 'parse', 'application/json; charset=utf-8')
    const body = invoke('okhttp3.RequestBody', 'create', type, payload ? JSON.stringify(payload) : '')
    write = { method, body }
  } else if (method === 'DELETE') {
    write = { method, body: null }
  }
  const { status, text } = await send(new Map(), url, false, write, headers)
  return { status, text }
}

function responseData(response: SchoolResponse) {
  if (!response.text.trim()) return undefined
  try {
    return JSON.parse(response.text) as Record<string, unknown>
  } catch {
    return undefined
  }
}

function sportsReply(response: SchoolResponse, attachments = false): LearningReply {
  const result = responseData(response)
  const code = String(result?.code ?? '')
  if (response.status === 401 || code === '40401' || code === '40402') return { status: 401 }
  if (attachments && response.status === 200 && (Array.isArray(result) || response.text.trim() === 'null')) {
    return { status: 200, data: result }
  }
  if (response.status !== 200 || code !== '10200') {
    const message = response.status < 500 && typeof result?.msg === 'string' ? result.msg.trim().slice(0, 300) : undefined
    return { status: 502, message }
  }
  return { status: 200, data: result?.data }
}

async function openSportsSession(owner: Map<string, JavaObject>, sportsCookies: Map<string, JavaObject>) {
  const result = await send(owner, schoolUrl(sportsLoginUrl))
  const location = redirectLocation(result)
  if (!location && (result.status === 200 || result.status === 401 || result.status === 403)) return { status: 401 }
  const prefix = `${sportsCallback}?ticket=`
  if (!location?.startsWith(prefix)) return { status: 502 }
  const ticket = decodeURIComponent(location.slice(prefix.length))
  if (!/^[A-Za-z0-9._~-]{1,512}$/.test(ticket)) return { status: 502 }
  if (session !== owner) return { status: 401 }

  const mediaType = invoke('okhttp3.MediaType', 'parse', 'application/json; charset=utf-8')
  const body = invoke('okhttp3.RequestBody', 'create', mediaType, JSON.stringify({ ticket }))
  const exchange = await send(sportsCookies, parseUrl(`${sportsOrigin}/api/oauth/fs/sys/login`), false,
    { method: 'POST', body }, {
      Accept: 'application/json', Origin: sportsOrigin, Referer: sportsCallback,
      'X-FS-ORG': 'cqupt', 'X-FS-TYPE': 'portal-mobile',
    })
  const reply = sportsReply(exchange)
  const token = (reply.data as { access_token?: unknown } | undefined)?.access_token
  if (reply.status !== 200) return { status: reply.status }
  if (typeof token !== 'string' || !/^[A-Za-z0-9._~+/-]{1,4096}={0,2}$/.test(token)) return { status: 502 }
  return { status: 200, token }
}

async function sportsAccess(owner: Map<string, JavaObject>, cookies: Map<string, JavaObject>) {
  if (sportsSession?.owner === owner) return { status: 200, active: sportsSession }
  const auth = await openSportsSession(owner, cookies)
  if (session !== owner) return { status: 401 }
  if (!auth.token) return { status: auth.status }
  const active = { owner, token: auth.token }
  sportsSession = active
  return { status: 200, active }
}

async function requestSportsWithStandardAndroid(path: string, write?: NativeWrite, yearTerm?: string): Promise<LearningReply> {
  const owner = session
  if (!owner) return { status: 401 }
  const sportsCookies = new Map<string, JavaObject>()
  const url = parseUrl(sportsOrigin + path)
  const term = yearTerm ?? /(?:^|&)yearTerm=([0-9-]+)$/.exec(url.query)?.[1]
  for (let attempt = 0; attempt < 2; attempt++) {
    const { active, status } = await sportsAccess(owner, sportsCookies)
    if (!active) return { status }
    if (session !== owner) return { status: 401 }
    const headers: Record<string, string> = {
      Accept: 'application/json', Authorization: `Bearer ${active.token}`, Referer: `${sportsOrigin}/sunlight/`,
      'X-FS-ORG': 'cqupt', 'X-FS-TYPE': 'web-mobile',
    }
    if (term) headers['YEAR-TERM'] = term
    if (write) headers.Origin = sportsOrigin
    let response: SchoolResponse
    try {
      response = await send(sportsCookies, url, false, write, headers)
    } catch (error) {
      if (write) return { status: 0 }
      throw error
    }
    const result = path === sportsAppealUploadPath ? responseData(response) : undefined
    const attachmentName = typeof result?.msg === 'string' ? result.msg : ''
    const removed = path.startsWith(`${sportsAppealRemovePhotoPath}?`) && response.status === 204
    const reply = removed || (response.status === 200 && /^\/?sunlight\/img\/[^?#]+$/.test(attachmentName))
      ? { status: 200 } : sportsReply(response, isSportsAttachmentsPath(path))
    if (session !== owner) return { status: write ? 0 : 401 }
    if (reply.status !== 401) return reply
    if (sportsSession === active) sportsSession = undefined
    if (write) return reply
  }
  return { status: 401 }
}

export function getSportsWithStandardAndroid(path: string): Promise<LearningReply> {
  return isSportsReadPath(path) ? requestSportsWithStandardAndroid(path) : Promise.resolve({ status: 400 })
}

export function postSportsAppealWithStandardAndroid(payload: SportsAppealPayload): Promise<LearningReply> {
  if (!sportsTermId(payload.yearTerm)) return Promise.resolve({ status: 400, message: '无法确认申诉所属学期。' })
  const type = invoke('okhttp3.MediaType', 'parse', 'application/json; charset=utf-8')
  const body = invoke('okhttp3.RequestBody', 'create', type, JSON.stringify(payload))
  if (!body) return Promise.resolve({ status: 400, message: '无法创建申诉请求。' })
  return requestSportsWithStandardAndroid(sportsAppealSubmitPath, { method: 'POST', body }, payload.yearTerm)
}

async function downloadSportsPhotoWithStandardAndroid(origin: string, path: string): Promise<LearningReply> {
  const owner = session
  if (!owner) return { status: 401 }
  const cookies = new Map<string, JavaObject>()
  for (let attempt = 0; attempt < 2; attempt++) {
    const { active, status } = await sportsAccess(owner, cookies)
    if (!active) return { status }
    if (session !== owner) return { status: 401 }
    const cache = invoke(plus.android.runtimeMainActivity(), 'getCacheDir')
    const file = invoke('java.io.File', 'createTempFile', 'cqupt-recognition-', '.jpg', cache)
    let keep = false
    try {
      const address = `${origin}${path}?token=${encodeURIComponent(active.token)}`
      const response = await send(new Map(), parseUrl(address), false, undefined, { Accept: 'image/*' }, file)
      if (session !== owner) return { status: 401 }
      if (response.status === 200) {
        keep = true
        return { status: 200, data: String(invoke(file, 'getAbsolutePath')) }
      }
      if (response.status !== 401) return { status: 502 }
      if (sportsSession === active) sportsSession = undefined
    } finally {
      if (!keep) invoke(file, 'delete')
    }
  }
  return { status: 502 }
}

export function downloadSportsRecognitionPhotoWithStandardAndroid(path: string) {
  return downloadSportsPhotoWithStandardAndroid(sportsRecognitionPhotoOrigin, sportsRecognitionPhotoPath(path))
}

export function downloadSportsSavedPhotoWithStandardAndroid(name: string) {
  return downloadSportsPhotoWithStandardAndroid(sportsOrigin, sportsSavedPhotoPath(name))
}

export function removeSportsAppealPhotoWithStandardAndroid(name: string, term: string) {
  const path = `${sportsAppealRemovePhotoPath}?attachName=${encodeURIComponent(sportsSavedPhotoName(name))}`
  return requestSportsWithStandardAndroid(path, { method: 'DELETE', body: null }, term)
}

function multipartFile(file: HomeworkFile, fields: Record<string, string>) {
  const type = invoke('okhttp3.MediaType', 'parse', file.mimeType)
  const body = invoke('okhttp3.RequestBody', 'create', type, file.file)
  if (!body) throw new Error('无法读取所选附件。')
  const builder = create('okhttp3.MultipartBody$Builder')
  invoke(builder, 'setType', invoke('okhttp3.MediaType', 'parse', 'multipart/form-data'))
  for (const [name, value] of Object.entries(fields)) invoke(builder, 'addFormDataPart', name, value)
  invoke(builder, 'addFormDataPart', 'file', file.name, body)
  return invoke(builder, 'build') as JavaObject
}

export async function uploadSportsAppealPhotoWithStandardAndroid(id: string, term: string, photo: SportsAppealPhoto) {
  sportsRunAttachmentsPath(id)
  const file = create('java.io.File', plus.io.convertLocalFileSystemURL(photo.path))
  const size = Number(invoke(file, 'length'))
  if (!invoke(file, 'isFile') || size <= 0 || size > maxSportsPhotoBytes) {
    return { status: 400, message: '请选择一张小于 10 MB 的有效照片。' }
  }
  const body = multipartFile({ file, size, name: photo.name, mimeType: photo.mimeType }, {
    serviceNo: id, serviceName: sportsAppealAttachmentService, resourceId: 'sunlight',
  })
  return requestSportsWithStandardAndroid(sportsAppealUploadPath, { method: 'POST', body, timeout: 45_000 }, term)
}

export async function postWithStandardAndroid(path: string, data: object): Promise<LearningReply> {
  if (!session) return { status: 401 }
  if (!writePath.test(path)) throw new Error('学校提交地址异常。')
  const type = invoke('okhttp3.MediaType', 'parse', 'application/json; charset=utf-8')
  const body = invoke('okhttp3.RequestBody', 'create', type, JSON.stringify(data))
  if (!body) throw new Error('无法创建学在重邮请求。')
  const response = await send(session, schoolUrl(lmsOrigin + path), true, { method: 'POST', body })
  const target = redirect(response)
  if (target && (target.host !== lmsHost || /^\/login(?:\/|$)/.test(target.path))) return { status: 401 }
  const result = responseData(response)
  return {
    status: response.status,
    data: result,
    message: response.status >= 400 && typeof result?.message === 'string' ? result.message : undefined,
  }
}

export async function uploadWithStandardAndroid(
  location: string, file: HomeworkFile, encoding: 'multipart' | 'raw', fields: Record<string, string> = {},
) {
  if (!session) return { status: 401 }
  const address = String(invoke(invoke(schoolUrl(lmsOrigin + '/').uri, 'resolve', location), 'toString'))
  const url = parseUrl(address)
  const campus = url.host.endsWith('.tc.cqupt.edu.cn')
  const objectStorage = /\.(?:amazonaws\.com(?:\.cn)?|aliyuncs\.com|myqcloud\.com|myhuaweicloud\.com|ksyuncs\.com)$/.test(url.host)
  const signedStorage = url.scheme === 'https'
    && (encoding === 'raw'
      ? objectStorage && /(?:^|&)(X-Amz-Signature|Signature|x-oss-signature|q-signature)=/i.test(url.query)
      : /^[a-z0-9.-]+\.(?:qiniup\.com|qbox\.me|qiniu\.com)$/.test(url.host) && Boolean(fields.token))
  if (!campus && !signedStorage) throw new Error('学校文件服务返回了无法识别的地址。')

  const body = encoding === 'multipart' ? multipartFile(file, fields)
    : invoke('okhttp3.RequestBody', 'create', invoke('okhttp3.MediaType', 'parse', file.mimeType), file.file)
  if (!body) throw new Error('无法读取所选附件。')
  const response = await send(campus ? session : new Map(), url, false, {
    method: encoding === 'raw' ? 'PUT' : 'POST',
    body,
    timeout: 180_000,
    sendCampusSession: campus && encoding === 'multipart',
  })
  return { status: response.status, data: responseData(response) }
}
