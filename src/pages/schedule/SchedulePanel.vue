<template>
  <view class="schedule-panel">
    <view class="toolbar" @touchstart="startHeaderSwipe" @touchend="endHeaderSwipe" @touchcancel="cancelHeaderSwipe">
      <button v-if="embedded" class="button back" aria-label="返回功能" @click="emit('close')">‹ 功能</button>
      <text class="heading">课表</text>
      <button class="button secondary" :disabled="!!busy" @click="runImport(true)">导入考试</button>
    </view>

    <scroll-view scroll-y class="schedule-scroll" :scroll-into-view="scrollTarget" scroll-with-animation>
      <view class="page">
        <view v-if="busy || status.length" class="status" role="status">
          <text v-if="busy">{{ busy === 'exams' ? '正在刷新考试安排…' : '正在从教务在线导入…' }}</text>
          <template v-else>
            <text v-for="message in status" :key="message">{{ message }}</text>
            <button v-if="importAvailable && schoolAccount && !cache.courses" class="button secondary retry" @click="runImport(false)">
              重试课表导入
            </button>
          </template>
        </view>
        <view v-if="importAvailable && !schoolAccount" class="status account-notice">
          <text>填写校园账号后自动导入课表。</text>
          <button class="button secondary" @click="openAccountSettings('school')">设置校园账号</button>
        </view>

        <view class="week-panel">
          <view class="week-controls">
            <button class="button week-arrow" aria-label="上一周" @click="moveWeek(-7)">‹</button>
            <view class="week-range">
              <text class="range">{{ weekStart.slice(5) }} 至 {{ weekEnd.slice(5) }}</text>
              <text class="supporting">{{ cache.courses?.term || weekStart.slice(0, 4) + ' 年' }}{{ weekStart === currentMonday ? ' · 本周' : '' }}</text>
            </view>
            <button class="button week-arrow" aria-label="下一周" @click="moveWeek(7)">›</button>
          </view>
          <view class="course-actions">
            <button class="button primary" @click="editCourse()">添加单节课</button>
            <button v-if="weekStart !== currentMonday" class="button secondary" @click="changeWeek(currentMonday)">回到本周</button>
          </view>
        </view>

        <view v-if="draft" id="schedule-editor" class="editor">
          <text class="section-title">{{ draft.id ? '编辑单节课' : '添加单节课' }}</text>
          <view class="field">
            <text>课程名称</text>
            <input v-model="draft.title" aria-label="课程名称" maxlength="80" placeholder="填写课程名称" />
          </view>
          <view class="field">
            <text>日期</text>
            <picker mode="date" :value="draft.date" @change="draft.date = String($event.detail.value)">
              <view class="picker-value">{{ draft.date }}</view>
            </picker>
          </view>
          <view class="time-fields">
            <view class="field">
              <text>开始时间</text>
              <picker mode="time" :value="draft.start" @change="draft.start = String($event.detail.value)">
                <view class="picker-value">{{ draft.start }}</view>
              </picker>
            </view>
            <view class="field">
              <text>结束时间</text>
              <picker mode="time" :value="draft.end" @change="draft.end = String($event.detail.value)">
                <view class="picker-value">{{ draft.end }}</view>
              </picker>
            </view>
          </view>
          <view class="field">
            <text>地点（选填）</text>
            <input v-model="draft.place" aria-label="地点" maxlength="80" placeholder="填写教室或地点" />
          </view>
          <text v-if="formError" class="form-error" role="status">{{ formError }}</text>
          <view class="course-actions">
            <button class="button primary" @click="saveCourse">保存</button>
            <button class="button secondary" @click="draft = null">取消</button>
            <button v-if="draft.id" class="button danger" @click="removeCourse(draft.id)">删除</button>
          </view>
        </view>

        <view v-if="selectedCourses.length" id="schedule-courses" class="editor">
          <view class="course-choice-heading">
            <text class="section-title">同一时段的课程</text>
            <button class="button secondary" @click="selectedBlock = []">关闭</button>
          </view>
          <button v-for="entry in selectedCourses" :key="entry.id" class="button course-choice" @click="showCourse(entry)">
            {{ entry.exam ? '考试 · ' : '' }}{{ entry.title }} · {{ entry.start }}–{{ entry.end }}
          </button>
        </view>

        <view class="timetable" aria-label="整周课表">
          <view class="grid-head">
            <text class="slot-heading">节次</text>
            <view v-for="day in week.days" :key="day.date" class="weekday" :class="{ 'is-today': day.date === today }">
              <text>{{ day.label }}</text>
              <text class="day-date">{{ day.date.slice(5) }}</text>
            </view>
          </view>
          <view class="grid-body">
            <view class="periods grid-column">
              <text v-for="row in week.rows" :key="row" class="period">{{ row }}</text>
            </view>
            <view v-for="day in week.days" :key="day.date" class="grid-column day-column">
              <view v-for="(row, index) in week.rows" :key="row" class="grid-cell" :style="{ gridRow: index + 1 }" />
              <button
                v-for="block in day.blocks" :key="block.entries[0].id"
                class="course-card"
                :class="{ 'exam-card': block.primary.exam, 'custom-course': isCustom(block.primary), 'single-row': block.first === block.last }"
                :style="{ gridRow: (block.first - week.offset + 1) + ' / ' + (block.last - week.offset + 2) }"
                :aria-label="block.entries.map(entry => entry.exam ? '考试 ' + entry.title : entry.title).join('、')"
                @click="openBlock(block.entries)"
              >
                <text class="course-name">{{ block.primary.exam ? '考试 ' : '' }}{{ block.primary.title }}</text>
                <text v-if="block.entries.length > 1" class="course-place">另有 {{ block.entries.length - 1 }} 项</text>
                <text v-else-if="block.primary.exam || isCustom(block.primary)" class="course-place">{{ block.primary.start }}</text>
                <text v-else-if="block.primary.place" class="course-place">{{ block.primary.place }}</text>
              </button>
            </view>
          </view>
        </view>
        <text v-if="!week.hasEntries && (busy !== 'initial' || cache.courses)" class="empty">本周没有已保存的安排</text>

        <view v-if="cache.exams?.entries.length" class="exams">
          <text class="section-title">考试安排</text>
          <text class="supporting exam-term">{{ cache.exams.term }}</text>
          <view v-for="exam in cache.exams.entries" :key="exam.id" class="entry exam">
            <view class="entry-info">
              <text class="entry-title">{{ exam.title }}</text>
              <text class="supporting">{{ exam.date }} · {{ exam.start }}–{{ exam.end }}</text>
              <text v-if="exam.place || exam.seat" class="supporting">
                {{ [exam.place, exam.seat && '座位 ' + exam.seat].filter(Boolean).join(' · ') }}
              </text>
            </view>
          </view>
        </view>
      </view>
    </scroll-view>
  </view>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { credentialRevision, openAccountSettings, readCredential } from '@/features/credentials'
import { schoolTimestamp } from '@/features/school-calendar'
import {
  examEndTime, mondayOf, offsetDate, ordered, schoolDate, schoolPeriods, validClock, type ScheduleEntry,
} from '@/features/schedule/academic'
import {
  canImportAcademicSchedule, importAcademicSchedule, readAcademicCache, readCustomCourses, writeCustomCourses,
  type AcademicCache,
} from '@/features/schedule/storage'

const props = defineProps<{ embedded?: boolean }>()
const emit = defineEmits<{ close: [] }>()
const today = ref(schoolDate())
const currentMonday = computed(() => mondayOf(today.value))
const weekStart = ref(currentMonday.value)
const weekEnd = computed(() => offsetDate(weekStart.value, 6))
const weekdays = ['周一', '周二', '周三', '周四', '周五', '周六', '周日']
const customCourses = ref<ScheduleEntry[]>([])
const cache = ref<AcademicCache>({})
const draft = ref<ScheduleEntry | null>(null)
const formError = ref('')
const status = ref<string[]>([])
const busy = ref<'' | 'initial' | 'exams'>('')
const importAvailable = ref(false)
const schoolAccount = ref('')
const scrollTarget = ref('')
const selectedBlock = ref<TimetableEntry[]>([])
let headerTouch: { clientX: number; clientY: number } | undefined
let examExpiryTimer: ReturnType<typeof setTimeout> | undefined

type TimetableEntry = ScheduleEntry & { exam?: true }

interface CourseBlock {
  first: number
  last: number
  primary: TimetableEntry
  entries: TimetableEntry[]
}

const exams = computed(() => cache.value.exams?.entries ?? [])
const selectedCourses = computed(() => {
  const examIds = new Set(exams.value.map(exam => exam.id))
  return selectedBlock.value.filter(entry => !entry.exam || examIds.has(entry.id))
})
const nextExamEnd = computed(() => Math.min(...exams.value.map(exam => examEndTime(exam) ?? Infinity)))

const week = computed(() => {
  const entries = ordered<TimetableEntry>([
    ...(cache.value.courses?.entries ?? []),
    ...customCourses.value,
    ...exams.value.map(entry => ({ ...entry, exam: true as const })),
  ])
  let startsEarly = false
  let endsLate = false
  let hasEntries = false
  const days = weekdays.map((label, index) => {
    const date = offsetDate(weekStart.value, index)
    const blocks: CourseBlock[] = []
    for (const entry of entries.filter(item => item.date === date)) {
      const early = entry.start < schoolPeriods[0][0]
      const late = entry.end > schoolPeriods[schoolPeriods.length - 1][1]
      const startSlot = schoolPeriods.findIndex(([, end]) => entry.start < end)
      const first = early ? 0 : startSlot < 0 ? schoolPeriods.length + 1 : startSlot + 1
      const endSlot = schoolPeriods.filter(([start]) => start < entry.end).length
      const last = late ? schoolPeriods.length + 1 : Math.max(first, endSlot)
      startsEarly ||= early
      endsLate ||= late
      hasEntries = true
      const previous = blocks[blocks.length - 1]
      if (previous && first <= previous.last) {
        previous.last = Math.max(previous.last, last)
        if (entry.exam && !previous.primary.exam) previous.primary = entry
        previous.entries.push(entry)
      } else {
        blocks.push({ first, last, primary: entry, entries: [entry] })
      }
    }
    return { date, label, blocks }
  })
  const rows = schoolPeriods.map((_, index) => String(index + 1))
  if (startsEarly) rows.unshift('早')
  if (endsLate) rows.push('晚')
  return { days, rows, hasEntries, offset: startsEarly ? 0 : 1 }
})

function startHeaderSwipe(event: TouchEvent) {
  headerTouch = event.touches.length === 1 ? event.touches[0] : undefined
}

function cancelHeaderSwipe() {
  headerTouch = undefined
}

function endHeaderSwipe(event: TouchEvent) {
  const from = headerTouch
  const to = event.changedTouches[0]
  headerTouch = undefined
  if (props.embedded && from && to && to.clientY - from.clientY > 52
    && Math.abs(to.clientX - from.clientX) < (to.clientY - from.clientY) * .7) {
    emit('close')
  }
}

function isCustom(entry: ScheduleEntry) {
  return entry.id.startsWith('custom:')
}

function openBlock(entries: TimetableEntry[]) {
  if (entries.length === 1) {
    showCourse(entries[0])
    return
  }
  selectedBlock.value = entries
  void scrollTo('schedule-courses')
}

function showCourse(entry: TimetableEntry) {
  if (isCustom(entry)) {
    editCourse(entry)
    return
  }
  const details = [
    entry.date, (entry.periods ? entry.periods + ' · ' : '') + entry.start + '–' + entry.end,
    entry.place, entry.exam && entry.seat ? '座位 ' + entry.seat : '',
  ]
  const title = entry.exam ? '考试 · ' + entry.title : entry.title
  uni.showModal({ title, content: details.filter(Boolean).join('\n'), showCancel: false })
}

function showError(error: unknown, fallback: string) {
  status.value = [error instanceof Error ? error.message : fallback]
}

async function sync(examsOnly: boolean) {
  if (busy.value) return
  if (!importAvailable.value) {
    if (examsOnly) status.value = ['请在 Android App 中导入考试安排。']
    return
  }
  const revision = credentialRevision('school')
  const credential = readCredential('school')
  if (!credential?.account || !credential.secret) {
    if (examsOnly) openAccountSettings('school')
    return
  }
  if (!examsOnly && cache.value.courses && cache.value.exams) return

  status.value = []
  busy.value = examsOnly ? 'exams' : 'initial'
  try {
    const issues = await importAcademicSchedule(credential, examsOnly)
    if (revision !== credentialRevision('school')) return
    cache.value = readAcademicCache(credential.account)
    status.value = issues
    if (examsOnly && !issues.length) {
      const count = cache.value.exams?.entries.length ?? 0
      status.value = [count ? `已更新 ${count} 场考试。` : '暂无未结束的考试。']
    }
  } finally {
    busy.value = ''
  }
}

function runImport(examsOnly: boolean) {
  void sync(examsOnly).catch(error => showError(error, examsOnly ? '考试导入失败，请稍后重试。' : '课表导入失败，请稍后重试。'))
}

function resume() {
  const wasCurrentWeek = weekStart.value === currentMonday.value
  today.value = schoolDate()
  if (wasCurrentWeek) weekStart.value = currentMonday.value
  try {
    importAvailable.value = canImportAcademicSchedule()
    customCourses.value = readCustomCourses()
    let account = ''
    try {
      account = readCredential('school')?.account ?? ''
    } catch (error) {
      schoolAccount.value = ''
      throw error
    }
    if (account !== schoolAccount.value) status.value = []
    schoolAccount.value = account
    cache.value = readAcademicCache(account)
    runImport(false)
  } catch (error) {
    cache.value = {}
    showError(error, '无法读取本机课表。')
  }
}

onMounted(resume)
onBeforeUnmount(() => clearTimeout(examExpiryTimer))
defineExpose({ resume })

function scheduleExamExpiry(deadline: number) {
  clearTimeout(examExpiryTimer)
  if (!Number.isFinite(deadline)) return
  examExpiryTimer = setTimeout(() => {
    if (Date.now() < deadline) {
      scheduleExamExpiry(deadline)
      return
    }
    try {
      cache.value = readAcademicCache(schoolAccount.value)
    } catch (error) {
      showError(error, '无法读取本机考试安排。')
    }
  }, Math.max(0, Math.min(deadline - Date.now(), 2_147_483_647)))
}

watch(nextExamEnd, scheduleExamExpiry)

function moveWeek(days: number) {
  changeWeek(offsetDate(weekStart.value, days))
}

function changeWeek(monday: string) {
  weekStart.value = monday
  selectedBlock.value = []
}

async function scrollTo(element: string) {
  scrollTarget.value = ''
  await nextTick()
  scrollTarget.value = element
}

function editCourse(entry?: ScheduleEntry) {
  selectedBlock.value = []
  formError.value = ''
  draft.value = entry ? { ...entry } : {
    id: '', title: '', place: '', start: '08:00', end: '08:45',
    date: weekStart.value === currentMonday.value ? today.value : weekStart.value,
  }
  void scrollTo('schedule-editor')
}

function saveCourse() {
  if (!draft.value) return
  const entry = { ...draft.value, title: draft.value.title.trim(), place: draft.value.place.trim() }
  if (!entry.title || !/^\d{4}-\d{2}-\d{2}$/.test(entry.date) || schoolTimestamp(entry.date) === undefined) {
    formError.value = '请填写课程名称和有效日期。'
    return
  }
  if (!validClock(entry.start) || !validClock(entry.end) || entry.start >= entry.end) {
    formError.value = '结束时间须晚于开始时间。'
    return
  }
  if (!entry.id) entry.id = 'custom:' + Date.now() + '-' + Math.random().toString(36).slice(2)
  try {
    const remaining = readCustomCourses().filter(course => course.id !== entry.id)
    customCourses.value = writeCustomCourses([...remaining, entry])
    weekStart.value = mondayOf(entry.date)
    draft.value = null
  } catch {
    formError.value = '课程未能保存，请重试。'
  }
}

function removeCourse(id: string) {
  uni.showModal({
    title: '删除这节课？',
    confirmText: '删除',
    success(result) {
      if (!result.confirm) return
      try {
        customCourses.value = writeCustomCourses(readCustomCourses().filter(course => course.id !== id))
        draft.value = null
      } catch {
        formError.value = '课程未能删除，请重试。'
      }
    },
  })
}
</script>

<style scoped>
.schedule-panel { height: 100%; display: flex; flex-direction: column; background: #f7faf8; color: #182b23; }
.schedule-scroll { flex: 1; min-height: 0; height: 0; }
.page { box-sizing: border-box; max-width: 850px; margin: 0 auto; padding: 12px 10px 30px; }
.toolbar, .week-controls, .course-actions, .entry, .account-notice, .course-choice-heading { display: flex; align-items: center; gap: 10px; }
.toolbar, .week-controls, .account-notice { justify-content: space-between; }
.toolbar { box-sizing: border-box; width: 100%; max-width: 850px; margin: 0 auto; padding: 8px 12px; border-bottom: 1px solid #dbe9df; touch-action: none; }
.heading, .section-title, .supporting, .range, .entry-title, .form-error, .status text { display: block; }
.heading { flex: 1; font-size: 21px; font-weight: 700; }
.section-title { font-size: 17px; font-weight: 700; }
.supporting { margin-top: 4px; color: #50675c; font-size: 13px; line-height: 1.45; }
.button { flex: none; margin: 0; padding: 0 13px; border: 0; border-radius: 9px; font-size: 14px; line-height: 40px; }
.button::after { border: 0; }
.primary { background: #007567; color: #fff; }
.secondary { background: #e4f2ea; color: #176647; }
.back { padding: 0 9px 0 0; border-right: 1px solid #dbe9df; border-radius: 0; background: transparent; color: #176647; }
.button[disabled] { opacity: .6; }
.status { margin-bottom: 12px; padding: 10px 12px; border-radius: 9px; background: #eef3ef; color: #425a4d; font-size: 13px; line-height: 1.55; }
.status text + text { margin-top: 4px; }
.retry { margin-top: 8px; }
.week-panel, .editor { margin-bottom: 12px; padding: 11px; border: 1px solid #dbe9df; border-radius: 12px; background: #fff; }
.week-range { text-align: center; }
.range { font-size: 17px; font-weight: 650; }
.week-arrow { width: 38px; padding: 0; background: #eef6f0; color: #176647; font-size: 24px; }
.course-actions { flex-wrap: wrap; margin-top: 9px; }
.timetable { --slot-height: 34px; overflow: hidden; border: 1px solid #dbe9df; border-radius: 12px; background: #fff; }
@supports (height: clamp(34px, calc((100vh - 260px) / 12), 58px)) {
  .timetable { --slot-height: clamp(34px, calc((100vh - var(--window-top, 0px) - var(--window-bottom, 0px) - 260px) / 12), 58px); }
}
.grid-head, .grid-body { display: grid; grid-template-columns: 30px repeat(7, minmax(0, 1fr)); }
.grid-head { align-items: stretch; border-bottom: 1px solid #dbe9df; background: #edf4ef; }
.slot-heading, .period, .weekday { min-width: 0; color: #3e5c4e; text-align: center; }
.slot-heading { display: grid; place-items: center; font-size: 10px; }
.weekday { padding: 6px 0 5px; font-size: 12px; font-weight: 650; }
.weekday text { display: block; }
.day-date { margin-top: 2px; font-size: 10px; font-weight: 400; white-space: nowrap; }
.weekday.is-today { background: #cae9de; color: #095947; }
.grid-column { display: grid; grid-template-columns: minmax(0, 1fr); grid-auto-rows: var(--slot-height); min-width: 0; }
.periods { background: #f1f6f2; }
.period { display: grid; place-items: center; border-bottom: 1px solid #edf2ee; font-size: 12px; }
.day-column { border-left: 1px solid #edf2ee; }
.grid-cell { grid-column: 1; border-bottom: 1px solid #edf2ee; }
.course-card { z-index: 1; grid-column: 1; min-width: 0; margin: 2px 1px; overflow: hidden; padding: 4px 2px; border: 0; border-radius: 5px; background: #d8f0e5; color: #14553d; line-height: 1.23; text-align: left; }
.course-card::after { border: 0; }
.course-card.custom-course { background: #e7e9f8; color: #3d4780; }
.course-card.exam-card { border-left: 2px solid #b77732; background: #faebd6; color: #77491d; }
.course-name, .course-place { display: -webkit-box; overflow: hidden; -webkit-box-orient: vertical; overflow-wrap: anywhere; }
.course-name { -webkit-line-clamp: 3; font-size: 11px; font-size: clamp(10px, 2.8vw, 13px); font-weight: 650; }
.course-place { -webkit-line-clamp: 2; margin-top: 3px; font-size: 10px; font-size: clamp(9px, 2.4vw, 11px); }
.single-row .course-name, .single-row .course-place { -webkit-line-clamp: 1; }
.course-choice-heading { justify-content: space-between; }
.course-choice { width: 100%; margin-top: 6px; overflow-wrap: anywhere; background: #edf6ef; color: #14553d; line-height: 1.35; padding: 10px; text-align: left; }
.entry { margin-top: 7px; padding: 11px 12px; border-left: 3px solid #71aa92; border-radius: 8px; background: #edf6ef; }
.entry-info { min-width: 0; flex: 1; }
.entry-title { font-size: 15px; font-weight: 650; overflow-wrap: anywhere; }
.danger { background: transparent; }
.danger, .form-error { color: #ab3d31; }
.empty { display: block; padding: 17px 0; color: #50675c; font-size: 14px; text-align: center; }
.exams { margin-top: 23px; }
.exam { border-left-color: #bc8142; background: #faf2e7; }
.exam-term { margin-bottom: 9px; }
.field { margin-top: 11px; color: #425a4d; font-size: 13px; }
.field input, .picker-value { box-sizing: border-box; height: 41px; margin-top: 5px; padding: 0 10px; border: 1px solid #dbe9df; border-radius: 8px; color: #182b23; font-size: 15px; line-height: 39px; }
.time-fields { display: flex; gap: 10px; }
.time-fields .field { min-width: 0; flex: 1; }
.form-error { margin-top: 9px; font-size: 13px; }
</style>
