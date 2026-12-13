<template>
  <view class="lib-card">
    <view class="lib-heading"><text class="lib-title">预约时段</text><text class="lib-muted">最长 {{ maxDuration / 60 }} 小时</text></view>
    <view class="lib-fields lib-three">
      <view>
        <text class="lib-label">日期</text>
        <picker mode="date" :value="date" :start="clock.date" :end="lastDate" @change="date = String($event.detail.value)">
          <view class="lib-field lib-picker">{{ date }}</view>
        </picker>
      </view>
      <view>
        <text class="lib-label">开始</text>
        <picker mode="time" :value="start" @change="start = String($event.detail.value)">
          <view class="lib-field lib-picker">{{ start }}</view>
        </picker>
      </view>
      <view>
        <text class="lib-label">结束</text>
        <picker mode="time" :value="end" @change="end = String($event.detail.value)">
          <view class="lib-field lib-picker">{{ end }}</view>
        </picker>
      </view>
    </view>
    <text v-if="timeError" class="lib-error lib-space" role="status">{{ timeError }}</text>
  </view>
  <SeatChooser :active="active" :eligible="eligible" :initial="initial" :slot="slot" @select="select" />
  <view v-if="selected" class="lib-card lib-selection">
    <view class="lib-heading lib-wrap">
      <view>
        <text class="lib-title">{{ selected.seat.seat_number }}号座位</text>
        <text class="lib-muted lib-space">{{ selected.venue.name }} · {{ selected.region.name }}</text>
        <text class="lib-muted">{{ date }} · {{ start }}–{{ end }}</text>
      </view>
      <button class="lib-button" :disabled="busy || checkingFavorite" @click="toggleFavorite">
        {{ checkingFavorite ? '查询收藏…' : !favoriteKnown ? '重试收藏查询' : favoriteId != null ? '取消收藏' : '收藏座位' }}
      </button>
    </view>
    <button class="lib-button lib-primary lib-full" :disabled="busy || !slot" @click="reserve">
      {{ busy ? '处理中…' : '提交预约' }}
    </button>
  </view>
  <view v-if="message || error" class="lib-card">
    <text v-if="message" class="lib-success" role="status">{{ message }}</text>
    <text v-if="error" class="lib-error" role="status">{{ error }}</text>
  </view>
</template>

<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { library, type LibraryId, type SeatLocation } from '@/features/library/api'
import SeatChooser from './SeatChooser.vue'
import { addDays, campusClock, confirmAction, errorText, timeMinutes, type SeatSlot, type SelectedSeat } from './shared'

const props = defineProps<{ active: boolean; eligible: boolean; initial?: SeatLocation; favoriteRevision: number }>()
const emit = defineEmits<{ (event: 'reserved'): void; (event: 'favoriteChanged'): void }>()
const clock = ref(campusClock())
const date = ref(clock.value.date)
const start = ref('08:00')
const end = ref('09:00')
const advanceDays = ref(2)
const maxDuration = ref(240)
const lastDate = computed(() => addDays(clock.value.date, advanceDays.value))
const selected = ref<SelectedSeat>()
const busy = ref(false)
const checkingFavorite = ref(false)
const favoriteId = ref<LibraryId>()
const favoriteKnown = ref(false)
const message = ref('')
const error = ref('')
let favoriteRequest = 0

const timeError = computed(() => {
  if (date.value < clock.value.date || date.value > lastDate.value) return '请选择可预约范围内的日期。'
  const duration = timeMinutes(end.value) - timeMinutes(start.value)
  if (duration <= 0) return '结束时间必须晚于开始时间。'
  if (duration > maxDuration.value) return '所选时段超过学校允许的最长时长。'
  if (date.value === clock.value.date && start.value <= clock.value.time) return '今天的开始时间必须晚于当前时间。'
  return ''
})
const slot = computed<SeatSlot | undefined>(() => timeError.value ? undefined : {
  date: date.value, start_time: start.value + ':00', end_time: end.value + ':00',
})

function defaultTime() {
  const next = Math.max(8 * 60, (Math.floor(timeMinutes(clock.value.time) / 30) + 1) * 30)
  if (next >= 22 * 60 && advanceDays.value > 0) {
    date.value = addDays(clock.value.date, 1)
    return
  }
  const format = (minutes: number) => `${String(Math.floor(minutes / 60)).padStart(2, '0')}:${minutes % 60 ? '30' : '00'}`
  if (next < 23 * 60) {
    start.value = format(next)
    end.value = format(next + 60)
  }
}

function select(value?: SelectedSeat) {
  favoriteRequest++
  selected.value = value
  favoriteId.value = undefined
  favoriteKnown.value = false
  checkingFavorite.value = false
  if (value) void checkFavorite(value)
}

async function checkFavorite(value: SelectedSeat) {
  const request = ++favoriteRequest
  checkingFavorite.value = true
  try {
    const favorite = await library.favorite(value.seat.id)
    if (request !== favoriteRequest) return
    favoriteId.value = favorite?.id
    favoriteKnown.value = true
  } catch (cause) {
    if (request === favoriteRequest) error.value = errorText(cause, '收藏状态加载失败。')
  } finally {
    if (request === favoriteRequest) checkingFavorite.value = false
  }
}

async function toggleFavorite() {
  const value = selected.value
  if (!value || busy.value || checkingFavorite.value) return
  message.value = ''
  error.value = ''
  if (!favoriteKnown.value) {
    await checkFavorite(value)
    return
  }
  busy.value = true
  const id = favoriteId.value
  favoriteKnown.value = false
  try {
    if (id == null) await library.addFavorite(value.seat.id, value.venue.id)
    else await library.removeFavorite(id)
    emit('favoriteChanged')
    message.value = id == null ? '已收藏座位。' : '已取消收藏。'
  } catch (cause) {
    error.value = errorText(cause, '收藏操作失败。')
  } finally {
    if (selected.value?.seat.id === value.seat.id) await checkFavorite(value)
    busy.value = false
  }
}

async function reserve() {
  const value = selected.value
  const time = slot.value
  if (!value || !time || busy.value) return
  busy.value = true
  error.value = ''
  message.value = ''
  try {
    const confirmed = await confirmAction('确认预约',
      `${value.venue.name} · ${value.region.name} · ${value.seat.seat_number}号\n${time.date} ${time.start_time.slice(0, 5)}–${time.end_time.slice(0, 5)}`)
    if (!confirmed || value !== selected.value || time !== slot.value) return
    const now = campusClock()
    if (time.date < now.date || (time.date === now.date && time.start_time.slice(0, 5) <= now.time)) {
      clock.value = now
      return
    }
    await library.reserve({ seat_id: value.seat.id, reserve_date: time.date, start_time: time.start_time, end_time: time.end_time })
    emit('reserved')
  } catch (cause) {
    error.value = errorText(cause, '提交预约失败。')
  } finally {
    busy.value = false
  }
}

defaultTime()
watch(() => props.favoriteRevision, () => {
  if (selected.value && !busy.value) void checkFavorite(selected.value)
})
onMounted(async () => {
  try {
    const rules = await library.rules()
    if (Number.isInteger(rules?.advance_days) && rules.advance_days! >= 0 && rules.advance_days! <= 90) {
      advanceDays.value = rules.advance_days!
    }
    if (Number(rules?.max_duration_minutes) > 0) maxDuration.value = Number(rules.max_duration_minutes)
  } catch { /* Use the same defaults as the school's web flow while rules are unavailable. */ }
})
</script>
