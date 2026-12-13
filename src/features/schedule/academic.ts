import { parse } from 'parse5'
import { attr, clean, collect, hasClass, plainText, rowCells, tableRows, textParts } from '../academic-html'
import { dayMs, displaySchoolTime, schoolTimestamp } from '../school-calendar'

export interface ScheduleEntry {
  id: string
  title: string
  date: string
  start: string
  end: string
  place: string
  periods?: string
  seat?: string
}

export function schoolDate(timestamp = Date.now()) {
  return displaySchoolTime(timestamp).slice(0, 10)
}

export function mondayOf(date: string) {
  const timestamp = schoolTimestamp(date)!
  const weekday = new Date(date).getUTCDay()
  return schoolDate(timestamp - (weekday + 6) % 7 * dayMs)
}

export function offsetDate(date: string, days: number) {
  return schoolDate(schoolTimestamp(date)! + days * dayMs)
}

export function validClock(time: string) {
  return /^(?:[01]\d|2[0-3]):[0-5]\d$/.test(time)
}

export function ordered<T extends ScheduleEntry>(entries: T[]) {
  const unique = new Map(entries.map(entry => [entry.id, entry]))
  return [...unique.values()].sort((a, b) => a.date.localeCompare(b.date) || a.start.localeCompare(b.start))
}

export function examEndTime(exam: ScheduleEntry) {
  return schoolTimestamp(exam.date + ' ' + exam.end)
}

export function unfinishedExams(entries: ScheduleEntry[], now = Date.now()) {
  return entries.filter(exam => (examEndTime(exam) ?? -Infinity) > now)
}

function weekDate(monday: string, week: number, weekday: number) {
  return offsetDate(monday, (week - 1) * 7 + weekday - 1)
}

function courseWeeks(mask: string, text: string) {
  if (/^[01]{4,40}$/.test(mask.trim())) {
    return [...mask.trim()].flatMap((on, index) => on === '1' ? [index + 1] : [])
  }
  const weeks = new Set<number>()
  for (const [, first, last, parity] of text.matchAll(/(\d{1,2})\s*(?:[-－—~～至]\s*(\d{1,2}))?\s*周\s*(?:[（(]?\s*([单双])\s*周)?/g)) {
    for (let week = Number(first); week <= Number(last ?? first) && week <= 40; week++) {
      if (week >= 1 && (parity !== '单' || week % 2 === 1) && (parity !== '双' || week % 2 === 0)) weeks.add(week)
    }
  }
  if (!weeks.size) throw new Error('教务课表有课程缺少可识别的周次。')
  return [...weeks]
}

function courseTitle(value: string) {
  return value.replace(/^[A-Za-z0-9_.]{5,}\s*[-－]\s*/, '').trim()
}

export const schoolPeriods = [
  ['08:00', '08:45'], ['08:55', '09:40'], ['10:15', '11:00'], ['11:10', '11:55'],
  ['14:00', '14:45'], ['14:55', '15:40'], ['16:15', '17:00'], ['17:10', '17:55'],
  ['19:00', '19:45'], ['19:55', '20:40'], ['20:50', '21:35'], ['21:45', '22:30'],
]

export function parseCourses(html: string, monday: string) {
  const doc = parse(html)
  const section = collect(doc, node => attr(node, 'id') === 'kbStuTabs-table')[0]
  if (!section) {
    const empty = /^(?:暂无(?:课程|课表)|没有(?:查询到|查到)(?:课表|选课记录))[。！!]?$/
    if (textParts(doc).some(part => empty.test(clean(part)))) return []
    throw new Error('教务在线返回的课表格式无法识别。')
  }
  const printable = collect(section, node => hasClass(node, 'printTable'))[0] ?? section
  const table = collect(printable, node => node.tagName === 'table')[0]
  if (!table) throw new Error('教务在线返回的课表格式无法识别。')
  const entries: ScheduleEntry[] = []
  let rowPeriod = 0
  let recognized = false
  for (const row of tableRows(table)) {
    const [label, ...days] = rowCells(row)
    const rowLabel = label ? clean(plainText(label)) : ''
    if (days.length !== 7 || /间歇|课间|午休/.test(rowLabel)) continue
    if (/^(?:星期|周)[一二三四五六日天]/.test(clean(plainText(days[0])))) {
      recognized = true
      continue
    }
    rowPeriod++
    const slot = /(\d{1,2})\s*(?:[-－—~～至、,，]\s*(\d{1,2}))?\s*节/.exec(rowLabel)
    const first = slot ? Number(slot[1]) : rowPeriod * 2 - 1
    days.forEach((cell, index) => {
      for (const course of collect(cell, node => hasClass(node, 'kbTd'))) {
        recognized = true
        const parts = textParts(course).map(clean).filter(Boolean)
        const raw = parts.join(' ')
        const namePattern = /(?:^|\s)[A-Za-z0-9_.]{5,}\s*[-－]\s*(.+?)(?=\s+(?:地点\s*[：:]|教室\s*[：:]|第?\d[\d\s,，\-－—~～至]*周)|$)/
        const placePattern = /(?:地点|教室)\s*[：:]\s*(.+?)(?=\s+(?:第?\d[\d\s,，\-－—~～至]*周)|$)/
        const name = parts.find(part => namePattern.test(part))?.match(namePattern)?.[1] ?? raw.match(namePattern)?.[1]
        const title = name?.trim()
        const place = (parts.find(part => placePattern.test(part))?.match(placePattern)?.[1] ?? raw.match(placePattern)?.[1] ?? '').trim()
        const continuous = /(?:连续\s*(\d{1,2})\s*节|(\d{1,2})\s*节\s*连上)/.exec(raw)
        const last = continuous ? first + Number(continuous[1] ?? continuous[2]) - 1
          : slot ? Number(slot[2] ?? slot[1]) : first + 1
        if (!title || !schoolPeriods[first - 1] || !schoolPeriods[last - 1] || first > last) {
          throw new Error('教务课表有课程缺少可识别的名称或节次。')
        }
        const label = first === last ? `第${first}节` : `第${first}–${last}节`
        for (const week of courseWeeks(attr(course, 'zc'), raw)) {
          const date = weekDate(monday, week, index + 1)
          const id = JSON.stringify([date, first, last, title, place])
          entries.push({ id, title, date, start: schoolPeriods[first - 1][0], end: schoolPeriods[last - 1][1], place, periods: label })
        }
      }
    })
  }
  if (!recognized) throw new Error('教务在线返回的课表格式无法识别。')
  return ordered(entries)
}

function explicitDate(value: string) {
  const match = /(\d{4})[-/.年](\d{1,2})[-/.月](\d{1,2})/.exec(value)
  if (!match) return ''
  const date = schoolTimestamp(match.slice(1).join('-'))
  return date === undefined ? '' : schoolDate(date)
}

function weekdayNumber(value: string) {
  const day = value.trim().replace(/^(?:星期|周)/, '')
  if (/^[1-7]$/.test(day)) return Number(day)
  if (/^[日天]$/.test(day)) return 7
  return /^[一二三四五六]$/.test(day) ? '一二三四五六'.indexOf(day) + 1 : 0
}

const noExams = /^(?:本学期)?(?:暂无|暂未发布|尚未发布|没有|未查询到|未查到|无)(?:任何|相关|个人|本学期|学生|您的?)?(?:考试安排|考试信息|考试记录|考试数据)[。！!]?$/
const emptyTableRow = /^(?:暂无(?:相关)?(?:数据|记录)|(?:没有|未)(?:查询到|查到)(?:相关)?(?:数据|记录))[。！!]?$/
const unscheduled = /^(?:[-—]+|暂无|未安排|待安排|未发布|取消|不安排|待定)$/

export function parseExams(html: string, monday: string) {
  const doc = parse(html)
  const printed = collect(doc, node => hasClass(node, 'printTable'))
  for (const table of printed.flatMap(node => collect(node, element => element.tagName === 'table'))) {
    const rows = tableRows(table).map(row => rowCells(row).map(cell => clean(plainText(cell))))
    const header = rows.findIndex(cells => cells.some(value => /课程名|科目/.test(value))
      && cells.some(value => /时间|日期|星期|周次/.test(value)))
    if (header < 0) continue
    const columns = rows[header]
    const get = (row: string[], pattern: RegExp) => row[columns.findIndex(column => pattern.test(column))] ?? ''
    const titleColumn = columns.findIndex(column => /课程名|科目/.test(column))
    const entries: ScheduleEntry[] = []
    for (const row of rows.slice(header + 1)) {
      if (!row.some(Boolean) || row.length === 1 && (noExams.test(row[0]) || emptyTableRow.test(row[0]))) continue
      const title = courseTitle(row[titleColumn] ?? '')
      const clock = get(row, /考试时间|^时间$/)
      const schedule = get(row, /考试日期|^日期$/)
      const weekText = get(row, /周次|考试周|^周$/)
      const weekday = weekdayNumber(get(row, /星期|周几/))
      const week = Number(/\d{1,2}/.exec(weekText)?.[0] ?? 0)
      const date = explicitDate(schedule) || explicitDate(clock) || explicitDate(weekText)
        || (week >= 1 && week <= 40 && weekday ? weekDate(monday, week, weekday) : '')
      const hours = clock || [get(row, /开始时间/), get(row, /结束时间/)].filter(Boolean).join('-')
      if (unscheduled.test(clock) || unscheduled.test(schedule) || unscheduled.test(weekText)
        || (title && !hours && !date)) continue
      const time = /(\d{1,2}:\d{2})\s*[-－—~～至]\s*(\d{1,2}:\d{2})/.exec(hours)
      const start = time?.[1].padStart(5, '0') ?? ''
      const end = time?.[2].padStart(5, '0') ?? ''
      if (!title || !date || !validClock(start) || !validClock(end) || start >= end) {
        throw new Error('教务考试安排有记录缺少可识别的日期或时间。')
      }
      const place = get(row, /考场|教室|地点/)
      const seat = get(row, /座位|座号/)
      const id = JSON.stringify([date, start, end, title, place, seat])
      entries.push({ id, title, date, start, end, place, seat })
    }
    return ordered(entries)
  }
  if (textParts(doc).some(part => noExams.test(clean(part)))) return []
  throw new Error('教务在线返回的考试安排格式无法识别。')
}
