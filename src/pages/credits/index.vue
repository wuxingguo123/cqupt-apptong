<template>
  <view class="page">
    <view v-if="!available" class="card intro">
      <text class="title">按培养方案核算毕业学分</text>
      <text class="body">请在 Android App 的「个人」页填写校园账号，再打开「毕业学分」。同步后可查看各学期新增学分、选修与必修缺口，以及需要确认的课程。</text>
      <!-- #ifdef H5 -->
      <button class="primary" @click="openTranscript">前往教务在线查看成绩</button>
      <!-- #endif -->
    </view>
    <template v-else>
      <view class="row top">
        <view class="grow">
          <text class="title">{{ report ? report.student.year + ' 级 · ' + report.student.major : '我的培养方案' }}</text>
          <text class="muted">{{ report?.student.college || '通过教务在线读取学籍、培养方案与主修成绩' }}</text>
        </view>
        <button v-if="hasAccount" class="refresh" :disabled="busy" @click="refresh">{{ busy ? '同步中…' : '重新同步' }}</button>
      </view>
      <view v-if="!hasAccount" class="card">
        <text class="body">请先填写重邮统一身份认证账号和密码，返回后自动同步。</text>
        <button class="primary" @click="openAccountSettings('school')">设置校园账号</button>
      </view>
      <view v-if="busy && !report" class="card body">正在核对教务成绩和培养方案…</view>
      <view v-if="error" class="card notice">
        <text>{{ error }}{{ report ? ' 当前显示上次同步的结果。' : '' }}</text>
        <view class="actions">
          <button class="link" @click="openAccountSettings('school')">校园账号</button>
          <button v-if="tunnel" class="link" @click="openCampusTunnel">校园 VPN</button>
        </view>
      </view>

      <template v-if="report">
        <view class="hero">
          <view class="row">
            <text>预计计入毕业要求</text>
            <text class="stamp">{{ timestamp(report.checkedAt) }} 同步</text>
          </view>
          <view class="number">
            <text class="amount">{{ report.earned }}</text>
            <text> / {{ goal }} 学分</text>
          </view>
          <CreditProgress legend :earned="report.earned" :projected="report.projected" :failed="report.failed" :goal="goal" />
          <view class="row">
            <text>{{ report.target ? '正文总学分' : '模块合计' }}{{ remaining > 0 ? '还差 ' + remaining + ' 分' : '已达到' }}</text>
            <text v-if="change" class="stamp">{{ change.delta ? '较 ' + timestamp(change.since) + ' ' + signed(change.delta) : '与上次同步持平' }}</text>
          </view>
          <view class="split">
            <view v-for="item in categories" :key="item.label" class="grow">
              <text class="stamp">{{ item.label }} · 还差 {{ item.gap }}</text>
              <text class="subtotal">{{ item.earned }} / {{ item.goal }}</text>
            </view>
          </view>
        </view>
        <view v-if="report.selections.length" class="card">
          <view class="row">
            <text class="strong">已修课程 {{ report.studied }} 学分</text>
            <button class="link" @click="showCourses = !showCourses">{{ showCourses ? '收起' : '本学期选课 ›' }}</button>
          </view>
          <text class="body">成绩通过 {{ report.passed }} 分，本学期选课另计 {{ rounded(report.studied - report.passed) }} 分，其中 {{ report.projected }} 分计入毕业进度。</text>
          <text class="muted">在修课程先计入预计学分，未通过的课程不计入。重修通过只计一次。</text>
          <view v-if="showCourses" class="pending">
            <view v-for="course in report.selections" :key="course.code" class="row entry">
              <view class="grow">
                <text>{{ course.name }}</text>
                <text class="muted">{{ course.code }} · {{ course.status }}</text>
              </view>
              <text>{{ course.credits }} 分</text>
            </view>
          </view>
        </view>
        <view v-if="report.mismatch && report.target" class="card notice">
          <text class="strong">方案正文与模块合计相差 {{ Math.abs(rounded(report.quota.total - report.target.total)) }} 学分</text>
          <text>正文要求选修 {{ report.target.elective }}、必修 {{ report.target.required }}，共 {{ report.target.total }} 分。各模块合计选修 {{ report.quota.elective }}、必修 {{ report.quota.required }}，共 {{ report.quota.total }} 分。逐项缺口合计 {{ report.missing.total }} 分，课程抵认和重复要求请向学院确认。</text>
        </view>
        <view v-for="warning in report.warnings" :key="warning" class="card notice">{{ warning }}</view>
        <view class="card">
          <text class="strong">学分怎么算</text>
          <text class="body">个人方案对照计入 {{ rounded(report.earned - report.estimate - report.projected) }} 分（含创新实践 {{ report.innovation }} 分），课程池和跨专业标记另计 {{ report.estimate }} 分，本学期选课再计 {{ report.projected }} 分。各项按模块上限统计。</text>
          <view v-if="report.pending.length" class="pending">
            <text class="strong">待确认 · 暂未计入</text>
            <view v-for="course in report.pending" :key="course.code" class="row entry">
              <view class="grow">
                <text>{{ course.name }}</text>
                <text class="muted">{{ course.code }}</text>
              </view>
              <text>{{ course.credits }} 分</text>
            </view>
            <text class="muted">请向学院核实课程替代或归属，名称相似的课程不会自动抵扣。</text>
          </view>
        </view>

        <view v-if="report.history.length" class="card">
          <text class="strong">学期变化</text>
          <view class="semester caption"><text>学期</text><text>已修学分</text><text>新增计入</text><text>累计计入</text></view>
          <view v-for="row in report.history" :key="row.term" class="term">
            <view class="semester">
              <text>{{ semester(row.term) }}</text><text>{{ row.studied }}</text>
              <text class="positive">{{ signed(row.amount) }}</text><text>{{ row.cumulative }}</text>
            </view>
            <CreditProgress :earned="row.cumulative" :projected="row.projected" :failed="row.failed" :goal="goal" />
          </view>
          <text class="muted">各学期按当前方案累计。绿色为已通过，蓝灰色为在修，红色为仍未通过的部分，不计入进度。浅灰色为其余缺口。</text>
        </view>
        <ModuleList :key="report.checkedAt" :details="report.details" />
        <text class="foot">数据来自教务在线学籍、成绩总表与培养方案对照{{ report.plan ? '，匹配 ' + report.plan.year + ' 年专业方案' : '' }}。达到总学分仍须满足模块、指定课程、体测及其他毕业条件，最终以学校审核为准。</text>
      </template>
    </template>
  </view>
</template>

<script setup lang="ts">
import { computed, ref, shallowRef } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import { credentialRevision, hasSavedCredential, openAccountSettings } from '@/features/credentials'
import { campusTunnelState, openCampusTunnel } from '@/features/campus-vpn'
import { rounded, type CreditReport } from '@/features/credits/audit'
import { creditsAvailable, syncCredits } from '@/features/credits/sync'
import ModuleList from './ModuleList.vue'
import CreditProgress from './CreditProgress.vue'

const available = ref(false)
const tunnel = ref(false)
const hasAccount = ref(false)
const busy = ref(false)
const showCourses = ref(false)
const error = ref('')
const report = shallowRef<CreditReport>()
const change = ref<{ delta: number; since: number }>()
let revision = -1
let request = 0

const goal = computed(() => report.value?.target?.total ?? report.value?.quota.total ?? 0)
const remaining = computed(() => Math.max(0, rounded(goal.value - (report.value?.earned ?? 0))))
const categories = computed(() => {
  const r = report.value
  if (!r) return []
  const target = r.target ?? r.quota
  return [
    { label: '选修', earned: r.elective, goal: target.elective, gap: Math.max(0, rounded(target.elective - r.elective)) },
    { label: '必修', earned: r.required, goal: target.required, gap: Math.max(0, rounded(target.required - r.required)) },
  ]
})

function signed(n: number) { return n > 0 ? '+' + n : String(n) }
function semester(term: string) {
  if (!/^20\d{2}[123]$/.test(term)) return term || '学期未知'
  const year = Number(term.slice(0, 4))
  return term[4] === '1' ? year + ' 秋' : (year + 1) + (term[4] === '2' ? ' 春' : ' 夏')
}
function timestamp(time: number) {
  const date = new Date(time)
  return (date.getMonth() + 1) + '/' + date.getDate() + ' ' + [date.getHours(), date.getMinutes()].map(n => String(n).padStart(2, '0')).join(':')
}

// #ifdef H5
function openTranscript() {
  window.location.assign('https://jwzx.cqupt.edu.cn/tysfrz/navication.php?id=stuCj')
}
// #endif

async function refresh() {
  const id = ++request
  busy.value = true
  error.value = ''
  try {
    const result = await syncCredits()
    if (request !== id || revision !== credentialRevision('school')) return
    report.value = result.report
    change.value = result.change
  } catch (cause) {
    if (request === id) error.value = cause instanceof Error ? cause.message : '同步失败，请稍后重试。'
  } finally {
    if (request === id) busy.value = false
  }
}

onShow(() => {
  available.value = creditsAvailable()
  if (!available.value) return
  tunnel.value = campusTunnelState() !== 'unavailable'
  const current = credentialRevision('school')
  if (current === revision) return
  request++
  revision = current
  report.value = undefined
  showCourses.value = false
  change.value = undefined
  busy.value = false
  error.value = ''
  hasAccount.value = hasSavedCredential('school')
  if (hasAccount.value) void refresh()
})
</script>

<style scoped>
.page { max-width: 680px; margin: auto; padding: 16px 14px 36px; color: #182b23; font-size: 14px; line-height: 1.6; }
.row, .actions, .split { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.grow { flex: 1; min-width: 0; overflow-wrap: anywhere; }
.top { margin: 3px 2px 16px; }
.title, .strong, .subtotal, .muted, .body, .foot { display: block; }
.title { font-weight: 700; font-size: 19px; }
.strong { font-weight: 650; font-size: 16px; margin-bottom: 5px; }
.muted, .foot, .caption { color: #60736a; font-size: 12px; }
.foot { padding: 8px 4px; }
.body { color: #41574c; }
.card { margin: 12px 0; padding: 15px; border-radius: 16px; background: white; border: 1px solid #e2eae5; }
.notice { background: #fff8e9; border-color: #f4e4c1; color: #805122; font-size: 13px; }
.actions { justify-content: flex-start; margin-top: 8px; }
button { margin: 0; font-size: 14px; background: #e4f3eb; border-radius: 10px; line-height: 2.6; color: #116646; }
button::after { border: none; }
.primary { margin-top: 14px; color: white; background: #176647; }
.link { background: transparent; padding: 0; }
.refresh { flex: none; padding: 0 12px; }
.hero { padding: 18px; border-radius: 18px; color: white; background: linear-gradient(120deg, #115439, #087365); }
.stamp { color: #d3efe4; font-size: 12px; }
.number { margin: 5px 0 0; }
.amount { font-size: 42px; line-height: 1.4; font-weight: 700; }
.split { margin-top: 14px; padding-top: 12px; border-top: 1px solid #ffffff38; }
.subtotal { font-weight: 600; font-size: 18px; }
.pending { margin-top: 12px; border-top: 1px solid #e2eae5; padding-top: 12px; }
.entry { margin: 6px 0; }
.semester { display: grid; grid-template-columns: 1.15fr 1fr 1fr 1fr; text-align: right; padding: 6px 0; font-variant-numeric: tabular-nums; }
.semester > :first-child { text-align: left; }
.positive { color: #116646; font-weight: 650; }
.term { margin-bottom: 10px; }
</style>
