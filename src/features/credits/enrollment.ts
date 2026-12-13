import { parse } from 'parse5'
import { clean, collect, hasClass, plainText, rowCells, tableRows, textParts } from '../academic-html'
import { isFailingScore, type Course, type Module } from './plan'

type Selection = { code: string; name: string; credits: number | undefined }

export function currentTerm(html: string) {
  const match = /(20\d{2})\s*[-—]\s*20\d{2}\s*学年\s*第?\s*([123])\s*学期/.exec(html)
  return match ? match[1] + match[2] : ''
}

export function parseEnrollment(html: string, expected: string) {
  const doc = parse(html)
  const term = currentTerm(plainText(doc))
  if (!term || (expected && term !== expected)) throw new Error('当前课表与成绩页学期不一致。')
  // The list supplies selection status, while the grid carries credits. A lab
  // can repeat its theory course code with zero credits on a separate row.
  const amounts = new Map<string, number>()
  for (const block of collect(doc, e => hasClass(e, 'kbTd'))) {
    const parts = textParts(block).map(clean)
    const code = parts.join(' ').match(/(?:^|\s)([A-Za-z]\w{5,})\s*[-－]/)?.[1]
    const amount = parts.join(' ').match(/(\d*\.?\d+)\s*学分/)?.[1]
    if (code && amount) amounts.set(code, Math.max(amounts.get(code) ?? 0, Number(amount)))
  }
  for (const table of collect(doc, e => e.tagName === 'table')) {
    const rows = tableRows(table).map(row => rowCells(row).map(cell => clean(plainText(cell))))
    const header = rows[0] ?? []
    const course = header.findIndex(value => /课程号.*课程名/.test(value))
    const status = header.indexOf('选课状态')
    if (course < 0 || status < 0) continue
    const selected = new Map<string, Selection>()
    for (const row of rows.slice(1)) {
      if (row.length <= status || /退选|撤销|取消|停开|未选中|落选|待审|不通过|候补|作废/.test(row[status])) continue
      const match = /^([A-Za-z]\w{5,})\s*[-－]\s*(.+)$/.exec(row[course])
      if (!match) throw new Error('无法确认选课记录的课程号。')
      const [, code, name] = match
      selected.set(code, { code, name, credits: amounts.get(code) })
    }
    return { term, selected: [...selected.values()] }
  }
  throw new Error('教务课表中未找到选课记录。')
}

// Only final totals in the current term are relevant. A low exam component
// alone does not mean the student failed the course.
export function finalFailures(html: string, term: string) {
  const failed = new Set<string>()
  for (const table of collect(parse(html), e => e.tagName === 'table')) {
    const [header = [], ...rows] = tableRows(table).map(row => rowCells(row).map(cell => clean(plainText(cell))))
    const semester = header.indexOf('学年学期')
    const code = header.indexOf('课程编号')
    const total = header.indexOf('总成绩')
    const combined = header.indexOf('带随课实验合并成绩')
    if (semester < 0 || code < 0 || total < 0) continue
    for (const row of rows) {
      if (row[semester] !== term || !row[code]) continue
      const mark = row[combined] && !/^[-—]+$/.test(row[combined]) ? row[combined] : row[total]
      if (mark && isFailingScore(mark)) failed.add(row[code])
    }
  }
  return failed
}

function dueThisYear(course: Course, year: number, note: string) {
  const offered = course.offered?.trim() ?? ''
  if (/每年|每学年/.test(offered)) {
    const summary = /([四五])年测试汇总/.exec(note)
    return !summary || year === (summary[1] === '四' ? 4 : 5)
  }
  // A multi-term course awards its credits at the end of the sequence.
  const periods = offered.toUpperCase().match(/S?\d+/g)
  if (!periods?.length) return false
  const last = periods[periods.length - 1]
  return last.startsWith('S') ? Number(last.slice(1)) === year : Math.ceil(Number(last) / 2) === year
}

export function yearRequirements(module: Module, year: number, missing: number) {
  const required = module.courses.filter(c => c.kind === 'required' && !c.earned
    && !!missing && dueThisYear(c, year, module.note))
  const amount = required.reduce((sum, c) => sum + c.credits, 0)
  return { required, gap: Math.min(missing, amount) }
}
