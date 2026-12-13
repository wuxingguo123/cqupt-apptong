import { credentialRevision, readCredential } from '../credentials'
// #ifdef APP-PLUS
import { openLibraryWithStandardAndroid, requestLibraryWithStandardAndroid, standardLearningAvailable } from '../xuezaicqupt/standard-android'
// #endif

export type LibraryId = number | string
export interface Venue {
  id: LibraryId
  name: string
  open_time?: string
  close_time?: string
  opening_hours?: string
  floor_maps?: { floor: number | string; image: string }[]
}
export interface Region {
  id: LibraryId
  name: string
  floor?: number | string
  background_image?: string
  layout_width?: number
  layout_height?: number
}
export interface Seat {
  id: LibraryId
  seat_number: string
  status: number
  device_type: string
  type?: number
  is_available?: boolean
  position_x?: number
  position_y?: number
  width?: number
  height?: number
  rotation?: number
}
export interface SeatLocation {
  seat_id: LibraryId
  venue_id: LibraryId
  region_id: LibraryId
  seat_number?: string
  venue_name?: string
  region_name?: string
}
export interface Favorite extends SeatLocation {
  id: LibraryId
  seatId?: LibraryId
  venueId?: LibraryId
  regionId?: LibraryId
  seatNumber?: string
  venueName?: string
  regionName?: string
}
export interface Reservation {
  id: LibraryId
  status: number
  reservation_type?: number
  cycle_id?: LibraryId
  cycle_start_date?: string
  cycle_end_date?: string
  today_checked_in?: boolean
  check_in_time?: string
  check_out_time?: string
  reserve_date?: string
  reservation_date?: string
  date?: string
  start_time?: string
  end_time?: string
  startTime?: string
  endTime?: string
  venue_name?: string
  region_name?: string
  seat_number?: string
  venue?: { name?: string }
  region?: { name?: string }
  seat?: { seat_number?: string }
  temporary_leave?: { status?: number; expected_return_time?: string; expectedReturnTime?: string }
}
export interface CycleDay {
  reserve_date: string
  status: number
  check_in_time?: string
  check_out_time?: string
  study_minutes?: number
}
export interface Cycle {
  id: LibraryId
  status: number
  seat_id: LibraryId
  seat_number?: string
  venue_name?: string
  region_name?: string
  start_date: string
  end_date: string
  daily_start_time: string
  daily_end_time: string
}
export interface CycleOptions {
  min_days: number
  max_days: number
  daily_start: string
  daily_end: string
  weekly_hours?: number
  assess_cutoff?: string
  semester_end?: string
}

type Method = 'GET' | 'POST' | 'DELETE'
type Query = Record<string, string | number | boolean>
type Session = { revision: number; token: Promise<string> }
let session: Session | undefined
let writeInFlight = false

class LibrarySessionExpired extends Error {}
class LibraryWriteUnconfirmed extends Error {
  constructor() { super('未收到学校的操作结果。请先刷新记录确认状态，再决定是否重试。') }
}

export function libraryModuleAvailable() {
  // #ifdef APP-PLUS
  return typeof plus !== 'undefined' && plus.os.name === 'Android' && standardLearningAvailable()
  // #endif
  return false
}

export function resetLibrarySession() {
  session = undefined
}

function queryString(params: Query) {
  return Object.entries(params).map(([key, value]) => encodeURIComponent(key) + '=' + encodeURIComponent(value)).join('&')
}

function pathId(id: LibraryId) {
  const value = String(id)
  if (!/^[a-zA-Z0-9_-]+$/.test(value)) throw new Error('学校返回的编号格式异常。')
  return value
}

async function send<T>(path: string, method: Method, token?: string, data?: object): Promise<T> {
  // #ifdef APP-PLUS
  const mutation = method !== 'GET' && Boolean(token)
  const response = await requestLibraryWithStandardAndroid(path, method, token, data).catch(error => {
    if (mutation) throw new LibraryWriteUnconfirmed()
    throw error
  })
  const { status, text } = response
  if (status === 401) throw new LibrarySessionExpired()
  if (status >= 500 && mutation) throw new LibraryWriteUnconfirmed()
  if (status === 204 && method === 'DELETE') return undefined as T
  let reply: { code?: number; message?: string; data?: T } | undefined
  try { reply = JSON.parse(text) ?? undefined } catch { /* Non-JSON upstream response. */ }
  if (reply?.code === 401) throw new LibrarySessionExpired()
  if (mutation && (!reply || (reply.code ?? 0) >= 500)) throw new LibraryWriteUnconfirmed()
  if (status < 200 || status >= 300 || (reply?.code !== 200 && reply?.code !== 201)) {
    throw new Error(typeof reply?.message === 'string' && reply.message
      ? reply.message : `图书馆预约服务暂时无法处理请求（HTTP ${status}）。`)
  }
  return reply.data as T
  // #endif
  throw new Error('请在 Android App 或学校预约系统使用此功能。')
}

async function signIn(revision: number) {
  // #ifdef APP-PLUS
  if (!libraryModuleAvailable()) throw new Error('图书馆预约网络组件暂不可用。')
  const credential = readCredential('school')
  if (!credential?.account || !credential.secret) throw new Error('请在个人页保存校园账号和密码。')
  const code = await openLibraryWithStandardAndroid(credential.account, credential.secret)
  if (credentialRevision('school') !== revision) throw new LibrarySessionExpired()
  const data = await send<{ token?: string }>('/auth/cas/exchange', 'POST', undefined, { code })
  if (!data?.token || !/^[a-zA-Z0-9._~+/=-]{1,4096}$/.test(data.token)) {
    throw new Error('图书馆服务未返回有效的登录会话。')
  }
  return data.token
  // #endif
  throw new Error('请在 Android App 或学校预约系统使用此功能。')
}

function getSession(retry = false) {
  const revision = credentialRevision('school')
  if (session?.revision === revision && !retry) return session
  const next: Session = {
    revision,
    token: signIn(revision).catch(error => {
      if (session === next) resetLibrarySession()
      if (error instanceof LibrarySessionExpired) throw new Error('图书馆登录已失效，请重新登录。')
      throw error
    }),
  }
  session = next
  return next
}

async function authenticated<T>(owner: Session, path: string, method: Method, data?: object) {
  const token = await owner.token
  if (owner.revision !== credentialRevision('school')) throw new LibrarySessionExpired()
  const result = await send<T>(path, method, token, data)
  if (owner.revision !== credentialRevision('school')) throw new LibrarySessionExpired()
  return result
}

async function read<T>(path: string, params?: Query, retry = false) {
  const url = params ? `${path}?${queryString(params)}` : path
  const owner = getSession(retry)
  try {
    return await authenticated<T>(owner, url, 'GET')
  } catch (error) {
    if (!(error instanceof LibrarySessionExpired) || owner.revision !== credentialRevision('school')) throw error
    if (session === owner) resetLibrarySession()
    try {
      return await authenticated<T>(getSession(), url, 'GET')
    } catch (retryError) {
      if (retryError instanceof LibrarySessionExpired) throw new Error('图书馆登录已失效，请重新登录。')
      throw retryError
    }
  }
}

async function list<T>(path: string, params?: Query) {
  const result = await read<T[]>(path, params)
  if (result == null) return []
  if (!Array.isArray(result)) throw new Error('学校返回的列表格式异常。')
  return result
}

async function write(path: string, method: 'POST' | 'DELETE' = 'POST', data?: object) {
  if (writeInFlight) throw new Error('上一项操作仍在提交，请稍候。')
  writeInFlight = true
  const owner = getSession()
  try {
    await authenticated(owner, path, method, data)
  } catch (error) {
    if (!(error instanceof LibrarySessionExpired)) throw error
    if (session === owner) resetLibrarySession()
    throw new Error('登录已失效，请重新登录后确认并提交。')
  } finally {
    writeInFlight = false
  }
}

export const library = {
  profile: (retry = false) => read<{ is_kaoyan?: boolean }>('/user/profile', undefined, retry),
  rules: () => read<{ advance_days?: number; max_duration_minutes?: number }>('/system-config/public-rules'),
  venues: () => list<Venue>('/venues'),
  regions: (venue: LibraryId) => list<Region>(`/venues/${pathId(venue)}/regions`),
  async seats(region: LibraryId, params?: { date: string; start_time: string; end_time: string } | { for_cycle: true }) {
    const result = await read<{ seats?: Seat[] }>(`/seats/region/${pathId(region)}`, params)
    if (!Array.isArray(result?.seats)) throw new Error('学校返回的座位列表格式异常。')
    return result.seats
  },
  search: (keyword: string) => list<SeatLocation>('/seats/search', { keyword, limit: 20 }),
  favorites: () => list<Favorite>('/favorites'),
  favorite: (seat: LibraryId) => read<{ id: LibraryId } | null>('/favorites/check', { seatId: seat }),
  addFavorite: (seat: LibraryId, venue: LibraryId) => write('/favorites', 'POST', { seat_id: seat, venue_id: venue }),
  removeFavorite: (id: LibraryId) => write(`/favorites/${pathId(id)}`, 'DELETE'),
  current: () => read<Reservation | null>('/reservations/current'),
  history: () => list<Reservation>('/reservations/history'),
  reserve: (data: { seat_id: LibraryId; reserve_date: string; start_time: string; end_time: string }) =>
    write('/reservations', 'POST', data),
  cancel: (id: LibraryId) => write(`/reservations/${pathId(id)}/cancel`),
  leave: (id: LibraryId) => write(`/reservations/${pathId(id)}/temporary-leave`),
  cycleDays: (id: LibraryId) => list<CycleDay>(`/reservations/cycle/${pathId(id)}/daily`),
  cycleOptions: () => read<CycleOptions>('/kaoyan/cycles/options'),
  cycles: () => list<Cycle>('/kaoyan/cycles/my'),
  createCycle: (data: {
    seat_id: LibraryId; start_date: string; end_date: string; daily_start_time: string; daily_end_time: string
  }) => write('/kaoyan/cycles', 'POST', data),
  renewCycle: (id: LibraryId) => write(`/kaoyan/cycles/${pathId(id)}/renew`),
  cancelCycle: (id: LibraryId) => write(`/kaoyan/cycles/${pathId(id)}/cancel`),
}
