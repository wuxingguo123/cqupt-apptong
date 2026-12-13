import { accountHash } from '../account-hash'
import { credentialRevision } from '../credentials'
import { loadCurrentSchoolTerm } from '../school-calendar'
import { mondayOf, ordered, parseCourses, parseExams, schoolDate, unfinishedExams, type ScheduleEntry } from './academic'

// #ifdef APP-PLUS
import { academicPageReader, standardLearningAvailable } from '../xuezaicqupt/standard-android'
// #endif

type AcademicSection = 'courses' | 'exams'
interface AcademicResult {
  term: string
  entries: ScheduleEntry[]
}
export type AcademicCache = Partial<Record<AcademicSection, AcademicResult>>

const customKey = 'cqupt-schedule-v1:custom'

function academicKey(account: string) {
  return 'cqupt-schedule-v1:school:' + accountHash(account)
}

export function readAcademicCache(account: string): AcademicCache {
  if (!account) return {}
  const key = academicKey(account)
  const cache: AcademicCache = uni.getStorageSync(key) || {}
  if (!cache.exams) return cache

  const entries = unfinishedExams(cache.exams.entries)
  if (entries.length === cache.exams.entries.length) return cache
  const current = { ...cache, exams: { ...cache.exams, entries } }
  try {
    uni.setStorageSync(key, current)
  } catch {
    // Show only current exams even when the local cache is temporarily read-only.
  }
  return current
}

export function readCustomCourses(): ScheduleEntry[] {
  return uni.getStorageSync(customKey) || []
}

export function writeCustomCourses(entries: ScheduleEntry[]) {
  const courses = ordered(entries)
  uni.setStorageSync(customKey, courses)
  return courses
}

export function canImportAcademicSchedule() {
  // #ifdef APP-PLUS
  return typeof plus !== 'undefined' && plus.os.name === 'Android' && standardLearningAvailable()
  // #endif
  return false
}

export async function importAcademicSchedule(
  credential: { account: string; secret: string }, examsOnly: boolean,
): Promise<string[]> {
  // #ifdef APP-PLUS
  if (canImportAcademicSchedule()) {
    const { account, secret } = credential
    const revision = credentialRevision('school')
    const previous = readAcademicCache(account)
    const wanted: AcademicSection[] = examsOnly ? ['exams'] : []
    if (!examsOnly && !previous.courses) wanted.push('courses')
    if (!examsOnly && !previous.exams) wanted.push('exams')
    if (!wanted.length) return []

    const term = await loadCurrentSchoolTerm()
    if (term.start === undefined) throw new Error('教务校历未提供本学期起始日期。')
    const monday = mondayOf(schoolDate(term.start))
    const assertAccount = () => {
      if (revision !== credentialRevision('school')) throw new Error('校园账号已更改，请返回课表重新导入。')
    }
    assertAccount()
    const read = academicPageReader(account, secret)
    const issues: string[] = []
    for (const section of wanted) {
      assertAccount()
      try {
        const html = await read(section)
        const entries = section === 'courses' ? parseCourses(html, monday) : unfinishedExams(parseExams(html, monday))
        assertAccount()
        const cache = readAcademicCache(account)
        if (examsOnly || !cache[section]) {
          cache[section] = { term: term.name, entries }
          uni.setStorageSync(academicKey(account), cache)
        }
      } catch (cause) {
        assertAccount()
        const label = section === 'courses' ? '课表' : '考试'
        issues.push(label + '导入失败。' + (cause instanceof Error ? cause.message : '请稍后重试。'))
      }
    }
    return issues
  }
  // #endif
  throw new Error('请在 Android App 中导入教务课表和考试安排。')
}
