import { request } from './yuketang/api'

export const chinaTimeOffset = 8 * 60 * 60_000
export const dayMs = 24 * 60 * 60_000

export function schoolTimestamp(value: unknown): number | undefined {
  if (typeof value === 'number' || (typeof value === 'string' && /^\d{13}$/.test(value))) {
    const timestamp = Number(value)
    return Number.isSafeInteger(timestamp) && timestamp > 0 && timestamp < 8.64e15 - chinaTimeOffset
      ? timestamp : undefined
  }
  if (typeof value !== 'string') return
  const match = /^(\d{4})[-/](\d{1,2})[-/](\d{1,2})(?:[ T](\d{1,2}):(\d{2})(?::(\d{2})(?:\.\d+)?)?(Z|[+-]\d{2}:\d{2})?)?$/.exec(value.trim())
  if (!match) return
  const [, year, month, day, hour = '00', minute = '00', second = '00', zone = '+08:00'] = match
  const pad = (part: string) => part.padStart(2, '0')
  const date = `${year}-${pad(month)}-${pad(day)}`
  const midnight = new Date(date)
  if (!Number.isFinite(midnight.getTime()) || midnight.toISOString().slice(0, 10) !== date || Number(hour) > 23) return
  const timestamp = Date.parse(`${date}T${pad(hour)}:${minute}:${second}${zone}`)
  if (Number.isFinite(timestamp)) return timestamp
}

export function displaySchoolTime(timestamp: number) {
  return new Date(timestamp + chinaTimeOffset).toISOString().slice(0, 16).replace('T', ' ')
}

type CalendarResponse = {
  code?: number
  current?: string
  xqData?: Record<string, { firstDay?: string; endDay?: string; holidayEnd?: string }>
}

export async function loadCurrentSchoolTerm() {
  try {
    const { data } = await request<CalendarResponse>('https://jwzx.cqupt.edu.cn/xiaoliData.php')
    const term = /^(\d{4})([123])$/.exec(data?.current ?? '')
    const dates = term && data?.xqData?.[term[0]]
    if (data?.code === 0 && term && dates) {
      const [, year, semester] = term
      return {
        code: `${year}0${semester}`,
        name: `${year}-${Number(year) + 1}学年${['第一学期', '第二学期', '夏季学期'][Number(semester) - 1]}`,
        start: schoolTimestamp(dates.firstDay),
        lastDay: schoolTimestamp(dates.holidayEnd ?? dates.endDay),
      }
    }
  } catch {
    // Only the school calendar identifies the current term.
  }
  throw new Error('暂时无法确认重邮当前学期，请刷新重试。')
}
