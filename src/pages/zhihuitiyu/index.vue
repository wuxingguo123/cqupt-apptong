<template>
  <view class="page">
    <RunAppealForm v-if="activeAppeal" :record-id="activeAppeal.id" :term="activeAppeal.term"
      @close="activeAppeal = undefined" @login="openLearningLogin" @submitted="showSubmittedAppeal" />
    <view v-else class="card">
      <view class="heading">
        <text class="title">我的申诉</text>
        <button v-if="available && !needsLogin" class="small" :disabled="loading" @click="refresh(true)">刷新</button>
      </view>
      <template v-if="available">
        <view v-if="needsLogin">
          <text class="message" role="status">{{ error }}</text>
          <button class="primary" @click="openLearningLogin">在个人页设置校园账号</button>
          <button v-if="hasSavedCredential('school')" class="primary" @click="refresh(true, true)">重新登录</button>
        </view>
        <template v-else>
          <picker v-if="terms.length" :range="terms" range-key="label" :value="termIndex"
            :disabled="loading" @change="selectTerm">
            <view class="term">学期 {{ terms[termIndex]?.label }} ›</view>
          </picker>
          <view class="tabs" aria-label="申诉状态">
            <button v-for="status in appealTabs" :key="status.code" :class="{ selected: selected === status.code }"
              :disabled="loading" @click="selectStatus(status.code)">{{ status.label }}</button>
          </view>
          <text v-if="loading" class="message" role="status">
            {{ selected === 'eligible' ? '正在读取可申诉跑步记录…' : '正在读取申诉记录…' }}
          </text>
          <text v-else-if="error" class="message" role="status">{{ error }}</text>
          <template v-else-if="selected === 'eligible'">
            <text v-if="!eligibleRuns.length" class="message" role="status">暂无达到 1.5 公里的可申诉跑步记录。</text>
            <view v-for="record in eligibleRuns" :key="record.key" class="record">
              <view class="record-heading">
                <text>{{ record.date || '跑步记录' }}</text>
                <text class="status">{{ record.distanceKm }} km</text>
              </view>
              <text v-if="record.place" class="message">{{ record.place }}</text>
              <button class="small appeal-action" @click="startAppeal(record.key)">发起申诉</button>
            </view>
          </template>
          <template v-else>
            <text v-if="!appeals.length" class="message" role="status">该状态下暂无申诉记录。</text>
            <view v-for="record in appeals" :key="record.key" class="record">
              <view class="record-heading">
                <text>{{ record.createdAt || record.sportDate || '申诉记录' }}</text>
                <text class="status">{{ record.status }}</text>
              </view>
              <text v-if="record.sportDate" class="message">运动日期 {{ record.sportDate }}</text>
              <text v-if="record.description" class="detail">申诉说明 {{ record.description }}</text>
              <text v-if="record.review" class="detail">处理意见 {{ record.review }}</text>
            </view>
          </template>
        </template>
        <!-- #ifdef APP-PLUS -->
        <view v-if="needsLogin || connectionUnavailable || tunnel !== 'unavailable'" class="vpn">
          <text v-if="tunnel === 'noSportsRoute'" class="message" role="status">VPN 已连接，但学校下发的网段未覆盖智慧体育。请连接校园网，或联系学校信息化办确认访问权限。</text>
          <text v-else-if="tunnel === 'connected'" class="message" role="status">内置 VPN 已连接</text>
          <text v-else-if="tunnel === 'unavailable'" class="message">此设备或安装包不支持内置 VPN，请使用 ARM64 版或连接校园网。</text>
          <text v-else-if="needsLogin || connectionUnavailable" class="message">校外查询可使用内置 VPN。网页登录只用于门户资源，无法连接本页的校内接口。</text>
          <button v-if="tunnel !== 'unavailable'" :class="connectionUnavailable ? 'primary' : 'vpn-link'"
            @click="openCampusTunnel">{{ tunnel === 'idle' ? '连接内置 VPN' : '管理内置 VPN' }}</button>
          <navigator v-if="needsLogin || connectionUnavailable" class="vpn-link" :url="campusVpnPortalPage">打开校园 VPN 网页门户</navigator>
        </view>
        <!-- #endif -->
      </template>
      <text v-else class="message">请在 Android App 中使用个人页的校园账号查看并提交申诉。</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { onShow, onUnload } from '@dcloudio/uni-app'
import { credentialRevision, hasSavedCredential, openAccountSettings } from '@/features/credentials'
import { campusTunnelState, campusVpnPortalPage, openCampusTunnel } from '@/features/campus-vpn'
import { LearningSignInRequired, sportsAppealAvailable, sportsLoginAvailable } from '@/features/xuezaicqupt/android'
import { readWithSchoolSession, SchoolLoginFailed } from '@/features/xuezaicqupt/school-session'
import { loadAppealableRuns, loadSportsAppeals, loadSportsTerms } from '@/features/zhihuitiyu/appeals'
import { appealStatuses, SportsConnectionUnavailable } from '@/features/zhihuitiyu/portal'
import RunAppealForm from './RunAppealForm.vue'

const appealTabs = [{ code: 'eligible', label: '可申诉' }, ...appealStatuses.filter(status => status.code !== '4')] as const
type AppealTab = typeof appealTabs[number]['code']

const available = ref(false)
const needsLogin = ref(false)
const connectionUnavailable = ref(false)
const tunnel = ref<ReturnType<typeof campusTunnelState>>('unavailable')
const loading = ref(false)
const error = ref('')
const selected = ref<AppealTab>('1')
const terms = ref<Awaited<ReturnType<typeof loadSportsTerms>>>([])
const termIndex = ref(0)
const appeals = ref<Awaited<ReturnType<typeof loadSportsAppeals>>>([])
const eligibleRuns = ref<Awaited<ReturnType<typeof loadAppealableRuns>>>([])
const activeAppeal = ref<{ id: string; term: string }>()
let disposed = false
let retryAfterConnect = false
let accountRevision = credentialRevision('school')

onShow(() => {
  tunnel.value = campusTunnelState()
  available.value = sportsLoginAvailable()
  if (accountRevision !== credentialRevision('school')) activeAppeal.value = undefined
  if (available.value && !activeAppeal.value) void refresh(true)
})

// Returning from an Android Activity can resume the App without changing uni-app routes.
function resumeSports() {
  const previous = tunnel.value
  tunnel.value = campusTunnelState()
  if (previous !== 'connected' && tunnel.value === 'connected' && available.value && !activeAppeal.value) {
    if (loading.value) retryAfterConnect = true
    else void refresh(true)
  }
}

// #ifdef APP-PLUS
uni.onAppShow(resumeSports)
// #endif
onUnload(() => {
  disposed = true
  // #ifdef APP-PLUS
  uni.offAppShow(resumeSports)
  // #endif
})

async function refresh(reloadTerms = false, retryLogin = false) {
  if (loading.value) return
  loading.value = true
  needsLogin.value = false
  connectionUnavailable.value = false
  error.value = ''
  appeals.value = []
  eligibleRuns.value = []
  accountRevision = credentialRevision('school')
  try {
    await readWithSchoolSession(async () => {
      if (disposed) return
      if (reloadTerms || !terms.value.length) {
        const previous = terms.value[termIndex.value]?.id
        const fresh = await loadSportsTerms()
        if (disposed) return
        const kept = fresh.findIndex(term => term.id === previous)
        terms.value = fresh
        termIndex.value = kept >= 0 ? kept : Math.max(0, fresh.findIndex(term => term.current))
      }
      const term = terms.value[termIndex.value]?.id ?? ''
      if (selected.value === 'eligible') {
        const records = await loadAppealableRuns(term)
        if (!disposed) eligibleRuns.value = records
      } else {
        const records = await loadSportsAppeals(selected.value, term)
        if (!disposed) appeals.value = records
      }
    }, retryLogin)
  } catch (cause) {
    if (disposed) return
    connectionUnavailable.value = cause instanceof SportsConnectionUnavailable
    if (cause instanceof SchoolLoginFailed || cause instanceof LearningSignInRequired) {
      terms.value = []
      termIndex.value = 0
      needsLogin.value = true
    }
    error.value = cause instanceof LearningSignInRequired ? '校园登录已失效，请重新登录。'
      : cause instanceof Error ? cause.message : '读取申诉失败，请重试。'
  } finally {
    if (!disposed) {
      loading.value = false
      if (retryAfterConnect) {
        retryAfterConnect = false
        if (connectionUnavailable.value && !activeAppeal.value) void refresh(true)
      }
    }
  }
}

function selectTerm(event: { detail: { value: string | number } }) {
  const next = Number(event.detail.value)
  if (loading.value || next === termIndex.value || !terms.value[next]) return
  termIndex.value = next
  void refresh()
}

function selectStatus(status: AppealTab) {
  if (loading.value || status === selected.value) return
  selected.value = status
  void refresh()
}

function startAppeal(id: string) {
  if (!sportsAppealAvailable()) {
    uni.showToast({ title: '请更新 Android 安装包', icon: 'none' })
    return
  }
  const term = terms.value[termIndex.value]?.id
  if (!term) {
    uni.showToast({ title: '请先选择学期', icon: 'none' })
    return
  }
  activeAppeal.value = { id, term }
}

function showSubmittedAppeal() {
  activeAppeal.value = undefined
  selected.value = '1'
  void refresh()
}

function openLearningLogin() {
  openAccountSettings('school')
}

</script>

<style scoped>
.page {
  box-sizing: border-box;
  max-width: 650px;
  margin: 0 auto;
  padding: 16px;
  color: #182b23;
}
.card {
  padding: 16px;
  border: 1px solid #dae7e2;
  border-radius: 16px;
  background: #fff;
}
.heading, .record-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}
.title { font-size: 19px; font-weight: 700; }
.message {
  display: block;
  margin-top: 10px;
  color: #51655e;
  font-size: 14px;
  line-height: 1.55;
}
.term {
  margin-top: 12px;
  color: #176647;
  font-size: 14px;
}
.tabs {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 12px;
}
.primary, .small, .tabs button {
  border-radius: 9px;
  background: #eef8f1;
  color: #176647;
  font-size: 14px;
  line-height: 40px;
}
.primary { margin: 12px 0 0; }
.primary, .tabs .selected { background: #007567; color: #fff; }
.vpn { margin-top: 16px; border-top: 1px solid #e8eeeb; }
.vpn-link {
  margin: 12px 0 0;
  text-align: center;
  line-height: 40px;
  font-size: 14px;
  color: #176647;
  background: #eef8f1;
  border-radius: 9px;
}
.small { margin: 0; padding: 0 12px; line-height: 32px; }
.appeal-action { margin-top: 8px; }
.tabs button { flex: 1 0 auto; width: auto; padding: 0 4px; margin: 0; font-size: 13px; white-space: nowrap; }
.record { margin-top: 12px; padding-top: 12px; border-top: 1px solid #e8eeeb; font-size: 14px; }
.status { flex-shrink: 0; color: #176647; font-weight: 600; }
.detail { display: block; margin-top: 8px; overflow-wrap: anywhere; }
button::after { border: 0; }
</style>
