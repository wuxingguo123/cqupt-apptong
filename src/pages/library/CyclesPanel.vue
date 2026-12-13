<template>
  <view class="lib-card">
    <view class="lib-heading">
      <text class="lib-title">我的周期预约</text>
      <button class="lib-button lib-small" :disabled="loading || busy" @click="refresh">刷新</button>
    </view>
    <text v-if="notice" class="lib-success" role="status">{{ notice }}</text>
    <text v-if="error" class="lib-error" role="status">{{ error }}</text>
    <text v-if="loading" class="lib-muted" role="status">正在查询周期预约…</text>
    <text v-else-if="!cycles.length && !error" class="lib-muted">暂无周期预约。</text>
    <view v-for="cycle in cycles" :key="cycle.id" class="lib-line lib-record">
      <view class="lib-heading">
        <text class="lib-strong">{{ cycle.seat_number ? cycle.seat_number + '号座位' : '座位 ' + cycle.seat_id }}</text>
        <text class="lib-status">{{ statusText(cycle.status) }}</text>
      </view>
      <text v-if="cycle.venue_name || cycle.region_name" class="lib-muted">
        {{ [cycle.venue_name, cycle.region_name].filter(Boolean).join(' · ') }}
      </text>
      <text class="lib-muted">{{ cycle.start_date }} 至 {{ cycle.end_date }}</text>
      <text class="lib-muted">每日 {{ timeText(cycle.daily_start_time) }}–{{ timeText(cycle.daily_end_time) }}</text>
      <text v-if="Number(cycle.status) === 1 && assessed(cycle)" class="lib-status">
        按学校规则考核续约{{ options?.weekly_hours ? ' · 每周 ' + options.weekly_hours + ' 小时' : '' }}
      </text>
      <view class="lib-actions">
        <button v-if="!sameId(showDays, cycle.id)" class="lib-button lib-small" @click="showDays = cycle.id">每日记录</button>
        <template v-if="Number(cycle.status) === 1 && options && !assessed(cycle)">
          <button class="lib-button lib-small" :disabled="busy || loading" @click="change(cycle, 'renew')">续约</button>
          <button class="lib-button lib-small lib-danger" :disabled="busy || loading" @click="change(cycle, 'cancel')">取消周期</button>
        </template>
      </view>
      <CycleDays v-if="sameId(showDays, cycle.id)" :id="cycle.id" @close="showDays = undefined" />
    </view>
  </view>
  <view v-if="!eligible" class="lib-card">
    <text class="lib-title">创建周期预约</text>
    <text class="lib-muted lib-space">学校当前未为此账号开放考研周期预约。</text>
  </view>
  <template v-else-if="options">
    <view class="lib-card">
      <view class="lib-heading"><text class="lib-title">创建周期预约</text></view>
      <view class="lib-fields">
        <view>
          <text class="lib-label">开始日期</text>
          <picker mode="date" :value="date" :start="today" :end="addDays(today, 6)" @change="date = String($event.detail.value)">
            <view class="lib-field lib-picker">{{ date }}</view>
          </picker>
        </view>
        <view>
          <text class="lib-label">天数（{{ options.min_days }}–{{ options.max_days }}）</text>
          <input v-model="duration" class="lib-field" type="number" />
        </view>
        <view>
          <text class="lib-label">每日开始</text>
          <picker :range="times" :value="times.indexOf(start)" @change="start = times[Number($event.detail.value)]">
            <view class="lib-field lib-picker">{{ start }}</view>
          </picker>
        </view>
        <view>
          <text class="lib-label">每日结束</text>
          <picker :range="times" :value="times.indexOf(end)" @change="end = times[Number($event.detail.value)]">
            <view class="lib-field lib-picker">{{ end }}</view>
          </picker>
        </view>
      </view>
      <text v-if="endDate" class="lib-muted lib-space">预约至 {{ endDate }}</text>
      <text v-if="validation" class="lib-error lib-space">{{ validation }}</text>
    </view>
    <SeatChooser :key="pickerVersion" cycle :eligible="eligible" @select="selected = $event" />
    <view v-if="selected" class="lib-card lib-selection">
      <text class="lib-title">{{ selected.seat.seat_number }}号周期座位</text>
      <text class="lib-muted lib-space">{{ selected.venue.name }} · {{ selected.region.name }}</text>
      <button class="lib-button lib-primary lib-full" :disabled="busy || loading || !endDate || !!validation" @click="create">
        {{ busy ? '处理中…' : '提交周期预约' }}
      </button>
      <text v-if="error" class="lib-error lib-space" role="status">{{ error }}</text>
    </view>
  </template>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { library, type Cycle, type CycleOptions, type LibraryId } from '@/features/library/api'
import SeatChooser from './SeatChooser.vue'
import CycleDays from './CycleDays.vue'
import { addDays, campusClock, confirmAction, errorText, sameId, timeMinutes, timeText, type SelectedSeat } from './shared'

const props = defineProps<{ revision: number; eligible: boolean }>()
const emit = defineEmits<{ (event: 'changed'): void }>()
const cycles = ref<Cycle[]>([])
const options = ref<CycleOptions>()
const selected = ref<SelectedSeat>()
const pickerVersion = ref(0)
const showDays = ref<LibraryId>()
const today = ref(campusClock().date)
const date = ref(today.value)
const duration = ref<number | string>('')
const start = ref('')
const end = ref('')
const loading = ref(false)
const busy = ref(false)
const error = ref('')
const notice = ref('')
let latest = 0

const times = computed(() => {
  if (!options.value) return []
  const result: string[] = []
  const first = timeMinutes(options.value.daily_start)
  const last = timeMinutes(options.value.daily_end)
  for (let minute = first; minute <= last; minute += 30) {
    result.push(`${String(Math.floor(minute / 60)).padStart(2, '0')}:${String(minute % 60).padStart(2, '0')}`)
  }
  return result
})
const validation = computed(() => {
  const rules = options.value
  if (!rules) return '正在等待学校的周期预约规则。'
  if (date.value < today.value || date.value > addDays(today.value, 6)) return '请选择七天内的起始日期。'
  const days = Number(duration.value)
  if (!Number.isInteger(days) || days < rules.min_days || days > rules.max_days) return '请输入学校允许的预约天数。'
  if (start.value >= end.value || !times.value.includes(start.value) || !times.value.includes(end.value)) {
    return '结束时间必须晚于开始时间，并且在每日开放时段内。'
  }
  return ''
})
const endDate = computed(() => validation.value ? '' : addDays(date.value, Number(duration.value) - 1))

function setOptions(rules: CycleOptions) {
  const first = timeMinutes(rules?.daily_start ?? '')
  const last = timeMinutes(rules?.daily_end ?? '')
  if (!Number.isInteger(rules?.min_days) || !Number.isInteger(rules?.max_days) || rules.min_days < 1
    || rules.max_days < rules.min_days || !(first >= 0 && last <= 1440 && last - first >= 30)) {
    throw new Error('学校返回的周期预约规则格式异常。')
  }
  options.value = rules
  if (!duration.value) duration.value = rules.min_days
  if (!times.value.includes(start.value)) start.value = times.value[0]
  if (!times.value.includes(end.value)) end.value = times.value[times.value.length - 1]
}

async function refresh() {
  const request = ++latest
  today.value = campusClock().date
  loading.value = true
  error.value = ''
  const [records, rules] = await Promise.allSettled([library.cycles(), library.cycleOptions()])
  if (request !== latest) return
  try {
    if (records.status === 'fulfilled') cycles.value = records.value
    else error.value = errorText(records.reason, '周期预约记录加载失败。')
    if (rules.status === 'fulfilled') setOptions(rules.value)
    else if (props.eligible) throw rules.reason
  } catch (cause) {
    options.value = undefined
    error.value ||= errorText(cause, '周期预约规则加载失败。')
  } finally {
    loading.value = false
  }
}

function assessed(cycle: Cycle) {
  const cutoff = options.value?.assess_cutoff
  return Boolean(cutoff && cycle.start_date >= cutoff)
}

function statusText(status: number) {
  const statuses: Record<number, string> = { 1: '进行中', 2: '已到期', 3: '已取消', 4: '考核未达标' }
  return statuses[Number(status)] || '状态待确认'
}

async function change(cycle: Cycle, action: 'renew' | 'cancel') {
  if (busy.value || loading.value || Number(cycle.status) !== 1 || !options.value || assessed(cycle)) return
  busy.value = true
  notice.value = ''
  error.value = ''
  try {
    if (!await confirmAction(action === 'renew' ? '确认续约' : '取消周期预约', `${cycle.start_date} 至 ${cycle.end_date}`)) return
    if (action === 'renew') await library.renewCycle(cycle.id)
    else await library.cancelCycle(cycle.id)
    notice.value = action === 'renew' ? '周期预约已续约。' : '周期预约已取消。'
    emit('changed')
    await refresh()
  } catch (cause) {
    error.value = errorText(cause, '周期预约操作失败。')
  } finally {
    busy.value = false
  }
}

async function create() {
  const place = selected.value
  if (!place || busy.value || loading.value || validation.value) return
  const payload = {
    seat_id: place.seat.id, start_date: date.value, end_date: endDate.value,
    daily_start_time: start.value, daily_end_time: end.value,
  }
  busy.value = true
  notice.value = ''
  error.value = ''
  try {
    const description = `${place.venue.name} · ${place.region.name} · ${place.seat.seat_number}号\n${payload.start_date} 至 ${payload.end_date}，每日 ${payload.daily_start_time}–${payload.daily_end_time}`
    if (!await confirmAction('确认周期预约', description)) return
    if (place !== selected.value || payload.start_date < campusClock().date || validation.value) return
    await library.createCycle(payload)
    notice.value = '周期预约已提交。'
    selected.value = undefined
    pickerVersion.value++
    emit('changed')
    await refresh()
    uni.pageScrollTo({ scrollTop: 0, duration: 180 })
  } catch (cause) {
    error.value = errorText(cause, '创建周期预约失败。')
  } finally {
    busy.value = false
  }
}

watch(() => props.revision, refresh, { immediate: true })
</script>
