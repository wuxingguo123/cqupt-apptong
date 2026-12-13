<template>
  <view class="panel">
    <view v-if="!summaryOnly || !result?.items.length || loading || error || result.incomplete || result.undated" class="card">
      <view class="toolbar">
        <view>
          <text v-if="summaryOnly" class="heading">学习通</text>
          <text v-if="result?.term" class="term">{{ result.term }}</text>
        </view>
        <button v-if="available && needsLogin" class="button" @tap="signIn">登录学习通</button>
        <button v-else-if="available" class="button" :disabled="loading" @tap="refresh">刷新</button>
      </view>
      <text v-if="!available" class="message">请在 Android App 中查看学习通。</text>
      <text v-else-if="needsLogin" class="message" role="status">{{ error || '请在学习通官方页面登录，完成后返回这里。' }}</text>
      <text v-else-if="loading" class="message" role="status">正在读取本学期{{ mode === 'homework' ? '作业' : '缺勤记录' }}…</text>
      <text v-else-if="error" class="message warning" role="status">{{ error }}</text>
      <template v-else-if="result">
        <text v-if="result.incomplete" class="message warning" role="status">部分记录读取失败，请刷新重试。</text>
        <text v-if="result.undated" class="message" role="status">有 {{ result.undated }} 条记录的信息不足，未列入本学期汇总。</text>
        <text v-if="!result.items.length && !result.incomplete && !result.undated" class="message">本学期暂无{{ mode === 'homework' ? '未完成作业' : '缺勤记录' }}。</text>
      </template>
    </view>

    <view v-if="!summaryOnly && result?.items.length" class="card list">
      <view v-for="item in result.items" :key="item.key" class="entry">
        <view class="entry-info">
          <text class="title">{{ item.title }}</text>
          <text v-if="item.course" class="meta">{{ item.course }}</text>
          <text class="meta">{{ 'time' in item ? displaySchoolTime(item.time) : homeworkDeadline(item) }}</text>
        </view>
        <view class="entry-action">
          <text class="state" :class="{ warning: 'time' in item }">{{ 'time' in item ? '缺勤' : item.status }}</text>
          <button v-if="'url' in item && item.url" class="button" @tap="openHomework(item)">打开 ›</button>
        </view>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { displaySchoolTime } from '@/features/school-calendar'
import { loadChaoxingHomework, type ChaoxingHomework } from '@/features/chaoxing/homework'
import { loadChaoxingAbsences, type ChaoxingAbsence, type ChaoxingResult } from '@/features/chaoxing/records'
import { chaoxingGet, ChaoxingLoginRequired, currentChaoxingAccount, isChaoxingAvailable } from '@/features/chaoxing/transport'

const props = defineProps<{ visible: boolean; mode: 'homework' | 'absences'; summaryOnly?: boolean }>()
const available = isChaoxingAvailable()
const needsLogin = ref(false)
const loading = ref(false)
const error = ref('')
const result = ref<ChaoxingResult<ChaoxingHomework | ChaoxingAbsence>>()
let requestId = 0
let account = ''

const homeworkItems = computed(() => props.visible && props.mode === 'homework'
  ? (result.value?.items ?? []).filter((item): item is ChaoxingHomework => 'url' in item)
  : [])

watch([() => props.visible, () => props.mode], ([visible]) => {
  requestId++
  result.value = undefined
  loading.value = false
  error.value = ''
  if (visible) void refresh()
}, { immediate: true })
onBeforeUnmount(() => { requestId++ })

async function refresh() {
  if (!props.visible || !available || loading.value) return
  const request = ++requestId
  const active = () => requestId === request && props.visible
  result.value = undefined
  error.value = ''
  needsLogin.value = false
  loading.value = true
  try {
    account = currentChaoxingAccount()
    if (!account) throw new ChaoxingLoginRequired()
    const get = chaoxingGet(account)
    const load = props.mode === 'homework' ? loadChaoxingHomework : loadChaoxingAbsences
    const data = await load(get, active)
    if (active()) result.value = data
  } catch (cause) {
    if (!active()) return
    needsLogin.value = cause instanceof ChaoxingLoginRequired
    error.value = needsLogin.value
      ? (account ? '学习通登录已失效，请重新登录。' : '')
      : (cause instanceof Error ? cause.message : '学习通读取失败，请刷新重试。')
  } finally {
    if (active()) loading.value = false
  }
}

function signIn() {
  uni.navigateTo({ url: '/pages/chaoxing/web' })
}

function openHomework(item: ChaoxingHomework) {
  if (!item.url) return
  uni.navigateTo({ url: `/pages/chaoxing/web?target=${encodeURIComponent(item.url)}` })
}

function homeworkDeadline(item: ChaoxingHomework) {
  if (!item.deadline) return '暂无截止时间'
  return `截止 ${item.estimated ? '约 ' : ''}${displaySchoolTime(item.deadline)}`
}

defineExpose({ homeworkItems, openHomework })
</script>

<style scoped>
.panel { padding: 0 16px 12px; color: #182b23; }
.card { padding: 14px 16px; border: 1px solid #dae7e2; border-radius: 16px; background: #fff; }
.card + .card { margin-top: 12px; }
.toolbar, .entry { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.heading, .term, .message, .title, .meta, .state { display: block; }
.heading { font-size: 17px; font-weight: 700; }
.term, .message, .meta { color: #51655e; }
.term, .meta { margin-top: 4px; font-size: 13px; }
.message { margin-top: 8px; font-size: 14px; line-height: 1.5; }
.list { padding-top: 2px; padding-bottom: 2px; }
.entry { min-width: 0; padding: 12px 0; }
.entry + .entry { border-top: 1px solid #e8eeeb; }
.entry-info { min-width: 0; overflow-wrap: anywhere; }
.entry-action { flex-shrink: 0; text-align: right; }
.title { font-size: 15px; font-weight: 680; }
.state { color: #176647; font-size: 13px; }
.warning { color: #9a4135; }
.button { flex-shrink: 0; margin: 0; padding: 0 12px; border: 0; border-radius: 9px; background: #eef8f1; color: #176647; font-size: 14px; line-height: 36px; }
.state + .button { margin-top: 5px; }
.button::after { border: 0; }
</style>
