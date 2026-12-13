import {
  parseCatalog, parseComparison, parseGrades, parsePool, parseStudent, selectPlan,
  type Course, type Grade, type Module, type Quota,
} from './plan'
import { currentTerm, finalFailures, parseEnrollment, yearRequirements } from './enrollment'

type Page = 'grades' | 'profile' | 'comparison' | 'catalog' | 'directory' | 'arts' | 'quality' | 'courses' | 'finals'
type ReadPage = (page: Page, planId?: number) => Promise<string>

export function rounded(value: number) {
  return Math.round(value * 100) / 100
}

function total(values: number[]) {
  return rounded(values.reduce((sum, value) => sum + value, 0))
}

function sumQuotas(values: Quota[]) {
  const required = total(values.map(value => value.required))
  const elective = total(values.map(value => value.elective))
  return { required, elective, total: rounded(required + elective) }
}

function applyCredits(modules: Module[], grades: Map<string, Grade>, failures: Map<string, Grade>, quality: Set<string>, arts: Set<string>, term: string) {
  const used = new Set<string>()
  const listed = new Map<string, Course>()
  const pending: Grade[] = []
  for (const module of modules) {
    for (const course of module.courses) {
      if (!listed.has(course.code)) listed.set(course.code, course)
      if (!course.earned) continue
      if (used.has(course.code)) {
        course.earned = 0
        continue
      }
      used.add(course.code)
      if (course.source === 'plan') course.term = grades.get(course.code)?.term || course.term
    }
  }
  function poolFor(grade: Grade) {
    const candidates = modules.filter(module =>
      (module.name === '素质教育课' && quality.has(grade.code))
      || (module.name === '美育' && arts.has(grade.code))
      || (module.name === '跨专业类选修课' && grade.crossMajor))
    return candidates.length === 1 ? candidates[0] : undefined
  }
  for (const grade of grades.values()) {
    if (used.has(grade.code)) continue
    // A passing result can reach the transcript before the comparison table.
    const match = listed.get(grade.code)
    if (match && term && grade.term === term) {
      match.earned = grade.credits
      match.enrolled = grade.enrolled
      match.term = grade.term
      continue
    }
    const pool = poolFor(grade)
    if (match || !pool) {
      pending.push(grade)
      continue
    }
    pool.courses.push({ ...grade, earned: grade.credits, kind: 'elective', source: 'pool' })
  }
  for (const grade of failures.values()) {
    // A pass or an active retake supersedes the previous failed attempt.
    if (used.has(grade.code) || grades.has(grade.code)) continue
    const match = listed.get(grade.code)
    if (match) match.failedTerm = grade.term
    else poolFor(grade)?.courses.push({ ...grade, earned: 0, failedTerm: grade.term, kind: 'elective', source: 'pool' })
  }
  return pending
}

function summarize(module: Module, year: number) {
  const courses = module.courses.filter(c => c.earned > 0)
  const remaining = { ...module.quota }
  const applied: { course: Course; amount: number }[] = []
  // Prioritize the student's recorded awards over estimates, then earlier passes.
  courses.sort((a, b) => Number(!!a.enrolled) - Number(!!b.enrolled)
    || Number(a.source === 'pool') - Number(b.source === 'pool') || a.term.localeCompare(b.term))
  for (const course of courses) {
    const amount = Math.min(remaining[course.kind], course.earned)
    remaining[course.kind] = rounded(remaining[course.kind] - amount)
    applied.push({ course, amount })
  }
  const quota = sumQuotas([module.quota])
  const missing = sumQuotas([remaining])
  const earned = rounded(quota.total - missing.total)
  const estimate = total(applied.filter(a => a.course.source === 'pool' && !a.course.enrolled).map(a => a.amount))
  const projected = total(applied.filter(a => a.course.enrolled).map(a => a.amount))
  // Red occupies only the unfilled part of the matching quota. It never earns credit.
  const failures = module.courses.filter(c => c.failedTerm !== undefined).map(course => {
    const amount = Math.min(remaining[course.kind], course.credits)
    remaining[course.kind] = rounded(remaining[course.kind] - amount)
    return { term: course.failedTerm!, amount }
  })
  const failed = total(failures.map(f => f.amount))
  const due = yearRequirements(module, year, missing.required)
  const options = [...module.courses.filter(c => !c.earned && c.kind === 'elective' && missing.elective), ...due.required]
  applied.sort((a, b) => Number(a.course.kind === 'required') - Number(b.course.kind === 'required'))
  const visibleGap = { required: rounded(due.gap), elective: missing.elective }
  return { ...module, applied, quota, missing, earned, estimate, projected, failed, failures, options, visibleGap }
}

export async function loadCreditReport(read: ReadPage) {
  // Opening the transcript first establishes the student's CAS session.
  const gradePage = await read('grades')
  const { passed: grades, failed } = parseGrades(gradePage)
  const student = parseStudent(await read('profile'))
  const modules = parseComparison(await read('comparison'), student)
  const warnings: string[] = []
  let term = currentTerm(gradePage)
  let schedule: ReturnType<typeof parseEnrollment> | undefined
  try {
    schedule = parseEnrollment(await read('courses'), term)
    term = schedule.term
  } catch {
    warnings.push('未能核实本学期选课，暂按已获学分统计。')
  }
  const year = term ? Number(term.slice(0, 4)) - student.year + 1 : 0
  const transcript = [...grades.values()]
  const selections: { code: string; name: string; credits: number; status: string }[] = []
  if (schedule?.selected.length) {
    let finals = new Set<string>()
    try {
      finals = finalFailures(await read('finals'), term)
    } catch {
      warnings.push('期末成绩页暂不可用，挂科情况仅按成绩总表核对。')
    }
    const planned = modules.flatMap(m => m.courses)
    for (const selection of schedule.selected) {
      const { code, name } = selection
      const match = planned.find(course => course.code === code)
      const credits = selection.credits ?? match?.credits
      if (credits === undefined) {
        warnings.push(name + '未提供学分，暂未计入。')
        continue
      }
      let status = '已选计入'
      if (grades.has(code) || planned.some(c => c.code === code && c.earned > 0)) status = '已获分，不重复计'
      else if (failed.get(code)?.term === term || finals.has(code)) {
        status = '未通过，已扣除'
        if (failed.get(code)?.term !== term) failed.set(code, { code, name, credits, term, crossMajor: false })
      }
      else if (!credits) status = '本学期无学分'
      else grades.set(code, { code, name, credits, term, enrolled: true, crossMajor: false })
      selections.push({ code, name, credits, status })
    }
  }
  let target: ReturnType<typeof parseCatalog> | undefined
  let plan: ReturnType<typeof selectPlan> | undefined
  if (student.year >= 2024) {
    try {
      const match = selectPlan(await read('directory'), student)
      target = parseCatalog(await read('catalog', match.id), student)
      plan = match
    } catch {
      warnings.push('未核实该年级方案正文，暂仅显示个人对照表的模块要求。')
    }
  } else {
    warnings.push('该年级早于 2024 版，暂仅显示个人对照表的模块要求。')
  }

  async function pool(page: 'arts' | 'quality', name: string) {
    if (!plan || !modules.some(m => m.name === name && m.quota.elective)) return new Set<string>()
    try {
      return parsePool(await read(page))
    } catch {
      warnings.push(name + '课程池未加载，未归类课程暂不计入。')
      return new Set<string>()
    }
  }
  const [quality, arts] = await Promise.all([pool('quality', '素质教育课'), pool('arts', '美育')])
  const pending = applyCredits(modules, grades, failed, quality, arts, term)
  const details = modules.map(module => summarize(module, year))
  const quota = sumQuotas(details.map(m => m.quota))
  const missing = sumQuotas(details.map(m => m.missing))
  const earned = rounded(quota.total - missing.total)
  const estimate = total(details.map(m => m.estimate))
  const projected = total(details.map(m => m.projected))
  const required = rounded(quota.required - missing.required)
  const elective = rounded(quota.elective - missing.elective)
  const applied = details.flatMap(m => m.applied)
  const failures = details.flatMap(m => m.failures).filter(f => f.amount > 0)
  const innovation = total(applied.filter(a => a.course.source === 'innovation').map(a => a.amount))
  const passed = total(transcript.map(g => g.credits))
  const completed = [...grades.values()]
  const studied = total(completed.map(g => g.credits))
  const terms = [...new Set([...completed.map(g => g.term), ...applied.map(a => a.course.term),
    ...failures.map(f => f.term), ...(selections.length ? [term] : [])])].sort()
  let cumulative = 0
  let inProgress = 0
  let outstanding = 0
  const history = terms.map(term => {
    const entries = applied.filter(a => a.course.term === term)
    const amount = total(entries.map(a => a.amount))
    cumulative = rounded(cumulative + amount)
    inProgress = rounded(inProgress + total(entries.filter(a => a.course.enrolled).map(a => a.amount)))
    outstanding = rounded(outstanding + total(failures.filter(f => f.term === term).map(f => f.amount)))
    return { term, amount, cumulative, projected: inProgress, failed: outstanding,
      studied: total(completed.filter(g => g.term === term).map(g => g.credits)) }
  })
  const mismatch = target && (target.required !== quota.required || target.elective !== quota.elective)
  return {
    student, plan, target, mismatch, quota, missing, earned, estimate, required, elective, innovation, passed,
    history, pending, details, warnings, checkedAt: Date.now(), year, term, studied, projected, failed: outstanding, selections,
  }
}

export type CreditReport = Awaited<ReturnType<typeof loadCreditReport>>
