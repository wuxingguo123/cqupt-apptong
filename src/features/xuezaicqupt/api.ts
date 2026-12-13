import { LearningSignInRequired, requestLearningJson, requestSchoolLogin } from './android'

type Row = Record<string, unknown>

export interface LearningCourse {
  id: string
  name: string
  semesterId: string
}

export interface AttendanceRecord {
  id: string
  title: string
  time: string
  status: string
}

export interface LearningAbsence {
  key: string
  course: string
  title: string
  time: string
}

export interface LearningTodo {
  key: string
  activityId: string
  courseId: string
  type: string
  locked: boolean
  title: string
  course: string
  deadline: string
}

function row(value: unknown): Row {
  if (value && typeof value === 'object' && !Array.isArray(value)) return value as Row
  throw new Error('学在重邮返回的数据格式异常。')
}

function rows(value: unknown): Row[] {
  if (Array.isArray(value)) return value.map(row)
  throw new Error('学在重邮返回的数据格式异常。')
}

function text(value: unknown) {
  return typeof value === 'string' ? value.trim() : ''
}

function id(value: unknown) {
  const result = typeof value === 'number' && Number.isSafeInteger(value) ? String(value) : text(value)
  return /^[0-9]+$/.test(result) ? result : ''
}

export { id as learningId, text as learningText, rows as learningRows }

function learningProfile(data: Row) {
  if (data.profile === null) throw new LearningSignInRequired()
  const profile = data.profile === undefined ? data : row(data.profile)
  const userId = id(profile.id)
  if (!userId) throw new LearningSignInRequired()
  return { id: userId, name: text(profile.name) }
}

export async function signInLearning(username: string, password: string) {
  return learningProfile(await requestSchoolLogin(username, password))
}

export async function loadLearningProfile() {
  return learningProfile(await requestLearningJson('/api/profile'))
}

export async function loadCurrentLearningSemester() {
  const data = await requestLearningJson('/api/my-semesters')
  const active = rows(data.semesters).filter(semester => semester.is_active === true && id(semester.id))
  const current = active.sort((left, right) =>
    Number(id(right.academic_year_id)) - Number(id(left.academic_year_id))
    || Number(right.id) - Number(left.id))[0]
  if (current) return { id: id(current.id), name: text(current.name) || '当前学期' }
}

async function readPages<T extends { id: string }>(
  path: string,
  key: string,
  mapRecord: (data: Row) => T,
  query = '',
) {
  const results = new Map<string, T>()
  const pageSize = 10
  for (let page = 1; page <= 100; page++) {
    const data = await requestLearningJson(`${path}?page=${page}&page_size=${pageSize}${query}`)
    const records = rows(data[key])
    const previousSize = results.size
    for (const data of records) {
      const record = mapRecord(data)
      if (!record.id) throw new Error('学在重邮返回的记录缺少编号。')
      results.set(record.id, record)
    }
    const pages = Number(id(data.pages) || Number.NaN)
    const total = Number(id(data.total) || Number.NaN)
    if (
      (Number.isInteger(pages) && pages >= 0 && page >= pages) ||
      (Number.isInteger(total) && total >= 0 && results.size >= total) ||
      (!Number.isFinite(pages) && !Number.isFinite(total) && records.length < pageSize)
    ) return [...results.values()]
    if (results.size === previousSize) break
  }
  throw new Error('学在重邮返回的分页数据不完整，请重试。')
}

export async function loadLearningCourses(semesterId: string) {
  const conditions = encodeURIComponent(JSON.stringify({ semester_id: [semesterId] }))
  const courses = await readPages<LearningCourse>('/api/my-courses', 'courses', course => {
    const semester = course.semester && typeof course.semester === 'object' ? row(course.semester) : {}
    return {
      id: id(course.id),
      name: text(course.display_name) || text(course.name) || '未命名课程',
      semesterId: id(course.semester_id) || id(semester.id),
    }
  }, `&conditions=${conditions}&fields=id,name,display_name,semester_id`)
  return courses.filter(course => course.semesterId === semesterId)
}

export async function loadLearningTodos(): Promise<LearningTodo[]> {
  const data = await requestLearningJson('/api/todos')
  return rows(data.todo_list).map((todo, index) => ({
    key: [id(todo.course_id), text(todo.type), id(todo.id), index].join(':'),
    activityId: id(todo.id),
    courseId: id(todo.course_id),
    type: text(todo.type),
    locked: todo.is_locked === true,
    title: text(todo.title) || '未命名待办事项',
    course: text(todo.course_name),
    deadline: text(todo.end_time) || text(todo.due_at),
  }))
}

export async function loadLearningHomework(semesterId: string, courses: LearningCourse[]): Promise<LearningTodo[]> {
  if (!id(semesterId)) return []
  const current = courses.filter(course => course.semesterId === semesterId && id(course.id))
  const lists = await Promise.all(current.map(async course => {
    const activities = await readPages(`/api/courses/${course.id}/homework-activities`, 'homework_activities', activity => ({
      id: id(activity.id),
      courseId: id(activity.course_id),
      title: text(activity.title) || '未命名作业',
      deadline: text(activity.end_time) || text(activity.due_at) || text(activity.deadline),
      locked: activity.is_locked === true,
      submitted: activity.submitted === true,
    }))
    return activities.filter(activity => !activity.submitted && (!activity.courseId || activity.courseId === course.id))
      .map(activity => ({
        key: `${course.id}:homework:${activity.id}`,
        activityId: activity.id,
        courseId: course.id,
        type: 'homework',
        locked: activity.locked,
        title: activity.title,
        course: course.name,
        deadline: activity.deadline,
      }))
  }))
  return lists.flat().sort((left, right) =>
    (Date.parse(left.deadline) || Infinity) - (Date.parse(right.deadline) || Infinity))
}

const attendanceLabels: Record<string, string> = {
  on_call: '已签到',
  on_call_fine: '已签到',
  on_call_arrive_late: '迟到',
  on_call_leave_early: '早退',
  on_call_arrive_late_leave_early: '迟到且早退',
  on_leave: '已请假',
  on_personal_leave: '事假',
  on_sick_leave: '病假',
  on_public_leave: '公假',
  on_physiological_leave: '已请假',
  on_funeral_leave: '已请假',
  on_mental_health_leave: '已请假',
  absent: '缺勤',
  in_progress: '进行中',
  finished: '已结束',
}

function attendanceStatus(record: Row) {
  for (const value of [record.student_status, record.status, record.rollcall_status]) {
    const status = text(value).toLowerCase()
    if (Object.prototype.hasOwnProperty.call(attendanceLabels, status)) return attendanceLabels[status]
  }
  return '状态未知'
}

export async function loadCurrentAttendance(): Promise<AttendanceRecord[]> {
  const data = await requestLearningJson('/api/radar/rollcalls?api_version=1.1.0')
  return rows(data.rollcalls).filter(record => record.is_expired !== true && record.rollcall_status !== 'finished')
    .map(record => ({
      id: id(record.rollcall_id) || id(record.id),
      title: text(record.course_title) || '课堂签到',
      time: '',
      status: attendanceStatus(record),
    })).filter(record => record.id)
}

export async function loadAbsenceHistory(courseId: string, userId: string): Promise<AttendanceRecord[]> {
  const data = await requestLearningJson(`/api/course/${courseId}/student/${userId}/rollcalls`)
  return rows(data.rollcalls).flatMap(record => {
    const phase = text(record.rollcall_status).toLowerCase()
    if (phase === 'in_progress' || phase === 'waiting') return []
    const status = text(record.status).toLowerCase()
    const studentStatus = text(record.student_status).toLowerCase()
    if (status !== 'absent' && !((!status || status === 'finished') && studentStatus === 'absent')) return []
    const recordId = id(record.rollcall_id) || id(record.id)
    if (!recordId) throw new Error('学在重邮返回的缺勤记录缺少编号。')
    return [{
      id: recordId,
      title: text(record.title) || '课堂签到',
      time: text(record.rollcall_time) || text(record.published_at),
      status: '缺勤',
    }]
  })
}

function absenceTimestamp(value: string) {
  const iso = value.replace(/^(\d{4}-\d{2}-\d{2}) (?=\d{2}:\d{2})/, '$1T')
  const schoolTime = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(?::\d{2}(?:\.\d+)?)?$/.test(iso)
    ? iso + '+08:00'
    : iso
  const timestamp = Date.parse(schoolTime)
  return Number.isFinite(timestamp) ? timestamp : Number.MIN_SAFE_INTEGER
}

export async function loadRecentAbsences(courses: readonly LearningCourse[], userId: string): Promise<LearningAbsence[]> {
  const absences = new Map<string, LearningAbsence>()
  const batchSize = 3
  for (let start = 0; start < courses.length; start += batchSize) {
    const batch = courses.slice(start, start + batchSize)
    const histories = await Promise.all(batch.map(course => loadAbsenceHistory(course.id, userId)))
    for (const [index, history] of histories.entries()) {
      const course = batch[index]
      for (const record of history) {
        const key = `${course.id}:${record.id}`
        absences.set(key, { key, course: course.name, title: record.title, time: record.time })
      }
    }
  }
  return [...absences.values()]
    .sort((left, right) => absenceTimestamp(right.time) - absenceTimestamp(left.time))
    .slice(0, 6)
}
