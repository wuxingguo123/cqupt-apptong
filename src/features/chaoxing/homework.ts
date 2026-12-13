import { parse, type Element, type Node } from 'parse5'
import { chinaTimeOffset, dayMs, schoolTimestamp } from '../school-calendar'
import { homeworkListUrl, homeworkUrl, queryValue } from './endpoints'
import {
  courseActivities, courseKey, currentChaoxingTerm, id, inTerm, loadChaoxingCourses, overlapsTerm, readInBatches,
  type ChaoxingCourse, type ChaoxingResult, type ChaoxingTerm,
} from './records'
import { ChaoxingLoginRequired, type ChaoxingGet } from './transport'

type Dates = { start?: number; deadline?: number }
type HomeworkRow = { workId: string; courseKey: string; url: string; title: string; course: string; status: string; remaining: string; dates: Dates }

export interface ChaoxingHomework {
  key: string
  title: string
  course: string
  status: string
  deadline?: number
  estimated?: boolean
  url: string
}

function attr(node: Element, name: string) {
  return node.attrs.find(item => item.name === name)?.value ?? ''
}

function elements(node: Node, accept: (element: Element) => boolean): Element[] {
  const found: Element[] = []
  function visit(item: Node) {
    if ('tagName' in item && accept(item)) found.push(item)
    if ('childNodes' in item) item.childNodes.forEach(visit)
  }
  visit(node)
  return found
}

function hasClass(node: Element, name: string) {
  return attr(node, 'class').split(/\s+/).includes(name)
}

function content(node?: Node): string {
  if (!node) return ''
  if ('value' in node) return node.value
  if ('tagName' in node && ['script', 'style'].includes(node.tagName)) return ''
  return 'childNodes' in node ? node.childNodes.map(content).join(' ') : ''
}

function label(node?: Node) {
  return content(node).replace(/\s+/g, ' ').trim()
}

const pendingStatus = /^(?:已?(?:逾期|过期)[，,:：]?)?(?:[未待](?:提交|上交|交|完成|作答|答题|开始)|待(?:补交|重交|重做|重新提交)|补交|重做|已退回|退回重做)$/

function readHomeworkPage(html: string) {
  const page = parse(html)
  const lists = elements(page, node => node.tagName === 'ul' && hasClass(node, 'nav'))
  const rows: HomeworkRow[] = []
  let skipped = 0
  for (const list of lists) {
    for (const item of list.childNodes) {
      if (!('tagName' in item) || item.tagName !== 'li') continue
      const option = elements(item, node => attr(node, 'role') === 'option')[0]
      if (!option) continue
      const [statusNode, course] = elements(option, node => node.tagName === 'span')
      const status = label(statusNode)
      if (!pendingStatus.test(status.replace(/\s/g, ''))) continue

      const raw = attr(item, 'data')
      const workId = id(queryValue(raw, 'taskrefId')) || id(queryValue(raw, 'workId'))
      const courseId = id(queryValue(raw, 'courseId'))
      const classId = id(queryValue(raw, 'clazzId')) || id(queryValue(raw, 'classId'))
      const title = label(elements(option, node => node.tagName === 'p')[0])
      if (!workId || !courseId || !classId || !title) {
        skipped++
        continue
      }
      rows.push({
        workId, courseKey: courseKey(courseId, classId), title, course: label(course), status,
        remaining: label(elements(option, node => hasClass(node, 'fr'))[0]),
        url: homeworkUrl(raw),
        dates: {
          start: schoolTimestamp(attr(item, 'data-publishtime') || attr(item, 'data-starttime')),
          deadline: schoolTimestamp(attr(item, 'data-endtime')),
        },
      })
    }
  }
  if (!lists.length && !/暂无.{0,8}(?:作业|数据)|没有.{0,8}作业/.test(label(page))) {
    if (/(?:用户登录|请重新登录)/.test(label(elements(page, node => node.tagName === 'title')[0]))) {
      throw new ChaoxingLoginRequired()
    }
    throw new Error('学习通暂时无法返回作业列表。')
  }
  return { rows: [...new Map(rows.map(row => [`${row.courseKey}:${row.workId}`, row])).values()], skipped }
}

const dateText = String.raw`((?:\d{4}[-/年])?\d{1,2}[-/月]\d{1,2}日?(?:\s+\d{1,2}:\d{2}(?::\d{2})?)?)`
const answerRange = new RegExp(`(?:作答时间|开放时间)\\s*[:：]?\\s*${dateText}\\s*(?:至|到|[~～—])\\s*${dateText}`)
const releaseDate = new RegExp(`(?:发布时间|开始时间|开放时间)\\s*[:：]?\\s*${dateText}`)
const dueDate = new RegExp(`(?:截止时间|结束时间)\\s*[:：]?\\s*${dateText}`)

function partialDateMatches(date: string, start: number, end: number) {
  const firstYear = new Date(start + chinaTimeOffset).getUTCFullYear()
  const lastYear = new Date(end - 1 + chinaTimeOffset).getUTCFullYear()
  const matches: number[] = []
  for (let year = firstYear; year <= lastYear; year++) {
    const timestamp = schoolTimestamp(`${year}-${date}`)
    if (timestamp !== undefined && timestamp >= start && timestamp < end) matches.push(timestamp)
  }
  return matches
}

function normalizeDate(value: string) {
  return value.replace(/[年月]/g, '-').replace('日', '')
}

function detailDate(value: string | undefined, start?: number, end?: number) {
  if (!value) return
  const date = normalizeDate(value)
  const absolute = schoolTimestamp(date)
  if (absolute !== undefined) return absolute
  if (start === undefined || end === undefined || end <= start || end - start > 366 * dayMs) return
  const matches = partialDateMatches(date, start, end)
  if (matches.length === 1) return matches[0]
}

function detailDates(
  html: string, term: ChaoxingTerm, now: number, course?: ChaoxingCourse, knownStart?: number,
): Dates & { hasStart: boolean; outsideTerm: boolean } {
  const value = label(parse(html))
  const range = answerRange.exec(value)
  const startText = releaseDate.exec(value)?.[1] ?? range?.[1]
  const courseEnd = course?.end ?? Infinity
  // The aggregate list contains assignments already issued to the student.
  const start = knownStart ?? detailDate(startText, course?.start, Math.min(courseEnd, now + 1))
  const latestDeadline = start === undefined ? courseEnd : Math.min(courseEnd, start + 366 * dayMs)
  const partialStart = startText ? normalizeDate(startText) : ''
  // A month and day can rule out a term even if they cannot identify a unique year.
  const outsideTerm = start === undefined && schoolTimestamp(`2000-${partialStart}`) !== undefined
    && partialDateMatches(partialStart, term.start, term.end).length === 0
  return {
    start,
    deadline: detailDate(dueDate.exec(value)?.[1] ?? range?.[2], start ?? course?.start, latestDeadline),
    hasStart: !!startText,
    outsideTerm,
  }
}

function remainingDeadline(value: string, now: number) {
  if (!/^剩[余餘]/.test(value)) return
  const days = Number(/(\d+)\s*天/.exec(value)?.[1] ?? 0)
  const hours = Number(/(\d+)\s*(?:小[时時]|[时時])/.exec(value)?.[1] ?? 0)
  const minutes = Number(/(\d+)\s*分/.exec(value)?.[1] ?? 0)
  const length = (days * 24 * 60 + hours * 60 + minutes) * 60_000
  if (length > 0 && length < 366 * dayMs) return now + length
}

function courseStartedThisTerm(course: ChaoxingCourse | undefined, term: ChaoxingTerm, now: number) {
  return !!course?.start && inTerm(term, course.start) && course.start <= now
}

async function homeworkActivityDates(get: ChaoxingGet, course: ChaoxingCourse) {
  const dates = new Map<string, Dates>()
  for (const activity of await courseActivities(get, course)) {
    if (String(activity.activeType) !== '47') continue
    const workId = id(activity.workId) || id(activity.otherId)
    if (workId) dates.set(workId, { start: schoolTimestamp(activity.startTime), deadline: schoolTimestamp(activity.endTime) })
  }
  return dates
}

export async function loadChaoxingHomework(get: ChaoxingGet, active: () => boolean): Promise<ChaoxingResult<ChaoxingHomework>> {
  const term = await currentChaoxingTerm()
  const result: ChaoxingResult<ChaoxingHomework> = { term: term.name, items: [], incomplete: false, undated: 0 }
  if (!active()) return result
  const [courses, response] = await Promise.all([loadChaoxingCourses(get), get(homeworkListUrl)])
  const now = Date.now()
  const { rows, skipped } = readHomeworkPage(response.text)
  result.undated = skipped
  const byCourse = new Map<string, HomeworkRow[]>()
  for (const row of rows) {
    const course = courses.get(row.courseKey)
    if (course && !overlapsTerm(term, course)) continue
    const entries = byCourse.get(row.courseKey) ?? []
    entries.push(row)
    byCourse.set(row.courseKey, entries)
  }
  const incomplete = await readInBatches([...byCourse], active, async ([key, entries]) => {
    const course = courses.get(key)
    const confirmedCourse = courseStartedThisTerm(course, term, now)
    let activityDates: Map<string, Dates> | undefined
    if (course && !confirmedCourse && entries.some(row => !row.dates.start)) {
      try {
        activityDates = await homeworkActivityDates(get, course)
      } catch (cause) {
        if (cause instanceof ChaoxingLoginRequired) throw cause
      }
    }
    for (const row of entries) {
      if (!active()) return
      const dates = activityDates?.get(row.workId)
      let start = row.dates.start ?? dates?.start
      let deadline = row.dates.deadline ?? dates?.deadline
      if (start !== undefined && !inTerm(term, start)) continue
      let ambiguousStart = false
      if (row.url && (start === undefined || deadline === undefined)) {
        try {
          const detail = detailDates((await get(row.url, response.url)).text, term, now, course, start)
          if (detail.outsideTerm) continue
          start ??= detail.start
          deadline ??= detail.deadline
          ambiguousStart = detail.hasStart && start === undefined
        } catch (cause) {
          if (cause instanceof ChaoxingLoginRequired) throw cause
          result.incomplete = true
        }
      }
      if (start !== undefined && !inTerm(term, start)) continue
      if (start === undefined && (!confirmedCourse || ambiguousStart)) {
        result.undated++
        continue
      }
      if (deadline !== undefined && (deadline < (start ?? term.start))) deadline = undefined
      const estimated = deadline === undefined ? remainingDeadline(row.remaining, now) : undefined
      result.items.push({
        key: `${key}:${row.workId}`, url: row.url, title: row.title, course: course?.name ?? row.course,
        status: row.status, deadline: deadline ?? estimated, estimated: estimated !== undefined,
      })
    }
  })
  result.incomplete ||= incomplete
  result.items.sort((a, b) => (a.deadline ?? Infinity) - (b.deadline ?? Infinity) || a.key.localeCompare(b.key))
  return result
}
