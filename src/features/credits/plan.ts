import { parse, type Element } from 'parse5'
import { attr, children, clean, collect, hasClass, plainText, rowCells, tableRows } from '../academic-html'

export type Student = { college: string; major: string; year: number }
export type Quota = { required: number; elective: number }
export type Course = {
  code: string
  name: string
  term: string
  credits: number
  earned: number
  kind: keyof Quota
  source: 'plan' | 'innovation' | 'pool'
  offered?: string
  enrolled?: boolean
  failedTerm?: string
}
export type Module = {
  name: string
  section: string
  note: string
  quota: Quota
  courses: Course[]
}
export type Grade = { code: string; name: string; term: string; credits: number; crossMajor: boolean; enrolled?: boolean }

function label(node: Element) {
  return clean(plainText(node))
}

function compact(value: string) {
  return value.replace(/\s+/g, '').replace(/（/g, '(').replace(/）/g, ')')
}

function credit(value: string) {
  if (!/^(?:\d+\.?\d*|\.\d+)$/.test(value)) throw new Error('教务学分格式无法识别，请核对培养方案。')
  return Number(value)
}

export function parseStudent(html: string): Student {
  const fields = new Map<string, string>()
  for (const row of collect(parse(html), e => e.tagName === 'tr')) {
    const cells = rowCells(row).map(label)
    cells.slice(0, -1).forEach((key, i) => {
      if (cells[i + 1]) fields.set(key.replace(/[：:]$/, ''), cells[i + 1])
    })
  }
  const college = fields.get('学院')
  const major = fields.get('专业')
  const year = Number(fields.get('年级')?.replace(/级$/, ''))
  if (!college || !major || !/^20\d{2}$/.test(String(year))) throw new Error('未能从教务学籍中确认学院、专业和年级。')
  return { college, major, year }
}

// The reader lists ordinary, honours, international and revised programmes together.
export function selectPlan(json: string, student: Student) {
  type Group = { yxm: string; zyInfo: { pid: number; zym: string }[] }
  const groups: Group[] = JSON.parse(json).data
  const matches = groups.filter(group => compact(group.yxm) === compact(student.college))
    .flatMap(group => group.zyInfo)
    .map(entry => {
      const name = compact(entry.zym)
      const revision = /\(2024版(20\d\d)修订\)$/.exec(name)
      return { id: entry.pid, major: name.replace(/\(2024版20\d\d修订\)$/, ''), year: Number(revision?.[1] ?? 2024) }
    })
    .filter(plan => plan.major === compact(student.major) && plan.year <= student.year)
    .sort((a, b) => b.year - a.year)
  if (!matches.length || matches[1]?.year === matches[0].year) throw new Error('未能唯一匹配本年级的专业方案。')
  return matches[0]
}

export function parseCatalog(html: string, student: Student) {
  // Only the preamble contains the official graduation totals. Skip the large outcome matrix.
  const doc = parse(html.split('四、课程设置')[0])
  const heading = collect(doc, e => e.tagName === 'h2')[0]
  const title = heading && compact(label(heading)).replace(/专业培养方案$/, '')
  const found = /毕业学分要求必修[：:]?([\d.]+)学分[，,]选修[：:]?([\d.]+)学分[，,]总学分[：:]?([\d.]+)学分/.exec(compact(plainText(doc)))
  if (title !== compact(student.major) || !found) throw new Error('未能核对专业方案正文的毕业要求。')
  const required = credit(found[1])
  const elective = credit(found[2])
  const total = credit(found[3])
  if (!total || Math.abs(required + elective - total) > 0.001) throw new Error('毕业学分要求不一致。')
  return { required, elective, total }
}

export function parseGrades(html: string) {
  const doc = parse(html)
  const main = collect(doc, e => attr(e, 'id') === 'bzyTable')[0]
  if (!main || !label(main).includes('课程编号')) throw new Error('教务在线未返回主修成绩总表。')
  const passed = new Map<string, Grade>()
  const failed = new Map<string, Grade>()
  const scoreIndex = rowCells(tableRows(main)[0]).map(label).indexOf('成绩')
  for (const table of [main, ...collect(doc, e => attr(e, 'id') === 'mxTable')]) {
    for (const row of tableRows(table)) {
      const cells = rowCells(row)
      const pick = collect(row, e => hasClass(e, 'choose'))[0]
      if (!pick) {
        if (cells.some(cell => /^20\d{3}$/.test(label(cell)))) throw new Error('无法确认成绩表的学分统计标记。')
        continue
      }
      const field = (name: string) => cells.find(cell => hasClass(cell, name))
      const point = field('tj-cjjd')
      const amount = field('tj-xf')
      const cross = field('tj-kzy')
      const index = cells.findIndex(cell => /^[A-Za-z]\w{5,}$/.test(label(cell)))
      if (!amount || index < 0 || !cells[index + 1]) throw new Error('成绩总表课程列无法识别。')
      const code = label(cells[index])
      const term = cells.map(label).find(value => /^20\d{3}$/.test(value)) ?? ''
      const readGrade = (credits: number) => ({
        code, term, name: label(cells[index + 1]), credits, crossMajor: !!cross && attr(cross, 'data') === '1',
      })
      if (table === main) {
        if (!point) throw new Error('成绩总表缺少绩点列，未能确认通过情况。')
        const score = cells[scoreIndex] ? label(cells[scoreIndex]) : ''
        const gpa = label(point)
        if (!(Number(gpa) > 0)) {
          // Repeated attempts can be unchecked. Keep their term so an earlier failure
          // cannot cancel a new registration for the same course.
          if (isFailingScore(score) || (gpa && Number(gpa) === 0 && !/缓考|待录|未出|未录/.test(score))) {
            const previous = failed.get(code)
            if (!previous || previous.term < term) failed.set(code, readGrade(credit(label(amount) || '0')))
          }
          continue
        }
      }
      if (!pick.attrs.some(a => a.name === 'checked')) continue
      const grade = readGrade(credit(label(amount)))
      const earlier = passed.get(code)
      if (grade.credits && (!earlier || grade.term < earlier.term)) passed.set(code, grade)
    }
  }
  return { passed, failed }
}

export function isFailingScore(value: string) {
  return /不及格|未通过|不合格|缺考|旷考|作弊|取消资格|^F$/i.test(value)
    || (/^\d+(?:\.\d+)?$/.test(value) && Number(value) < 60)
}

export function parsePool(html: string) {
  const codes = new Set<string>()
  for (const table of collect(parse(html), e => e.tagName === 'table')) {
    const rows = tableRows(table).map(row => rowCells(row).map(label))
    const index = rows[0]?.indexOf('课程号') ?? -1
    if (index < 0) continue
    for (const row of rows.slice(1)) if (/^[A-Za-z]\w{5,}$/.test(row[index])) codes.add(row[index])
  }
  if (!codes.size) throw new Error('未能读取选修课程池。')
  return codes
}

function readCourse(row: string[], headers: string[]): Course {
  const get = (key: string) => row[headers.indexOf(key)] ?? ''
  const awarded = get('获得学分')
  const earned = awarded ? credit(awarded) : 0
  const term = get('学期：成绩').match(/20\d{3}(?=\s*[：:])/g)?.pop() ?? ''
  return {
    code: get('课程号'), name: get('课程名称'), credits: credit(get('学分') || '0'), earned, term,
    offered: get('开课学期'),
    kind: /选修|限选/.test(get('修读要求')) ? 'elective' : 'required', source: 'plan',
  }
}

function readModule(name: string, section: string, description: string, table?: Element): Module {
  const [headers = [], ...rows] = table ? tableRows(table).map(row => rowCells(row).map(label)) : []
  const summary = rows.find(row => row[0] === '学分要求')
  const note = rows.find(row => row[0] === '备注')?.[1] ?? description.split(/备注\s*[：:]/)[1]?.trim() ?? ''
  const match = /必修[：:]([\d.]+)学分[，,]选修[：:]([\d.]+)学分/.exec(compact(summary?.[1] ?? description))
  if (!match && (table || /学分要求/.test(description))) throw new Error(name + '的学分要求无法识别。')
  const quota = match ? { required: credit(match[1]), elective: credit(match[2]) } : { required: 0, elective: 0 }
  const courses: Course[] = []
  if (headers.includes('认定学分')) {
    for (const row of rows) {
      if (!/^\d+$/.test(row[0])) continue
      const earned = credit(row[headers.indexOf('认定学分')])
      courses.push({ code: 'innovation-' + row[0], name: row[headers.indexOf('名称')], term: row[headers.indexOf('认定学期')],
        credits: earned, earned, kind: 'elective', source: 'innovation' })
    }
    const sum = rows.find(row => row[0] === '合计')?.[1]
    if (sum && Math.abs(credit(sum) - courses.reduce((n, c) => n + c.earned, 0)) > 0.001) {
      throw new Error(name + '的认定明细与合计不一致，请核对教务在线。')
    }
  } else if (table) {
    if (!headers.includes('获得学分') || !headers.includes('课程号')) throw new Error(name + '的课程表格式已变化。')
    for (const row of rows) {
      if (!row[0] || row[0] === '学分要求' || row[0] === '备注') continue
      if (row.length !== headers.length) throw new Error(name + '的课程列不完整。')
      courses.push(readCourse(row, headers))
    }
  }
  return { name, section, quota, note, courses }
}

export function parseComparison(html: string, student: Student) {
  const body = collect(parse(html), e => e.tagName === 'body')[0]
  const nodes = children(body)
  const headings = nodes.flatMap((node, index) => 'tagName' in node && node.tagName === 'h3' ? [{ title: label(node), index }] : [])
  if (compact(headings[0]?.title ?? '') !== compact(student.major) + '专业培养方案对照') {
    throw new Error('培养方案对照与学籍专业不一致，请在教务在线核实。')
  }
  const modules: Module[] = []
  let section = ''
  let parent = ''
  let ended = false
  for (let i = 1; i < headings.length; i++) {
    const { title, index } = headings[i]
    if (/未在培养方案/.test(title)) { ended = true; break }
    if (/^\d+[.、]/.test(title)) {
      section = title.replace(/^\d+[.、]\s*/, '')
      continue
    }
    const name = title.replace(/^[（(][^）)]+[）)]\s*/, '')
    const parts = nodes.slice(index + 1, headings[i + 1]?.index)
    const table = parts.find((node): node is Element => 'tagName' in node && node.tagName === 'table')
    const description = clean(parts.filter(node => node !== table).map(plainText).join(' '))
    const nested = /^[（(]\d+\./.test(title)
    if (!nested) parent = name
    if (!table && !description && /^[（(]\d+\./.test(headings[i + 1]?.title ?? '')) continue
    const item = readModule(name, section, description, table)
    // Direction tables repeat the same quota and show cumulative subtotals.
    if (nested && parent && /总和|合计|不限于本模块/.test(item.note)) {
      item.name = parent
      const previous = modules.find(m => m.name === parent && m.section === section)
      if (previous) {
        if (previous.quota.required !== item.quota.required || previous.quota.elective !== item.quota.elective) {
          throw new Error(parent + '的方向学分要求存在差异，请核对专业方案。')
        }
        previous.courses.push(...item.courses)
        continue
      }
    }
    modules.push(item)
  }
  if (!modules.some(m => m.quota.required || m.quota.elective) || (!ended && !html.trim().endsWith('</table>'))) {
    throw new Error('未取得完整的个人培养方案对照。')
  }
  return modules
}
