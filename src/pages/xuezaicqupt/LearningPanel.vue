<template>
  <view class="page" :class="{ 'homework-page': homeworkOnly }">
    <navigator v-if="!homeworkOnly && !activeHomework" class="sports-link" url="/pages/zhihuitiyu/index"
      hover-class="sports-link-hover">智慧体育 ›</navigator>

    <view v-if="!available" class="card">
      <text v-if="homeworkOnly" class="heading">学在重邮</text>
      <text class="message">{{ homeworkOnly ? '请在 Android App 中登录并查看作业。' : '请在 Android App 中登录学在重邮。' }}</text>
    </view>

    <template v-else>
      <view v-if="!activeHomework && (!summaryOnly || !profile || loading || error)" class="card">
        <view v-if="homeworkOnly || profile" class="account">
          <view>
            <text class="heading">{{ homeworkOnly ? '学在重邮' : profile?.name || '我的学在重邮' }}</text>
            <text v-if="homeworkOnly && profile?.name" class="record-time">{{ profile.name }}</text>
          </view>
          <button v-if="profile" class="secondary small" :disabled="loading" @click="refresh()">刷新</button>
        </view>
        <text v-if="loading" class="message" role="status">{{ profile ? '正在读取学在重邮…' : '正在使用个人页的账号登录…' }}</text>
        <text v-else-if="error" class="message" role="status">{{ error }}</text>
        <view v-if="!profile && !loading">
          <button class="primary" @click="openAccountSettings('school')">在个人页设置校园账号</button>
          <button v-if="savedLogin" class="secondary" @click="refresh(true)">重新登录</button>
          <!-- #ifdef APP-PLUS -->
          <navigator v-if="error" class="secondary vpn-link" :url="campusVpnPortalPage">打开校园 VPN 网页门户</navigator>
          <!-- #endif -->
        </view>
      </view>

      <template v-if="profile">
        <view v-if="!homeworkOnly && !activeHomework" class="tabs" aria-label="学在重邮栏目">
          <button :class="{ selected: tab === 'courses' }" @click="showTab('courses')">本学期课程</button>
          <button :class="{ selected: tab === 'todos' }" @click="showTab('todos')">待办事项</button>
          <button :class="{ selected: tab === 'current' }" @click="showTab('current')">当前签到</button>
        </view>

        <HomeworkPanel v-if="activeHomework" :item="activeHomework" :user-id="profile.id"
          @close="activeHomework = undefined" @submitted="refreshTab" @session-expired="handleSessionError(new LearningSignInRequired())" />

        <template v-else-if="tab === 'courses'">
          <view v-if="loading || (semester && !error)" class="card">
            <text class="heading">缺勤记录</text>
            <text v-if="loading || absences.loading" class="message" role="status">正在读取缺勤记录…</text>
            <view v-else-if="absences.error">
              <text class="message" role="status">{{ absences.error }}</text>
              <button class="secondary small" @click="refreshAbsences">重试</button>
            </view>
            <text v-else-if="!absences.items.length" class="message">本学期暂无缺勤记录。</text>
            <view v-for="record in absences.items" :key="record.key" class="record">
              <view>
                <text>{{ record.course }}</text>
                <text class="record-time">{{ record.title }}{{ record.time ? ' · ' + displayTime(record.time) : '' }}</text>
              </view>
            </view>
          </view>
          <view class="card">
            <text v-if="semester" class="term">{{ semester.name }}</text>
            <text v-if="!loading && !error && !semester" class="message">学校平台暂未标记当前学期。</text>
            <text v-else-if="!loading && !error && !courses.length" class="message">本学期暂无课程。</text>
            <view v-for="course in courses" :key="course.id" class="record">
              <text>{{ course.name }}</text>
            </view>
          </view>
        </template>

        <view v-else-if="tab === 'todos'" v-show="!summaryOnly || loading || todos.loading || todos.error || !todos.items.length" class="card">
          <text v-if="homeworkOnly && semester" class="term">{{ semester.name }}</text>
          <text v-if="loading || todos.loading" class="message" role="status">{{ homeworkOnly ? '正在读取学在重邮作业…' : '正在读取待办事项…' }}</text>
          <view v-else-if="todos.error">
            <text class="message" role="status">{{ todos.error }}</text>
            <button class="secondary small" @click="refreshTab">重试</button>
          </view>
          <text v-else-if="homeworkOnly && !semester && !error" class="message">学校平台暂未标记当前学期。</text>
          <text v-else-if="!error && !todos.items.length" class="message">{{ homeworkOnly ? '学在重邮本学期暂无待交作业。' : '暂无待办事项。' }}</text>
          <template v-if="!summaryOnly">
            <view v-for="item in todos.items" :key="item.key" class="record">
              <view>
                <text>{{ item.title }}</text>
                <text v-if="item.course" class="record-time">{{ item.course }}</text>
                <text v-if="item.deadline" class="record-time">截止 {{ displayTime(item.deadline) }}</text>
              </view>
              <button v-if="canOpenHomework(item)" class="secondary small homework-link" @click="openHomework(item)">交作业 ›</button>
            </view>
          </template>
        </view>

        <view v-else class="card">
          <text v-if="loading || current.loading" class="message" role="status">正在读取当前签到…</text>
          <view v-else-if="current.error">
            <text class="message" role="status">{{ current.error }}</text>
            <button class="secondary small" @click="refreshTab">重试</button>
          </view>
          <text v-else-if="!current.items.length" class="message">目前没有进行中的签到。</text>
          <view v-for="record in current.items" :key="record.id" class="record">
            <text>{{ record.title }}</text>
            <text class="status">{{ record.status }}</text>
          </view>
        </view>
      </template>
    </template>
  </view>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { credentialRevision, hasSavedCredential, openAccountSettings } from '@/features/credentials'
import { campusVpnPortalPage } from '@/features/campus-vpn'
import { LearningSignInRequired, homeworkAvailable, learningModuleAvailable } from '@/features/xuezaicqupt/android'
import HomeworkPanel from './HomeworkPanel.vue'
import {
  loadCurrentAttendance, loadCurrentLearningSemester, loadLearningCourses,
  loadLearningHomework, loadLearningTodos, loadRecentAbsences, type loadLearningProfile,
  type AttendanceRecord, type LearningAbsence, type LearningCourse, type LearningTodo,
} from '@/features/xuezaicqupt/api'
import { readWithSchoolSession, SchoolLoginFailed } from '@/features/xuezaicqupt/school-session'

type LearningTab = 'courses' | 'todos' | 'current'
type ListState<T> = { items: T[]; loading: boolean; error: string }

const props = defineProps<{ homeworkOnly?: boolean; visible: boolean; summaryOnly?: boolean }>()
const available = ref(false)
const homeworkReady = ref(false)
const activeHomework = ref<LearningTodo>()
const profile = ref<Awaited<ReturnType<typeof loadLearningProfile>>>()
const savedLogin = ref(false)
const courses = ref<LearningCourse[]>([])
const semester = ref<Awaited<ReturnType<typeof loadCurrentLearningSemester>>>()
const loading = ref(false)
const error = ref('')
const tab = ref<LearningTab>(props.homeworkOnly ? 'todos' : 'courses')
const absences = reactive<ListState<LearningAbsence>>({ items: [], loading: false, error: '' })
const current = reactive<ListState<AttendanceRecord>>({ items: [], loading: false, error: '' })
const todos = reactive<ListState<LearningTodo>>({ items: [], loading: false, error: '' })
let sessionRevision = 0
let accountRevision = credentialRevision('school')
onMounted(() => {
  available.value = learningModuleAvailable()
  homeworkReady.value = homeworkAvailable()
  if (props.visible) refreshWhenVisible()
})
watch(() => props.visible, visible => {
  if (visible) refreshWhenVisible()
})
onBeforeUnmount(() => { sessionRevision++ })

function refreshWhenVisible() {
  if (!available.value) return
  const changed = accountRevision !== credentialRevision('school')
  if (changed) clearAccount()
  if (changed || (!activeHomework.value && !loading.value)) void refresh()
}

function message(cause: unknown) {
  return cause instanceof Error && cause.message ? cause.message : '读取失败，请重试。'
}

function clearAccount() {
  profile.value = undefined
  activeHomework.value = undefined
  courses.value = []
  semester.value = undefined
  Object.assign(current, { items: [], loading: false, error: '' })
  Object.assign(todos, { items: [], loading: false, error: '' })
  Object.assign(absences, { items: [], loading: false, error: '' })
}

function handleSessionError(cause: unknown) {
  if (!(cause instanceof LearningSignInRequired)) return false
  sessionRevision++
  error.value = profile.value ? '登录已失效，请重新登录。' : ''
  loading.value = false
  clearAccount()
  return true
}

async function refresh(retryLogin = false) {
  const revision = ++sessionRevision
  accountRevision = credentialRevision('school')
  savedLogin.value = hasSavedCredential('school')
  loading.value = true
  error.value = ''
  current.loading = false
  Object.assign(todos, { items: [], loading: false, error: '' })
  Object.assign(absences, { items: [], loading: false, error: '' })
  courses.value = []
  semester.value = undefined
  try {
    await readWithSchoolSession(async account => {
      if (revision !== sessionRevision) return
      if (profile.value?.id !== account.id) clearAccount()
      profile.value = account
      const term = await loadCurrentLearningSemester()
      if (revision !== sessionRevision) return
      semester.value = term
      if (term) {
        const catalog = await loadLearningCourses(term.id)
        if (revision === sessionRevision) courses.value = catalog
      }
    }, retryLogin)
  } catch (cause) {
    if (revision === sessionRevision && !handleSessionError(cause)) {
      if (cause instanceof SchoolLoginFailed) clearAccount()
      error.value = message(cause)
    }
  } finally {
    if (revision === sessionRevision) {
      loading.value = false
      refreshTab()
    }
  }
}

function refreshAbsences() {
  const userId = profile.value?.id
  if (!semester.value || !userId || error.value) return
  const catalog = courses.value
  void refreshList(absences, () => readWithSchoolSession(account => {
    if (account.id !== userId) throw new LearningSignInRequired()
    return loadRecentAbsences(catalog, userId)
  }))
}

function showTab(next: LearningTab) {
  if (tab.value === next) return
  tab.value = next
  refreshTab()
}

function refreshTab() {
  if (tab.value === 'courses') refreshAbsences()
  if (tab.value === 'current') void refreshList(current, loadCurrentAttendance)
  if (tab.value === 'todos') {
    const term = semester.value
    const catalog = courses.value
    if (props.homeworkOnly) {
      if (term && !error.value) void refreshList(todos, () => loadLearningHomework(term.id, catalog))
      return
    }
    const courseIds = new Set(catalog.map(course => course.id))
    void refreshList(todos, async () => {
      const items = await loadLearningTodos()
      return items.filter(item => item.type !== 'homework' || courseIds.has(item.courseId))
    })
  }
}

async function refreshList<T>(list: ListState<T>, load: () => Promise<T[]>) {
  if (loading.value || list.loading || !profile.value) return
  const revision = sessionRevision
  list.loading = true
  list.error = ''
  list.items = []
  try {
    const items = await load()
    if (revision === sessionRevision) list.items = items
  } catch (cause) {
    if (revision === sessionRevision && !handleSessionError(cause)) list.error = message(cause)
  } finally {
    if (revision === sessionRevision) list.loading = false
  }
}

function displayTime(value: string) {
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return value
  return date.toLocaleString('zh-CN', { hour12: false })
}

function canOpenHomework(item: LearningTodo) {
  return homeworkReady.value && item.type === 'homework' && !!item.activityId && !!item.courseId
}

function openHomework(item: LearningTodo) {
  if (profile.value && canOpenHomework(item)) activeHomework.value = item
}

defineExpose({
  homeworkItems: computed(() => profile.value ? todos.items : []),
  homeworkOpen: computed(() => !!activeHomework.value),
  canOpenHomework,
  openHomework,
})
</script>

<style scoped>
.page { box-sizing: border-box; max-width: 650px; margin: 0 auto; padding: 16px; color: #182b23; }
.homework-page { padding-top: 0; }
.sports-link { margin-bottom: 12px; padding: 12px 16px; border-radius: 9px; background: #eef8f1; color: #176647; font-size: 15px; }
.sports-link-hover { background: #e1f3e8; }
.card { padding: 16px; border: 1px solid #dae7e2; border-radius: 16px; background: #fff; }
.heading { font-size: 19px; font-weight: 700; }
.message { display: block; color: #51655e; font-size: 14px; line-height: 1.55; }
.heading + .message { margin-top: 6px; }
.account + .message { margin-top: 10px; }
.card + .card { margin-top: 12px; }
.account, .record { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.primary, .secondary, .tabs button { margin: 12px 0 0; border: 0; border-radius: 9px; font-size: 15px; line-height: 44px; }
.primary, .tabs .selected { background: #007567; color: #fff; }
.secondary, .tabs button { background: #eef8f1; color: #176647; }
.vpn-link { text-align: center; }
.small { margin: 0; padding: 0 14px; line-height: 36px; }
.tabs { display: flex; gap: 8px; margin: 0 0 12px; }
.tabs button { flex: 1; padding: 0 4px; white-space: nowrap; }
.term { display: block; margin-bottom: 8px; color: #176647; font-size: 14px; font-weight: 600; }
.record + .record { border-top: 1px solid #e8eeeb; }
.record { padding: 10px 0; font-size: 14px; }
.homework-link { flex-shrink: 0; }
.record-time { display: block; margin-top: 4px; color: #51655e; font-size: 12px; }
.status { flex-shrink: 0; color: #176647; font-weight: 600; }
button::after { border: 0; }
</style>
