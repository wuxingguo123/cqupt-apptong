import { loadCurrentSchoolTerm } from '../school-calendar'
import { classroomRequest, RequestError, type Session } from './api'

type Row = Record<string, unknown>
type Completion = 'pending' | 'complete' | 'unknown'

export interface RainHomework {
  key: string
  title: string
  course: string
  deadline: number
  url: string
  completion: Exclude<Completion, 'complete'>
}

export class HomeworkLoginRequired extends Error {}

type RainHomeworkResult = { term: string; items: RainHomework[]; failures: string[] }

const pageSize = 100
const statusBatchSize = 2
const legacyQuiz = 4
const legacyPaper = 5
const homeworkExercise = 19
const paperExercise = 20

function row(value: unknown): Row {
  return value && typeof value === 'object' && !Array.isArray(value) ? value as Row : {}
}

function rows(value: unknown): Row[] {
  if (!Array.isArray(value)) throw new Error('雨课堂返回的数据格式异常。')
  return value.map(row)
}

function label(value: unknown) {
  return typeof value === 'string' ? value.trim() : ''
}

function number(value: unknown) {
  return typeof value === 'number' || label(value) ? Number(value) : Number.NaN
}

function id(value: unknown) {
  const key = typeof value === 'number' && Number.isSafeInteger(value) ? String(value) : label(value)
  return /^[1-9]\d*$/.test(key) ? key : ''
}

function time(value: unknown) {
  const timestamp = number(value)
  const ms = Number.isFinite(timestamp) ? timestamp : Date.parse(label(value))
  return ms > 0 && ms <= 8.64e15 ? ms : 0
}

async function homeworkData(session: Session, path: string) {
  try {
    const { data: response } = await classroomRequest<unknown>(session, path, {
      header: { xtbz: 'ykt', Accept: 'application/json' },
    })
    const body = row(response)
    const codes = [body.errcode, body.error_code, body.errorcode, body.code].filter(code => code != null).map(number)
    if (codes.some(code => [401, 401000, 401002].includes(code))) throw new HomeworkLoginRequired()
    if (body.success === false || codes.some(code => code !== 0)
      || !body.data || typeof body.data !== 'object' || Array.isArray(body.data)) {
      throw new Error('雨课堂暂时无法返回作业数据。')
    }
    return row(body.data)
  } catch (cause) {
    if (cause instanceof RequestError && cause.status === 401) throw new HomeworkLoginRequired()
    throw cause
  }
}

interface Course {
  id: string
  courseId: string
  name: string
  universityId: string
  platformId: string
}

async function currentCourseCatalog(session: Session, term: string) {
  const data = await homeworkData(session, '/v2/api/web/courses/list?identity=2')
  return rows(data.list).filter(item => id(item.term) === term).map(item => {
    const meta = row(item.course)
    const classroomId = id(item.classroom_id)
    if (!classroomId) throw new Error('雨课堂课程缺少班级编号。')
    return {
      id: classroomId,
      courseId: id(meta.id) || id(item.course_id),
      name: label(item.name) || label(meta.name) || '未命名课程',
      universityId: id(meta.university_id) || id(item.university_id),
      platformId: id(meta.platform) || '3',
    }
  })
}

function courseQuery(course: Course) {
  return `classroom_id=${course.id}&term=latest${course.universityId ? `&uv_id=${course.universityId}` : ''}`
}

async function courseActivities(session: Session, course: Course, active: () => boolean) {
  const homework = new Map<string, Row>()
  const seen = new Set<string>()
  let complete = false
  for (let page = 0; page < 100 && active(); page++) {
    try {
      const data = await homeworkData(session,
        `/v2/api/web/logs/learn/${course.id}?actype=-1&page=${page}&offset=${pageSize}&sort=-1&${courseQuery(course)}`)
      const activities = rows(data.activities)
      const signature = JSON.stringify(activities.map(item => [item.id, item.courseware_id, item.create_time]))
      if (seen.has(signature) && activities.length) break
      seen.add(signature)
      for (const item of activities) {
        const type = number(item.type)
        if (![legacyQuiz, legacyPaper, homeworkExercise, paperExercise].includes(type)) continue
        const content = row(item.content)
        const identity = id(content.leaf_id) || id(item.courseware_id) || id(item.id)
        const key = `${course.id}:${type}:${identity || `${page}.${homework.size}`}`
        if (!homework.has(key)) homework.set(key, item)
      }
      if (!activities.length || data.has_more === false || (activities.length < pageSize && data.has_more !== true)) {
        complete = true
        break
      }
    } catch (cause) {
      if (cause instanceof HomeworkLoginRequired) throw cause
      break
    }
  }
  return { homework, complete }
}

async function courseProgress(session: Session, course: Course) {
  if (!course.courseId) return []
  try {
    const data = await homeworkData(session, `/c27/online_courseware/schedule/course/progress/?course_id=${course.courseId}&${courseQuery(course)}`)
    return rows(data.course_progress).flatMap(section => rows(section.section_leaf_list ?? []))
  } catch (cause) {
    if (cause instanceof HomeworkLoginRequired) throw cause
    return []
  }
}

function chapterCompletion(progress: Row): Completion {
  const done = number(progress.done)
  const total = number(progress.total)
  if (!Number.isInteger(done) || !Number.isInteger(total) || done < 0 || total <= 0 || done > total) return 'unknown'
  return done === total ? 'complete' : 'pending'
}

async function exerciseCompletion(session: Session, course: Course, exercise: string, sku: string): Promise<Completion> {
  if (!exercise) return 'unknown'
  const data = await homeworkData(session,
    `/mooc-api/v1/lms/exercise/get_exercise_list/${exercise}/${sku ? `${sku}/` : ''}?${courseQuery(course)}`)
  const problems = rows(data.problems)
  if (!problems.length || (data.problem_count != null && number(data.problem_count) !== problems.length)) return 'unknown'
  const submissions = problems.map(problem => {
    const user = row(problem.user)
    if (time(user.submit_time) || [3, 4].includes(number(user.status))) return true
    if (Object.prototype.hasOwnProperty.call(user, 'submit_time')) return false
  })
  if (submissions.includes(false)) return 'pending'
  return submissions.every(value => value === true) ? 'complete' : 'unknown'
}

async function readHomework(
  session: Session, course: Course, key: string, activity: Row, leaves: Row[],
): Promise<RainHomework | undefined> {
  const type = number(activity.type)
  const content = row(activity.content)
  const title = label(activity.title) || '未命名作业'
  const leafId = id(content.leaf_id)
  const exercise = id(content.leaf_type_id)
  const byId = leafId ? leaves.find(leaf => id(leaf.id) === leafId && label(leaf.name) === title) : undefined
  const byTitle = leaves.filter(leaf => {
    const typeId = id(leaf.leaf_type_id)
    return label(leaf.name) === title && (!exercise || !typeId || typeId === exercise)
  })
  const leaf = byId ?? (byTitle.length === 1 ? byTitle[0] : undefined)
  const origin = `https://${session.domain}/v2/web`
  const courseUrl = `${origin}/studentLog/${course.id}?classroom_id=${course.id}&platform_id=${course.platformId}`
    + (course.universityId ? `&university_id=${course.universityId}` : '')
  const coursewareId = id(activity.courseware_id)
  const paperId = type === paperExercise ? exercise : type === legacyPaper ? coursewareId : ''
  const sku = id(content.sku_id) || id(leaf?.sku_id)
  let deadline = time(content.score_d) || time(leaf?.score_deadline) || time(activity.deadline)
  if (type === legacyQuiz) {
    if (activity.submitted === true) return
    const status = number(activity.status)
    const review = status === 2 || status === 3
    const url = !coursewareId ? courseUrl : review
      ? `${origin}/quizSummary/${course.id}/${coursewareId}`
      : `${origin}/studentQuiz/${coursewareId}/1`
    return { key, title, course: course.name, deadline, url, completion: status === 1 ? 'pending' : 'unknown' }
  }
  const url = paperId ? `${origin}/exam/${course.id}/${paperId}${type === paperExercise && leafId ? `?leaf_id=${leafId}` : ''}`
    : type === homeworkExercise && leafId && sku ? `${origin}/cloud/student/exercise/${course.id}/${leafId}/${sku}` : courseUrl
  let completion: Completion = type === homeworkExercise ? chapterCompletion(row(leaf?.progress)) : 'unknown'
  try {
    if (paperId) {
      const cover = await homeworkData(session, `/v/exam/cover?exam_id=${paperId}&${courseQuery(course)}`)
      const result = row(cover.result)
      const status = cover.result == null && (label(cover.title) || Number.isInteger(number(cover.problem_count)))
        ? 0 : number(result.status)
      deadline = time(cover.deadline) || deadline
      if (number(row(cover.face_auth_status).monitor_status) === 2) completion = 'unknown'
      else if (status === 4 || status === 5) completion = 'complete'
      else if ([0, 1, 2, 6].includes(status)) completion = 'pending'
    } else if (type === homeworkExercise && completion === 'unknown') {
      completion = await exerciseCompletion(session, course, exercise, sku)
    }
  } catch (cause) {
    if (cause instanceof HomeworkLoginRequired) throw cause
  }
  if (completion !== 'complete') return { key, title, course: course.name, deadline, url, completion }
}

export async function loadRainHomework(
  session: Session,
  active: () => boolean,
  onProgress?: (result: RainHomeworkResult) => void,
): Promise<RainHomeworkResult> {
  const term = await loadCurrentSchoolTerm()
  const courses = active() ? await currentCourseCatalog(session, term.code) : []
  const queue = [...new Map(courses.map(course => [course.id, course])).values()]
  const failures: string[] = []
  const items: RainHomework[] = []
  let cursor = 0
  let loginRequired = false
  const running = () => active() && !loginRequired
  const snapshot = () => ({
    term: term.name,
    items: [...items].sort((a, b) => (a.deadline || Infinity) - (b.deadline || Infinity) || a.key.localeCompare(b.key)),
    failures: [...new Set(failures)],
  })
  if (running()) onProgress?.(snapshot())
  await Promise.all(Array.from({ length: Math.min(3, queue.length) }, async () => {
    try {
      while (cursor < queue.length && running()) {
        const course = queue[cursor++]
        const { homework, complete } = await courseActivities(session, course, running)
        if (!running()) return
        if (!complete) failures.push(course.name)
        const entries = [...homework]
        const needsProgress = entries.some(([, activity]) => number(activity.type) === homeworkExercise)
        const leaves = needsProgress ? await courseProgress(session, course) : []
        for (let index = 0; running() && index < entries.length; index += statusBatchSize) {
          const batch = entries.slice(index, index + statusBatchSize)
          const resolved = await Promise.all(batch.map(([key, activity]) => readHomework(session, course, key, activity, leaves)))
          for (const item of resolved) if (item) items.push(item)
          if (running() && resolved.some(Boolean)) onProgress?.(snapshot())
        }
      }
    } catch (cause) {
      if (!(cause instanceof HomeworkLoginRequired)) throw cause
      loginRequired = true
    }
  }))
  if (loginRequired) throw new HomeworkLoginRequired()
  return snapshot()
}
