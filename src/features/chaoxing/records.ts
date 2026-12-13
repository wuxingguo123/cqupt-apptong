import { dayMs, loadCurrentSchoolTerm, schoolTimestamp } from '../school-calendar'
import { activityOrigin, catalogUrl } from './endpoints'
import { ChaoxingLoginRequired, type ChaoxingGet } from './transport'

type Row = Record<string, unknown>

export interface ChaoxingTerm {
  name: string
  start: number
  end: number
}

export interface ChaoxingCourse {
  id: string
  classId: string
  name: string
  start?: number
  end?: number
}

export interface ChaoxingAbsence {
  key: string
  title: string
  course: string
  time: number
}

export interface ChaoxingResult<T> {
  term: string
  items: T[]
  incomplete: boolean
  undated: number
}

export function text(value: unknown) {
  return typeof value === 'string' ? value.trim() : ''
}

export function id(value: unknown) {
  const input = typeof value === 'number' && Number.isSafeInteger(value) ? String(value) : text(value)
  return /^[1-9]\d*$/.test(input) ? input : ''
}

function row(value: unknown): Row {
  return value && typeof value === 'object' && !Array.isArray(value) ? value as Row : {}
}

async function json(get: ChaoxingGet, url: string) {
  const { text: body } = await get(url)
  let value: Row
  try {
    value = row(JSON.parse(body))
  } catch {
    if (/<title[^>]*>\s*(?:用户登录|超星登录|登录)/i.test(body)) throw new ChaoxingLoginRequired()
    throw new Error('学习通返回的数据格式异常。')
  }
  if (/重新登录|尚未登录|请先登录|未登录|登录失效/.test(`${text(value.msg)} ${text(value.errorMsg)} ${text(value.message)}`)) {
    throw new ChaoxingLoginRequired()
  }
  return value
}

export async function currentChaoxingTerm(): Promise<ChaoxingTerm> {
  const term = await loadCurrentSchoolTerm()
  if (!term.start || !term.lastDay || term.lastDay < term.start || term.lastDay - term.start > 366 * dayMs) {
    throw new Error('重邮校历缺少有效的学期日期，请刷新重试。')
  }
  return { name: term.name, start: term.start, end: term.lastDay + dayMs }
}

export function inTerm(term: ChaoxingTerm, time: number) {
  return time >= term.start && time < term.end
}

export function courseKey(courseId: string, classId: string) {
  return `${courseId}:${classId}`
}

export async function loadChaoxingCourses(get: ChaoxingGet) {
  const data = await json(get, catalogUrl)
  if (!Array.isArray(data.channelList)) throw new Error('学习通暂时无法返回课程列表。')
  const courses = new Map<string, ChaoxingCourse>()
  for (const item of data.channelList) {
    const channel = row(item)
    const content = row(channel.content)
    const entries = row(content.course).data
    if (!Array.isArray(entries) || (channel.cataid != null && String(channel.cataid) !== '100000002')) continue
    const classId = id(content.id) || id(channel.key)
    if (!classId) continue
    for (const entry of entries) {
      const course = row(entry)
      const courseId = id(course.id)
      if (!courseId) continue
      const start = schoolTimestamp(content.beginDate ?? content.begindate)
      // A date-only end date describes the whole final day of the course.
      const endValue = content.endDate ?? content.enddate
      const endTime = schoolTimestamp(endValue)
      const end = endTime && /^\d{4}[-/]\d{1,2}[-/]\d{1,2}$/.test(text(endValue)) ? endTime + dayMs : endTime
      courses.set(courseKey(courseId, classId), {
        id: courseId,
        classId,
        name: text(course.name) || text(content.name) || '未命名课程',
        start,
        end: start && end && end <= start ? undefined : end,
      })
    }
  }
  return courses
}

export function overlapsTerm(term: ChaoxingTerm, course: ChaoxingCourse) {
  return (!course.start || course.start < term.end) && (!course.end || course.end >= term.start)
}

export async function courseActivities(get: ChaoxingGet, course: ChaoxingCourse) {
  const data = await json(get, `${activityOrigin}/v2/apis/active/student/activelist?courseId=${course.id}&classId=${course.classId}&fid=0&showNotStartedActive=0`)
  const activities = row(data.data).activeList
  if (String(data.result) !== '1' || !Array.isArray(activities)) throw new Error('学习通暂时无法返回课程活动。')
  return activities.map(row)
}

export async function readInBatches<T>(
  items: T[], active: () => boolean, work: (item: T) => Promise<void>,
) {
  let interrupted = false
  let incomplete = false
  for (let start = 0; start < items.length && active() && !interrupted; start += 3) {
    const results = await Promise.allSettled(items.slice(start, start + 3).map(work))
    for (const result of results) {
      if (result.status === 'fulfilled') continue
      if (result.reason instanceof ChaoxingLoginRequired) interrupted = true
      else incomplete = true
    }
  }
  if (interrupted) throw new ChaoxingLoginRequired()
  return incomplete
}

export async function loadChaoxingAbsences(get: ChaoxingGet, active: () => boolean): Promise<ChaoxingResult<ChaoxingAbsence>> {
  const term = await currentChaoxingTerm()
  const courses = active() ? [...(await loadChaoxingCourses(get)).values()].filter(course => overlapsTerm(term, course)) : []
  const candidates = new Map<string, ChaoxingAbsence>()
  let undated = 0
  const now = Date.now()
  const missingActivities = await readInBatches(courses, active, async course => {
    for (const item of await courseActivities(get, course)) {
      if (!['2', '54', '74'].includes(String(item.activeType)) || String(item.status) !== '2') continue
      const time = schoolTimestamp(item.startTime)
      const end = schoolTimestamp(item.endTime)
      if (end && end > now) continue
      if (!time) {
        undated++
        continue
      }
      if (!inTerm(term, time) || time > now) continue
      const key = id(item.id)
      if (!key) {
        undated++
        continue
      }
      candidates.set(key, { key, title: text(item.nameOne) || '签到', course: course.name, time })
    }
  })

  const items: ChaoxingAbsence[] = []
  const missingStatuses = await readInBatches([...candidates.values()], active, async candidate => {
    const body = await json(get, `${activityOrigin}/v2/apis/sign/getAttendInfo?activeId=${candidate.key}&moreClassAttendEnc=`)
    const status = String(row(body.data).status)
    if (status === '0') items.push(candidate)
    else if (!/^[1-9]\d*$/.test(status)) throw new Error('学习通未返回个人签到状态。')
  })
  return {
    term: term.name,
    items: items.sort((a, b) => b.time - a.time || a.key.localeCompare(b.key)),
    incomplete: missingActivities || missingStatuses,
    undated,
  }
}
