<template>
  <view class="lib-card">
    <view class="lib-heading">
      <text class="lib-title">预约记录</text>
      <button class="lib-button lib-small" :disabled="loading || busy" @click="refresh">刷新</button>
    </view>
    <text class="lib-muted lib-gate-note">刷校园卡或刷脸进馆后自动签到，通过闸机出馆后自动签退。过闸后可在此刷新查看。</text>
    <text v-if="notice" class="lib-success" role="status">{{ notice }}</text>
    <text v-if="error" class="lib-error" role="status">{{ error }}</text>
    <text v-if="loading" class="lib-muted" role="status">正在查询预约记录…</text>
    <text v-else-if="!rows.length && !error" class="lib-muted">暂无预约记录。</text>
    <view v-for="record in visibleRows" :key="record.id" class="lib-line lib-record">
      <view class="lib-heading">
        <text class="lib-strong">{{ record.venue_name || record.venue?.name || '座位预约' }}</text>
        <text class="lib-status">{{ sameId(record.id, current?.id) ? '当前 · ' : '' }}{{ statusText(record) }}</text>
      </view>
      <text class="lib-muted">{{ location(record) }}</text>
      <text class="lib-muted">
        {{ period(record) }} · {{ timeText(record.start_time || record.startTime) }}–{{ timeText(record.end_time || record.endTime) }}
      </text>
      <text v-if="Number(record.reservation_type) !== 2" class="lib-muted">
        签到 {{ timeText(record.check_in_time) }} · 签退 {{ timeText(record.check_out_time) }}
      </text>
      <text v-if="away(record)" class="lib-status">
        暂离中 · 请于 {{ timeText(record.temporary_leave?.expected_return_time || record.temporary_leave?.expectedReturnTime) }} 前回馆
      </text>
      <view class="lib-actions">
        <button v-if="canLeave(record)" class="lib-button lib-small" :disabled="busy || loading" @click="change(record, 'leave')">暂离</button>
        <button v-if="canCancel(record)" class="lib-button lib-small lib-danger" :disabled="busy || loading" @click="change(record, 'cancel')">取消预约</button>
        <button v-if="Number(record.reservation_type) === 2 && Number(record.status) === 1" class="lib-button lib-small" @click="$emit('manageCycle')">
          管理周期
        </button>
        <button v-if="record.cycle_id != null && !sameId(record.id, showDays)" class="lib-button lib-small" @click="showDays = record.id">
          每日记录
        </button>
      </view>
      <CycleDays v-if="record.cycle_id != null && sameId(record.id, showDays)" :id="record.cycle_id" @close="showDays = undefined" />
    </view>
    <button v-if="rows.length > limit" class="lib-button lib-more" @click="limit += 20">显示更多记录</button>
  </view>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { library, type LibraryId, type Reservation } from '@/features/library/api'
import CycleDays from './CycleDays.vue'
import { confirmAction, errorText, sameId, timeText } from './shared'

const props = defineProps<{ revision: number }>()
defineEmits<{ (event: 'manageCycle'): void }>()
const current = ref<Reservation | null>(null)
const history = ref<Reservation[]>([])
const rows = computed(() => current.value
  ? [current.value, ...history.value.filter(item => !sameId(item.id, current.value?.id))]
  : history.value)
const visibleRows = computed(() => rows.value.slice(0, limit.value))
const limit = ref(20)
const showDays = ref<LibraryId>()
const loading = ref(false)
const busy = ref(false)
const error = ref('')
const notice = ref('')
let latest = 0

async function refresh() {
  const request = ++latest
  loading.value = true
  error.value = ''
  const [now, previous] = await Promise.allSettled([library.current(), library.history()])
  if (request !== latest) return
  if (now.status === 'fulfilled') current.value = now.value
  if (previous.status === 'fulfilled') history.value = previous.value
  const failed = now.status === 'rejected' ? now : previous.status === 'rejected' ? previous : undefined
  if (failed) error.value = errorText(failed.reason, '部分预约记录加载失败。')
  loading.value = false
}

function statusText(item: Reservation) {
  const statuses: Record<number, string> = { 1: '待签到', 2: '已签到', 3: '已完成', 4: '已取消', 5: '违约', 6: '已过期' }
  if (Number(item.reservation_type) === 2 && item.today_checked_in) return '今日已签到'
  return statuses[Number(item.status)] || '状态待确认'
}

function location(item: Reservation) {
  const number = item.seat?.seat_number || item.seat_number
  return [item.region_name || item.region?.name, number ? `${number}号座位` : '座位信息待确认'].filter(Boolean).join(' · ')
}

function period(item: Reservation) {
  if (item.cycle_start_date && item.cycle_end_date) return `${item.cycle_start_date} 至 ${item.cycle_end_date}`
  return item.reserve_date || item.reservation_date || item.date || '日期待确认'
}

function away(item: Reservation) {
  return Number(item.temporary_leave?.status) === 1
}

function canLeave(item: Reservation) {
  return Number(item.status) === 2 && Number(item.reservation_type) !== 2 && !away(item)
}

function canCancel(item: Reservation) {
  return Number(item.reservation_type) !== 2 && [1, 2].includes(Number(item.status))
}

async function change(item: Reservation, action: 'leave' | 'cancel') {
  if (busy.value) return
  busy.value = true
  notice.value = ''
  error.value = ''
  try {
    const label = action === 'leave' ? '暂离' : '取消预约'
    if (!await confirmAction(label, `${location(item)} · ${period(item)}`)) return
    if (action === 'leave') await library.leave(item.id)
    else await library.cancel(item.id)
    notice.value = action === 'leave' ? '已暂离，请按学校要求在时限内刷卡回馆。' : '预约已取消。'
    await refresh()
  } catch (cause) {
    error.value = errorText(cause, '预约操作失败。')
  } finally {
    busy.value = false
  }
}

watch(() => props.revision, refresh, { immediate: true })
</script>
