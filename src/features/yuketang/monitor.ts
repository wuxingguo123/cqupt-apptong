import { orderedAiKeys } from '../ai/settings'
import { aiAnswer, fallbackAnswer } from './answers'
import type { Answer, Problem } from './answers'
import { classroomRequest, headerValues, parseFrame, RequestError, sessionHeaders } from './api'
import type { Id, Session } from './api'

type Timer = ReturnType<typeof setTimeout>
type EventKind = 'signin' | 'problem' | 'call' | 'lesson' | 'session'
export type Activity = { kind: EventKind; title: string; lesson: string; detail?: string; time: number }
export type MonitorStatus = { state: 'connecting' | 'ready' | 'retrying' | 'paused'; lessons: string[] }

type ActiveLesson = { lessonId: Id; courseName?: string }
type Frame = {
  op?: string
  presentation?: Id
  timeline?: { type: string; pres?: Id }[]
  problem?: { prob?: Id; sid?: Id; pres?: Id; limit?: number | string }
  unlockedproblem?: Id[]
  name?: string
}
type Settings = { autoAnswer: boolean }
type Listener = {
  activity: (event: Activity) => void
  status: (status: MonitorStatus) => void
  expired: () => void
}

const pollInterval = 60_000
const terminalMessages = new Set(['LESSON_PROBLEM_ALREADY_ANSWERED', 'LESSON_PROBLEM_FINISHED', 'LESSON_END'])

export class ClassroomMonitor {
  private stopped = false
  private polling = false
  private timer?: Timer
  private rejected = 0
  private readonly lessons = new Map<string, Lesson>()
  private readonly finished = new Set<string>()

  constructor(private session: Session, private settings: () => Settings, private listener: Listener) {}

  async refresh() {
    if (this.stopped || this.polling) return
    this.polling = true
    clearTimeout(this.timer)
    for (const lesson of this.lessons.values()) lesson.resume()
    try {
      const result = await classroomRequest<{ onLessonClassrooms?: ActiveLesson[] }>(
        this.session, '/api/v3/classroom/on-lesson-upcoming-exam',
      )
      if (this.stopped) return
      if (typeof result.data?.code !== 'number') throw new Error('雨课堂响应异常')
      if (result.data.code !== 0) {
        this.rejectPoll()
        return
      }
      this.rejected = 0
      const active = result.data.data?.onLessonClassrooms ?? []
      if (!Array.isArray(active)) throw new Error('课程数据异常')
      this.updateLessons(active.filter(item => item?.lessonId != null))
      this.reportStatus('ready')
    } catch (error) {
      if (this.stopped) return
      if (error instanceof RequestError && (error.status === 401 || error.status === 403)) this.rejectPoll()
      else {
        this.rejected = 0
        this.reportStatus('retrying')
      }
    } finally {
      this.polling = false
      if (!this.stopped) this.timer = setTimeout(() => void this.refresh(), pollInterval)
    }
  }

  stop() {
    this.stopped = true
    clearTimeout(this.timer)
    for (const lesson of this.lessons.values()) lesson.stop()
    this.lessons.clear()
  }

  updateAnswering() {
    for (const lesson of this.lessons.values()) lesson.updateAnswering()
  }

  private rejectPoll() {
    this.rejected += 1
    if (this.rejected < 3) return this.reportStatus('retrying')
    this.listener.activity({ kind: 'session', title: '登录已过期', lesson: '', time: Date.now() })
    this.stop()
    this.listener.expired()
  }

  private reportStatus(state: MonitorStatus['state']) {
    this.listener.status({ state, lessons: Array.from(this.lessons.values(), lesson => lesson.name) })
  }

  private updateLessons(active: ActiveLesson[]) {
    const incoming = new Set(active.map(item => String(item.lessonId)))
    for (const id of this.finished) {
      if (!incoming.has(id)) this.finished.delete(id)
    }
    for (const [id, lesson] of this.lessons) {
      if (incoming.has(id)) {
        void lesson.start()
        continue
      }
      lesson.stop()
      this.lessons.delete(id)
      lesson.emit('lesson', '下课')
    }
    for (const item of active) {
      const id = String(item.lessonId)
      if (this.lessons.has(id) || this.finished.has(id)) continue
      const lesson = new Lesson(item, this.session, this.settings, this.listener.activity, () => {
        this.finished.add(id)
        this.lessons.delete(id)
        this.reportStatus('ready')
      })
      this.lessons.set(id, lesson)
      lesson.emit('lesson', '开始监听')
      void lesson.start()
    }
  }
}

class Lesson {
  readonly name: string
  private stopped = false
  private signingIn = false
  private auth?: string
  private bearer?: string
  private socket?: UniNamespace.SocketTask
  private reconnect?: Timer
  private watchdog?: Timer
  private lastFrame = 0
  private reconnectDelay = 1000
  private problems = new Map<string, Problem>()
  private loading = new Map<string, Promise<void>>()
  private notified = new Set<string>()
  private settled = new Set<string>()
  private attempts = new Map<string, number>()
  private pending = new Map<string, Timer>()
  private submitting = new Set<string>()
  private locked = new Set<string>()
  private lastUnlocked = new Set<string>()
  private openedAt = new Map<string, number>()
  private lastCall = 0

  constructor(
    private item: ActiveLesson,
    private session: Session,
    private settings: () => Settings,
    private activity: (event: Activity) => void,
    private finished: () => void,
  ) {
    this.name = item.courseName || '雨课堂课程'
  }

  emit(kind: EventKind, title: string, detail?: string) {
    this.activity({ kind, title, lesson: this.name, detail, time: Date.now() })
  }

  async start() {
    if (this.stopped || this.signingIn || this.auth) return
    this.signingIn = true
    try {
      const { data, header } = await classroomRequest<{ lessonToken?: string }>(this.session, '/api/v3/lesson/checkin', {
        method: 'POST',
        data: { source: 21, lessonId: this.item.lessonId },
      })
      if (this.stopped) return
      this.auth = data?.data?.lessonToken
      this.bearer = headerValues(header, 'Set-Auth')[0]
      if (!this.auth) {
        this.emit('signin', '签到失败', data?.msg || '雨课堂未返回签到结果')
        return
      }
      this.emit('signin', '签到成功')
      this.connect()
    } catch {
      if (!this.stopped) this.emit('signin', '签到失败', '网络暂不可用，稍后重试。')
    } finally {
      this.signingIn = false
    }
  }

  resume() {
    if (!this.auth || this.stopped) return
    if (this.socket && Date.now() - this.lastFrame < 75_000) return
    if (this.socket) this.socket.close({})
    this.connect()
  }

  stop() {
    this.stopped = true
    clearTimeout(this.reconnect)
    clearTimeout(this.watchdog)
    this.socket?.close({})
    this.socket = undefined
    this.clearPending()
  }

  updateAnswering() {
    if (!this.settings().autoAnswer) {
      this.clearPending()
      return
    }
    for (const id of this.lastUnlocked) {
      const problem = this.problems.get(id)
      if (problem) this.consider(problem, Date.now())
    }
  }

  private clearPending() {
    for (const timer of this.pending.values()) clearTimeout(timer)
    this.pending.clear()
  }

  private connect() {
    clearTimeout(this.reconnect)
    clearTimeout(this.watchdog)
    if (this.stopped || !this.auth) return
    const socket = uni.connectSocket({
      url: `wss://${this.session.domain}/wsapp/`,
      header: { ...sessionHeaders(this.session), ...this.authHeader() },
      fail: () => Promise.resolve().then(() => disconnected()),
    })
    this.socket = socket
    const isCurrent = () => !this.stopped && this.socket === socket
    const disconnected = () => {
      if (!isCurrent()) return
      this.socket = undefined
      clearTimeout(this.watchdog)
      socket.close({})
      this.reconnect = setTimeout(() => this.connect(), this.reconnectDelay)
      this.reconnectDelay = Math.min(15_000, this.reconnectDelay * 2)
    }
    const refreshWatchdog = () => {
      this.lastFrame = Date.now()
      clearTimeout(this.watchdog)
      this.watchdog = setTimeout(disconnected, 75_000)
    }
    refreshWatchdog()
    socket.onOpen(() => {
      if (!isCurrent()) return
      socket.send({
        data: JSON.stringify({
          op: 'hello', userid: this.session.id, role: 'student', auth: this.auth, lessonid: this.item.lessonId,
        }),
        fail: disconnected,
      })
    })
    socket.onMessage(({ data }) => {
      if (!isCurrent()) return
      refreshWatchdog()
      this.reconnectDelay = 1000
      const frame = parseFrame<Frame>(data)
      if (frame) void this.handle(frame, Date.now())
    })
    socket.onError(disconnected)
    socket.onClose(disconnected)
  }

  private authHeader() {
    return this.bearer ? { Authorization: `Bearer ${this.bearer}` } : {}
  }

  private async handle(frame: Frame, received: number) {
    if (frame.op === 'lessonfinished') {
      this.stop()
      this.emit('lesson', '下课')
      this.finished()
      return
    }
    if (frame.op === 'callpaused' && frame.name === this.session.name && received - this.lastCall > 5000) {
      this.lastCall = received
      this.emit('call', '你被点名了')
    }
    const reference = frame.problem
    const rawId = reference?.prob ?? reference?.sid
    if (frame.op === 'lockproblem' && rawId != null) {
      this.lastUnlocked.delete(String(rawId))
      for (const alias of [reference?.prob, reference?.sid]) {
        if (alias != null) this.locked.add(String(alias))
      }
      const problem = this.findProblem(reference)
      if (problem) this.finishProblem(String(problem.problemId))
    }
    if (Array.isArray(frame.unlockedproblem)) {
      this.lastUnlocked = new Set(frame.unlockedproblem.map(String))
    }
    if (frame.op === 'unlockproblem' && rawId != null) {
      this.lastUnlocked.add(String(rawId))
      const known = this.findProblem(reference)
      this.notifyProblem(String(rawId), known)
      if (!known) await this.loadPresentation(reference?.pres ?? frame.presentation)
      const problem = this.findProblem(reference)
      if (problem) {
        this.notified.add(String(problem.problemId))
        this.consider(problem, received, reference?.limit)
      }
    }
    if (frame.op === 'hello') {
      const timeline = Array.isArray(frame.timeline) ? frame.timeline : []
      const presentations = new Set([frame.presentation, ...timeline.filter(slide => slide?.type === 'slide').map(slide => slide.pres)])
      await Promise.all(Array.from(presentations, id => this.loadPresentation(id)))
    } else if (['presentationupdated', 'presentationcreated', 'showpresentation'].includes(frame.op ?? '')) {
      await this.loadPresentation(frame.presentation)
    }
    if (!Array.isArray(frame.unlockedproblem)) return
    await Promise.all(frame.unlockedproblem.map(async raw => {
      const id = String(raw)
      let problem = this.problems.get(id)
      if (problem && (this.settled.has(String(problem.problemId)) || this.pending.has(String(problem.problemId)))) return
      if (frame.op !== 'hello' || !problem) {
        await this.loadPresentation(problem?.presentation ?? frame.presentation)
        problem = this.problems.get(id)
      }
      if (!this.stopped && problem && !this.locked.has(id)) {
        this.notifyProblem(id, problem)
        this.consider(problem, received)
      }
    }))
  }

  private notifyProblem(id: string, problem?: Problem) {
    const key = String(problem?.problemId ?? id)
    if (this.notified.has(id) || this.notified.has(key)) return
    this.notified.add(id)
    this.notified.add(key)
    this.emit('problem', '收到题目')
  }

  private findProblem(reference?: Frame['problem']) {
    return this.problems.get(String(reference?.prob)) ?? this.problems.get(String(reference?.sid))
  }

  private loadPresentation(presentation?: Id): Promise<void> {
    if (this.stopped || presentation == null) return Promise.resolve()
    const key = String(presentation)
    const current = this.loading.get(key)
    if (current) return current
    const path = `/api/v3/lesson/presentation/fetch?presentation_id=${encodeURIComponent(key)}`
    const loading = classroomRequest<{ slides?: { id?: Id; cover?: string; problem?: Problem }[] }>(this.session, path, {
      header: this.authHeader(), timeout: 4000,
    }).then(({ data }) => {
      const slides = data?.data?.slides
      if (this.stopped || !Array.isArray(slides)) return
      for (const slide of slides) {
        if (slide?.problem?.problemId == null) continue
        const problem = { ...slide.problem, cover: slide.cover, presentation }
        const id = String(problem.problemId)
        this.problems.set(id, problem)
        if (slide.id != null) this.problems.set(String(slide.id), problem)
        if (problem.result != null || this.locked.has(id) || this.locked.has(String(slide.id))) this.finishProblem(id)
      }
    }).catch(() => {
      // The next classroom frame can retry this presentation.
    }).finally(() => this.loading.delete(key))
    this.loading.set(key, loading)
    return loading
  }

  private consider(problem: Problem, received: number, frameLimit?: number | string) {
    const id = String(problem.problemId)
    if (this.stopped) return
    if (!this.openedAt.has(id)) this.openedAt.set(id, received)
    if (!this.settings().autoAnswer || ![1, 2, 3, 5].includes(problem.problemType) ||
      this.settled.has(id) || this.pending.has(id) || this.submitting.has(id) || (this.attempts.get(id) ?? 0) >= 3) return

    const limit = Number(problem.limit) || Number(frameLimit) || 0
    const sent = Number(problem.sendTime) || this.openedAt.get(id) || received
    const deadline = limit > 0 ? sent + limit * 1000 : Infinity
    if (Date.now() >= deadline) return
    const submitAt = limit > 0 ? sent + limit * 500 : Date.now() + 120_000
    const keys = orderedAiKeys()
    let answer: Answer | undefined
    let aiFailureReported = false

    const reportAiFailure = () => {
      if (aiFailureReported || !keys.length) return
      aiFailureReported = true
      this.emit('problem', 'AI 未能作答', '将使用备用答案。')
    }

    const submit = (timer: Timer) => {
      if (this.pending.get(id) !== timer) return
      clearTimeout(timer)
      this.pending.delete(id)
      if (this.stopped || !this.settings().autoAnswer || Date.now() >= deadline) return
      if (!answer) reportAiFailure()
      const result = answer ?? fallbackAnswer(problem)
      if (result) void this.submit(problem, result)
      else {
        this.finishProblem(id)
        this.emit('problem', '答题失败', '题目缺少可用选项。')
      }
    }
    const delay = limit <= 0 && !keys.length ? 0 : Math.max(0, submitAt - Date.now())
    const timer = setTimeout(() => submit(timer), delay)
    this.pending.set(id, timer)
    if (keys.length && delay > 0) {
      void aiAnswer(problem, keys, submitAt).then(result => {
        if (this.pending.get(id) !== timer) return
        answer = result
        if (!result) reportAiFailure()
        if (limit <= 0) submit(timer)
      })
    }
  }

  private finishProblem(id: string) {
    this.settled.add(id)
    clearTimeout(this.pending.get(id))
    this.pending.delete(id)
  }

  private async submit(problem: Problem, answer: Answer) {
    const id = String(problem.problemId)
    this.submitting.add(id)
    let ok = false
    let message = ''
    try {
      const { data } = await classroomRequest(this.session, '/api/v3/lesson/problem/answer', {
        method: 'POST',
        header: this.authHeader(),
        timeout: 8000,
        data: {
          problemId: problem.problemId,
          problemType: problem.problemType,
          dt: Date.now(),
          result: problem.problemType === 5 ? { content: answer.value, pics: [{ pic: '', thumb: '' }] } : answer.value,
        },
      })
      ok = data?.code === 0
      message = data?.msg || ''
    } catch {
      message = '网络暂不可用，提交状态未知。'
    } finally {
      this.submitting.delete(id)
    }
    if (this.stopped) return
    if (ok || terminalMessages.has(message)) this.finishProblem(id)
    else this.attempts.set(id, (this.attempts.get(id) ?? 0) + 1)
    if (ok) {
      const source = { ai: 'AI', random: '随机', blank: '空答' }[answer.source]
      const value = Array.isArray(answer.value) ? answer.value.join('、') : answer.value.trim()
      this.emit('problem', '已提交答案', value ? `${source} · ${value}` : source)
    } else if (!terminalMessages.has(message)) {
      this.emit('problem', '提交答题失败', message || '雨课堂未确认提交。')
    }
  }
}
