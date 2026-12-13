<template>
  <view class="lib-card">
    <view class="lib-heading">
      <text class="lib-title">{{ cycle ? '选择周期座位' : '选择座位' }}</text>
      <button v-if="regionId" class="lib-button lib-small" :disabled="loadingSeats" @click="loadSeats(true)">刷新</button>
    </view>
    <view v-if="!cycle" class="lib-search">
      <input v-model.trim="keyword" class="lib-field" placeholder="搜索座位号" confirm-type="search" @confirm="search" />
      <button class="lib-button lib-small" :disabled="searching || !keyword" @click="search">搜索</button>
    </view>
    <text v-if="searchError" class="lib-error" role="status">{{ searchError }}</text>
    <view v-if="matches.length" class="lib-list">
      <button v-for="match in matches" :key="match.seat_id" class="lib-result" @click="selectLocation(match)">
        <text class="lib-strong">{{ match.seat_number }}号</text>
        <text class="lib-muted">{{ match.venue_name }} · {{ match.region_name }} ›</text>
      </button>
    </view>
    <text v-if="loadingVenues" class="lib-muted">正在加载场馆…</text>
    <view v-else-if="venues.length" class="lib-fields">
      <view>
        <text class="lib-label">场馆</text>
        <picker :range="venues" range-key="name" :value="venueIndex" @change="chooseVenue">
          <view class="lib-field lib-picker">{{ venue?.name || '选择场馆' }} <text>⌄</text></view>
        </picker>
      </view>
      <view>
        <text class="lib-label">区域</text>
        <picker :range="regionNames" :value="regionIndex" :disabled="!regions.length" @change="chooseRegion">
          <view class="lib-field lib-picker">{{ regionNames[regionIndex] || (loadingRegions ? '正在加载…' : '暂无区域') }} <text>⌄</text></view>
        </picker>
      </view>
    </view>
    <text v-if="venue?.opening_hours || (venue?.open_time && venue?.close_time)" class="lib-muted lib-space">
      开放时段 {{ venue?.opening_hours || (venue?.open_time + '–' + venue?.close_time) }}
    </text>
    <view v-if="venueError" class="lib-alert">
      <text class="lib-error">{{ venueError }}</text>
      <button class="lib-button lib-small" @click="loadVenues">重试</button>
    </view>
    <view v-if="regionError" class="lib-alert">
      <text class="lib-error">{{ regionError }}</text>
      <button class="lib-button lib-small" @click="loadRegions">重试</button>
    </view>
    <text v-if="seatError" class="lib-error lib-space" role="status">{{ seatError }}</text>
    <text v-if="focusMessage" class="lib-muted lib-space" role="status">{{ focusMessage }}</text>
    <LibraryMap v-if="venue && venue.floor_maps?.length" :venue="venue" :regions="regions"
      :region="regions[regionIndex]" :seats="seats" :focus="focused" :view="mapView"
      @region="openRegion" @seat="focusSeat" @floor="mapView = 'floor'" />
    <text v-if="loadingSeats && !seats.length" class="lib-muted lib-space" role="status">正在查询座位…</text>
    <text v-else-if="regionId && !cycle && !slot" class="lib-muted lib-space">选择有效时段后显示座位。</text>
    <text v-else-if="regionId && !seats.length && !seatError" class="lib-muted lib-space">该区域暂无{{ cycle ? '周期' : '' }}座位。</text>
    <template v-else-if="seats.length && (!venue?.floor_maps?.length || mapView === 'region')">
      <text class="lib-muted lib-space">可选 {{ availableCount }} 个 · 共 {{ seats.length }} 个</text>
      <view class="lib-seats" :style="{ gridTemplateColumns: `repeat(${seatsPerRow}, minmax(0, 1fr))` }">
        <button v-for="seat in visibleSeats" :key="seat.id" class="lib-seat"
          :class="{ 'lib-selected': sameId(seat.id, selected?.id), 'lib-seat-taken': isOccupied(seat) }"
          :disabled="!canSelect(seat)" :aria-pressed="sameId(seat.id, selected?.id)" @click="focusSeat(seat)">
          {{ seat.seat_number }}
        </button>
      </view>
      <button v-if="seats.length > visibleCount" class="lib-button lib-more" @click="visibleRows += rowsPerPage">显示更多位置</button>
    </template>
  </view>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { library, type LibraryId, type Region, type Seat, type SeatLocation, type Venue } from '@/features/library/api'
import LibraryMap from './LibraryMap.vue'
import { errorText, sameId, type SeatSlot, type SelectedSeat } from './shared'

const props = defineProps<{ cycle?: boolean; active?: boolean; eligible: boolean; slot?: SeatSlot; initial?: SeatLocation }>()
const emit = defineEmits<{ (event: 'select', selection?: SelectedSeat): void }>()
const venues = ref<Venue[]>([])
const regions = ref<Region[]>([])
const seats = ref<Seat[]>([])
const venueId = ref<LibraryId>()
const regionId = ref<LibraryId>()
const selected = ref<Seat>()
const target = ref<SeatLocation | undefined>(props.initial)
const focused = ref<Seat>()
const mapView = ref<'floor' | 'region'>(props.initial ? 'region' : 'floor')
const keyword = ref('')
const matches = ref<SeatLocation[]>([])
const searching = ref(false)
const searchError = ref('')
const venueError = ref('')
const regionError = ref('')
const seatError = ref('')
const focusMessage = ref('')
const loadingVenues = ref(false)
const loadingRegions = ref(false)
const loadingSeats = ref(false)
const seatsPerRow = 5
const rowsPerPage = 5
const visibleRows = ref(rowsPerPage)
let regionRequest = 0
let seatRequest = 0
let refreshTimer: ReturnType<typeof setInterval> | undefined

const venueIndex = computed(() => venues.value.findIndex(item => sameId(item.id, venueId.value)))
const venue = computed(() => venues.value[venueIndex.value])
const regionIndex = computed(() => regions.value.findIndex(item => sameId(item.id, regionId.value)))
const regionNames = computed(() => regions.value.map(item => item.floor ? `${item.floor}层 · ${item.name}` : item.name))
const visibleCount = computed(() => visibleRows.value * seatsPerRow)
const visibleSeats = computed(() => seats.value.slice(0, visibleCount.value))
const availableCount = computed(() => seats.value.filter(canSelect).length)

function canSelect(seat: Seat) {
  const available = props.cycle ? seat.is_available !== false : Boolean(props.slot) && seat.is_available === true
  return Number(seat.status) === 1 && available && (Number(seat.type) !== 2 || props.eligible)
}

function isOccupied(seat: Seat) {
  return Number(seat.status) === 1 && seat.is_available === false
}

function focusSeat(seat: Seat) {
  focused.value = seat
  mapView.value = 'region'
  focusMessage.value = ''
  selectSeat(canSelect(seat) ? seat : undefined)
}

function selectSeat(seat?: Seat) {
  const area = regions.value[regionIndex.value]
  const hall = venue.value
  selected.value = seat
  emit('select', seat && hall && area ? { seat, venue: hall, region: area } : undefined)
}

async function loadVenues() {
  if (loadingVenues.value) return
  loadingVenues.value = true
  venueError.value = ''
  try {
    venues.value = await library.venues()
    const requested = target.value?.venue_id
    const match = venues.value.find(item => sameId(item.id, requested))
    if (requested != null && !match) {
      focusMessage.value = '该座位的场馆当前不可用。'
      target.value = undefined
    }
    venueId.value = match?.id ?? venues.value[0]?.id
    if (!venues.value.length) venueError.value = '学校暂未返回可预约的场馆。'
    await loadRegions()
  } catch (error) {
    venueError.value = errorText(error, '场馆加载失败。')
  } finally {
    loadingVenues.value = false
  }
}

async function loadRegions() {
  const request = ++regionRequest
  const hall = venueId.value
  regionError.value = ''
  regions.value = []
  regionId.value = undefined
  clearSeats()
  if (hall == null) return
  loadingRegions.value = true
  try {
    const results = await library.regions(hall)
    if (request !== regionRequest) return
    regions.value = results
    const requested = target.value?.region_id
    const match = results.find(item => sameId(item.id, requested))
    if (requested != null && !match) {
      focusMessage.value = '该座位的区域当前不可用。'
      target.value = undefined
    }
    regionId.value = match?.id ?? results[0]?.id
    void loadSeats()
  } catch (error) {
    if (request === regionRequest) regionError.value = errorText(error, '区域加载失败。')
  } finally {
    if (request === regionRequest) loadingRegions.value = false
  }
}

function clearSeats() {
  seatRequest++
  selectSeat()
  focused.value = undefined
  seats.value = []
  seatError.value = ''
  loadingSeats.value = false
  visibleRows.value = rowsPerPage
}

async function loadSeats(retain = false) {
  if (retain && loadingSeats.value) return
  const previous = focused.value?.id ?? selected.value?.id
  const previousSelection = selected.value?.id
  if (!retain) clearSeats()
  const request = ++seatRequest
  const region = regionId.value
  const params = props.cycle ? { for_cycle: true } as const : props.slot
  if (region == null) return
  seatError.value = ''
  loadingSeats.value = true
  try {
    const results = await library.seats(region, params)
    if (request !== seatRequest) return
    seats.value = results.filter(seat => seat.device_type === 'seat' && (!props.cycle || Number(seat.type) === 2))
    const desired = target.value?.seat_id ?? focused.value?.id ?? previous
    const seat = seats.value.find(seat => sameId(seat.id, desired))
    focused.value = seat
    if (seat && canSelect(seat)) {
      if (target.value || (!retain && sameId(seat.id, previousSelection))) selectSeat(seat)
    } else if (selected.value) {
      selectSeat()
    }
    if (target.value) {
      focusMessage.value = seat && canSelect(seat) ? '' : '该座位在当前条件下不可预约。'
      target.value = undefined
    }
  } catch (error) {
    if (request === seatRequest) seatError.value = errorText(error, '座位加载失败。')
  } finally {
    if (request === seatRequest) loadingSeats.value = false
  }
}

function chooseVenue(event: { detail: { value: number | string } }) {
  target.value = undefined
  focusMessage.value = ''
  venueId.value = venues.value[Number(event.detail.value)]?.id
  mapView.value = 'floor'
  void loadRegions()
}

function chooseRegion(event: { detail: { value: number | string } }) {
  const area = regions.value[Number(event.detail.value)]
  if (area) openRegion(area)
}

function openRegion(area: Region) {
  target.value = undefined
  focusMessage.value = ''
  mapView.value = 'region'
  if (!sameId(regionId.value, area.id)) {
    clearSeats()
    regionId.value = area.id
    void loadSeats()
  }
}

async function search() {
  const term = keyword.value.trim()
  if (!term || searching.value) return
  searching.value = true
  searchError.value = ''
  matches.value = []
  try {
    const results = await library.search(term)
    if (term !== keyword.value.trim()) return
    matches.value = results
    if (!results.length) searchError.value = '没有找到匹配的座位。'
  } catch (error) {
    searchError.value = errorText(error, '座位搜索失败。')
  } finally {
    searching.value = false
  }
}

function selectLocation(location: SeatLocation) {
  const hall = venues.value.find(item => sameId(item.id, location.venue_id))
  if (!hall) {
    searchError.value = '该座位的场馆当前不可用。'
    return
  }
  matches.value = []
  focusMessage.value = ''
  target.value = location
  mapView.value = 'region'
  if (sameId(venueId.value, hall.id)) {
    const area = regions.value.find(item => sameId(item.id, location.region_id))
    if (area) {
      clearSeats()
      regionId.value = area.id
      void loadSeats()
      return
    }
  }
  venueId.value = hall.id
  void loadRegions()
}

watch(() => props.slot, () => { if (!props.cycle) void loadSeats() })
watch(keyword, () => {
  matches.value = []
  searchError.value = ''
})
onMounted(() => {
  void loadVenues()
  if (!props.cycle) {
    refreshTimer = setInterval(() => {
      if (props.active && props.slot && mapView.value === 'region') void loadSeats(true)
    }, 30_000)
  }
})
onUnmounted(() => {
  regionRequest++
  seatRequest++
  if (refreshTimer !== undefined) clearInterval(refreshTimer)
})
</script>
