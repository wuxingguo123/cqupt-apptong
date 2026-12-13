<template>
  <view class="page">
    <view v-if="!summaryOnly || !signedIn || loading || error || result.failures.length || !result.items.length" class="card">
      <view class="toolbar">
        <view>
          <text class="account">{{ domainLabel }}</text>
          <text v-if="signedIn && account?.session.name" class="account-name">{{ account.session.name }}</text>
        </view>
        <button v-if="signedIn" class="button" :disabled="loading" @tap="refresh">刷新</button>
        <button v-else-if="isApp" class="button" @tap="returnToLogin">在个人页扫码</button>
      </view>
      <text v-if="signedIn && result.term" class="term">{{ result.term }}</text>
      <text v-if="!signedIn" class="message" role="status">{{ isApp ? `请在个人页登录${domainLabel}。` : `请在手机 App 中登录并查看${domainLabel}作业。` }}</text>
      <text v-else-if="loading" class="message" role="status">{{ result.items.length ? '正在继续读取本学期作业…' : '正在读取本学期作业…' }}</text>
      <text v-else-if="error" class="message" role="status">{{ error }}</text>
      <template v-else>
        <text v-if="result.failures.length" class="message warning" role="status">
          以下内容读取不完整，请刷新重试。{{ result.failures.join('、') }}
        </text>
        <text v-if="result.term && !result.items.length && !result.failures.length" class="message">本学期暂无未完成作业。</text>
      </template>
    </view>

    <view v-for="section in sections" :key="section.id" class="card">
      <text class="heading">{{ section.title }} · {{ section.items.length }}</text>
      <button v-for="item in section.items" :key="item.key" class="homework" @tap="openHomework(item)">
        <view class="summary">
          <text class="title">{{ item.title }}</text>
          <text class="meta">{{ item.course }}</text>
          <text class="meta">{{ item.deadline ? `截止 ${displayTime(item.deadline)}` : '暂无截止时间' }}</text>
        </view>
        <text class="arrow" aria-hidden="true">›</text>
      </button>
    </view>
  </view>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { openAccountSettings } from '@/features/credentials'
import { domains, type Domain } from '@/features/yuketang/api'
import { HomeworkLoginRequired, loadRainHomework, type RainHomework } from '@/features/yuketang/homework'
import { expireSession, isApp, loadAccounts, yuketang } from '@/features/yuketang/state'

const props = defineProps<{ domain?: Domain; visible: boolean; summaryOnly?: boolean }>()
const account = computed(() => {
  const selected = yuketang.accounts.find(item => item.key === yuketang.selected)
  if (!props.domain) return selected
  const matching = yuketang.accounts.filter(item => item.session.domain === props.domain)
  if (selected?.session.domain === props.domain && !selected.expired && selected.session.cookie) return selected
  return matching.find(item => !item.expired && item.session.cookie) ?? matching[0]
})
const domainLabel = computed(() => domains.find(item => item.host === (props.domain ?? account.value?.session.domain))?.label ?? '雨课堂')
const signedIn = computed(() => isApp && !account.value?.expired && !!account.value?.session.cookie)
const loading = ref(false)
const error = ref('')
const result = ref<Awaited<ReturnType<typeof loadRainHomework>>>({ term: '', items: [], failures: [] })
const now = ref(Date.now())
let requestId = 0

const sections = computed(() => {
  if (!signedIn.value || props.summaryOnly) return []
  const pending = result.value.items.filter(item => item.completion === 'pending')
  return [
    { id: 'pending', title: '待完成', items: pending.filter(item => !item.deadline || item.deadline > now.value) },
    { id: 'overdue', title: '逾期未完成', items: pending.filter(item => item.deadline && item.deadline <= now.value) },
    { id: 'unknown', title: '状态待确认', items: result.value.items.filter(item => item.completion === 'unknown') },
  ].filter(section => section.items.length)
})

loadAccounts()
watch([() => props.visible, () => account.value?.key, () => account.value?.session.cookie], ([visible, key, cookie], previous) => {
  requestId++
  loading.value = false
  if (key !== previous?.[1] || cookie !== previous?.[2]) {
    result.value = { term: '', items: [], failures: [] }
    error.value = ''
  }
  if (visible) void refresh()
}, { immediate: true })
onBeforeUnmount(() => { requestId++ })

async function refresh() {
  if (!props.visible || loading.value || !signedIn.value || !account.value) return
  const id = ++requestId
  const session = { ...account.value.session }
  const active = () => id === requestId && props.visible && signedIn.value && account.value?.session.cookie === session.cookie
    && account.value.session.domain === session.domain && account.value.session.id === session.id
  loading.value = true
  error.value = ''
  result.value = { term: '', items: [], failures: [] }
  try {
    const homework = await loadRainHomework(session, active, partial => {
      if (active()) result.value = partial
    })
    if (active()) {
      result.value = homework
      now.value = Date.now()
    }
  } catch (cause) {
    if (active()) {
      if (cause instanceof HomeworkLoginRequired) expireSession(session)
      else error.value = cause instanceof Error ? cause.message : '作业加载失败，请刷新重试。'
    }
  } finally {
    if (id === requestId) loading.value = false
  }
}

function returnToLogin() {
  openAccountSettings('rain', props.domain ?? account.value?.session.domain)
}

function openHomework(item: RainHomework) {
  if (!signedIn.value || !account.value) return
  const url = `/pages/yuketang/assignment?target=${encodeURIComponent(item.url)}&account=${encodeURIComponent(account.value.key)}`
  uni.navigateTo({ url, fail: () => uni.showToast({ title: '无法打开雨课堂作业', icon: 'none' }) })
}

function displayTime(timestamp: number) {
  const date = new Date(timestamp + 8 * 60 * 60_000)
  const pad = (value: number) => String(value).padStart(2, '0')
  return `${date.getUTCFullYear()}-${pad(date.getUTCMonth() + 1)}-${pad(date.getUTCDate())} ${pad(date.getUTCHours())}:${pad(date.getUTCMinutes())}`
}

defineExpose({
  homeworkItems: computed(() => signedIn.value ? result.value.items : []),
  openHomework,
})
</script>

<style scoped>
.page { box-sizing: border-box; max-width: 650px; margin: 0 auto; padding: 0 16px 16px; color: #162e28; }
.card { margin-bottom: 12px; padding: 14px 16px; border: 1px solid #dae7e2; border-radius: 16px; background: #fff; }
.toolbar, .homework { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.account, .heading { font-size: 17px; font-weight: 700; overflow-wrap: anywhere; }
.account-name, .term { display: block; margin-top: 4px; color: #51655e; font-size: 13px; }
.term { margin-top: 8px; color: #176647; }
.button { flex-shrink: 0; margin: 0; padding: 0 12px; border-radius: 9px; background: #eef8f1; color: #00675b; font-size: 14px; line-height: 42px; }
.message { display: block; margin-top: 8px; color: #51655e; font-size: 14px; line-height: 1.5; overflow-wrap: anywhere; }
.warning { color: #8a491b; }
.homework { width: 100%; margin: 0; padding: 12px 0; background: transparent; color: inherit; text-align: left; line-height: 1.45; }
.homework + .homework { border-top: 1px solid #e8efec; }
.summary { min-width: 0; }
.title, .meta { display: block; overflow-wrap: anywhere; }
.title { font-size: 15px; font-weight: 650; }
.meta { margin-top: 3px; color: #51655e; font-size: 13px; }
.arrow { flex-shrink: 0; color: #00675b; font-size: 24px; }
button::after { border: 0; }
</style>
