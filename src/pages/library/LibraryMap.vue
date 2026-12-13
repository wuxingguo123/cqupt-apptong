<template>
  <view class="lib-map">
    <view v-if="view === 'floor'">
      <view class="lib-map-controls" aria-label="选择楼层">
        <button v-for="floor in floors" :key="floor.number" class="lib-button lib-small"
          :class="{ 'lib-primary': activeFloor === floor.number }" :aria-pressed="activeFloor === floor.number"
          @click="activeFloor = floor.number">{{ floor.number }}F</button>
      </view>
      <image v-if="floorImage" class="lib-floor-image" :src="floorImage" mode="widthFix"
        :aria-label="`文峰图书馆 ${activeFloor} 楼座位区分布图`" />
      <view class="lib-map-controls" aria-label="选择区域">
        <button v-for="area in floorRegions" :key="area.id" class="lib-button lib-small" @click="$emit('region', area)">
          {{ area.name }}
        </button>
      </view>
    </view>
    <view v-else-if="region">
      <view class="lib-heading">
        <text class="lib-strong">{{ region.name }} 区域图</text>
        <view class="lib-map-actions">
          <button v-if="camera.scale > 1" class="lib-button lib-small" @click="resetMap">查看全区</button>
          <button class="lib-button lib-small" @click="$emit('floor')">查看整层</button>
        </view>
      </view>
      <view v-if="regionImage" :id="frameId" class="lib-map-frame"
        :class="{ 'lib-map-drag': camera.scale > 1 }" :style="{ paddingTop: ratio }"
        @touchstart="startTouch" @touchmove="moveTouch" @touchend="endTouch" @touchcancel="cancelTouch" @click="clickMap">
        <view class="lib-map-plane" :style="plane">
          <image class="lib-map-image" :src="regionImage" mode="aspectFit" :aria-label="`${region.name} 区域座位底图`" />
          <button v-for="point in points" :key="point.seat.id" class="lib-map-chair"
            :class="[`lib-chair-${point.state}`, { 'lib-chair-focus': sameId(focus?.id, point.seat.id) }]"
            :style="point.style" :aria-label="`${point.seat.seat_number}，${labels[point.state]}`"
            @click.stop="clickSeat(point.seat)" />
        </view>
        <text v-if="badge && focus" class="lib-map-badge" :style="badge">{{ focus.seat_number }}</text>
      </view>
      <text v-if="regionImage" class="lib-muted lib-space">双指缩放，放大后可拖动。点击座位查看编号。</text>
      <view v-if="points.length" class="lib-map-controls lib-map-key" aria-label="座位状态">
        <text><text class="lib-map-swatch lib-chair-open" />可用</text>
        <text><text class="lib-map-swatch lib-chair-taken" />已占用</text>
        <text><text class="lib-map-swatch lib-chair-disabled" />停用</text>
        <text><text class="lib-map-swatch lib-chair-unknown" />状态待查</text>
      </view>
      <view v-if="focus" class="lib-heading lib-map-summary">
        <text class="lib-strong">{{ focus.seat_number }} · {{ labels[chairState(focus)] }}</text>
        <button v-if="focusPoint" class="lib-button lib-small" @click="zoomToSeat">放大座位周边</button>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { computed, getCurrentInstance, ref, watch } from 'vue'
import { libraryMapImage } from '@/features/library'
import type { Region, Seat, Venue } from '@/features/library/api'
import { clamp, fullMap, moveMap, nearestPoint, project, type Camera, type Point } from './map-geometry'
import { sameId } from './shared'

const props = defineProps<{
  venue: Venue; regions: Region[]; region?: Region; seats: Seat[]; focus?: Seat; view: 'floor' | 'region'
}>()
const emit = defineEmits<{ (event: 'region', region: Region): void; (event: 'seat', seat: Seat): void; (event: 'floor'): void }>()

const activeFloor = ref<number>()
const camera = ref(fullMap)
const frameId = `library-seat-map-${getCurrentInstance()!.uid}`
const floors = computed(() => (props.venue.floor_maps ?? []).flatMap(floor => {
  const image = libraryMapImage(floor.image)
  const number = Number(floor.floor)
  return Number.isInteger(number) && image ? [{ number, image }] : []
}).sort((a, b) => a.number - b.number))
const floorImage = computed(() => floors.value.find(floor => floor.number === activeFloor.value)?.image)
const floorRegions = computed(() => props.regions.filter(region => Number(region.floor) === activeFloor.value)
  .sort((a, b) => a.name.localeCompare(b.name)))
const regionImage = computed(() => libraryMapImage(props.region?.background_image))
const width = computed(() => Number(props.region?.layout_width) || 892)
const height = computed(() => Number(props.region?.layout_height) || 700)
const ratio = computed(() => `${height.value / width.value * 100}%`)
const labels = { open: '可用', taken: '已占用', disabled: '停用', unknown: '状态待查' } as const

function chairState(seat: Seat): keyof typeof labels {
  if (Number(seat.status) !== 1) return 'disabled'
  if (seat.is_available === false) return 'taken'
  return seat.is_available === true ? 'open' : 'unknown'
}

const points = computed(() => props.seats.flatMap(seat => {
  if (!Number.isFinite(seat.position_x) || !Number.isFinite(seat.position_y)) return []
  const w = Number(seat.width) || 34
  const h = Number(seat.height) || 28
  const x = (Number(seat.position_x) + w / 2) / width.value
  const y = (Number(seat.position_y) + h / 2) / height.value
  if (x < 0 || y < 0 || x > 1 || y > 1) return []
  return [{
    seat, x, y, state: chairState(seat),
    style: {
      left: `${x * 100}%`, top: `${y * 100}%`,
      width: `${w / width.value * 65}%`, height: `${h / height.value * 72}%`,
      transform: `translate(-50%, -50%) rotate(${Number(seat.rotation) || 0}deg)`,
    },
  }]
}))
const focusPoint = computed(() => points.value.find(point => sameId(point.seat.id, props.focus?.id)))
const plane = computed(() => ({
  transform: `translate3d(${camera.value.x * 100}%, ${camera.value.y * 100}%, 0) scale(${camera.value.scale})`,
}))
const badge = computed(() => {
  const point = focusPoint.value
  if (!point) return
  const { x, y } = project(camera.value, point)
  if (x < 0 || x > 1 || y < 0 || y > 1) return
  return {
    left: `${clamp(x, 0.15, 0.85) * 100}%`,
    top: `${y * 100}%`,
    transform: y < 0.16 ? 'translate(-50%, 13px)' : 'translate(-50%, calc(-100% - 13px))',
  }
})

type Bounds = { left: number; top: number; width: number; height: number }
type Frame = { bounds?: Bounds; ready: Promise<Bounds | undefined> }
type Gesture = {
  frame: Frame; origin: Point; span: number; camera: Camera; moved: boolean
}
let gesture: Gesture | undefined
let lastTouch = 0
let interaction = 0

function readFrame(): Frame {
  const ready = new Promise<Bounds | undefined>(resolve => {
    uni.createSelectorQuery().select(`#${frameId}`).boundingClientRect(result => {
      if (!result || Array.isArray(result)) return resolve(undefined)
      const { left, top, width, height } = result
      resolve(left != null && top != null && width && height ? { left, top, width, height } : undefined)
    }).exec()
  })
  const frame: Frame = { ready }
  void ready.then(bounds => { frame.bounds = bounds })
  return frame
}

function local(point: Point, bounds: Bounds): Point {
  return { x: (point.x - bounds.left) / bounds.width, y: (point.y - bounds.top) / bounds.height }
}

function midpoint(first: Touch, second?: Touch): Point {
  return second
    ? { x: (first.clientX + second.clientX) / 2, y: (first.clientY + second.clientY) / 2 }
    : { x: first.clientX, y: first.clientY }
}

function spacing(first: Touch, second?: Touch) {
  return second ? Math.max(1, Math.hypot(second.clientX - first.clientX, second.clientY - first.clientY)) : 0
}

function beginTouch(touches: TouchList, frame: Frame, moved: boolean) {
  const first = touches[0]
  if (!first) return
  const second = touches[1]
  gesture = { frame, origin: midpoint(first, second), span: spacing(first, second), camera: camera.value, moved: moved || Boolean(second) }
}

function startTouch(event: TouchEvent) {
  lastTouch = Date.now()
  if (!gesture) interaction++
  beginTouch(event.touches, gesture?.frame ?? readFrame(), Boolean(gesture))
}

function moveTouch(event: TouchEvent) {
  const current = gesture
  const first = event.touches[0]
  if (!current || !first) return
  const second = event.touches[1]
  const point = midpoint(first, second)
  if (Math.hypot(point.x - current.origin.x, point.y - current.origin.y) > 6) current.moved = true
  const bounds = current.frame.bounds
  if (!bounds || !current.moved) return
  const scale = second && current.span ? current.camera.scale * spacing(first, second) / current.span : current.camera.scale
  camera.value = moveMap(current.camera, local(current.origin, bounds), local(point, bounds), scale)
}

function endTouch(event: TouchEvent) {
  lastTouch = Date.now()
  const current = gesture
  if (!current) return
  if (event.touches.length) {
    beginTouch(event.touches, current.frame, true)
    return
  }
  gesture = undefined
  const end = event.changedTouches[0]
  if (!current.moved && end && Math.hypot(end.clientX - current.origin.x, end.clientY - current.origin.y) <= 6) {
    void locate(midpoint(end), current.frame, interaction)
  }
}

function cancelTouch() {
  lastTouch = Date.now()
  gesture = undefined
  interaction++
}

async function locate(point: Point, frame: Frame, request: number) {
  const bounds = frame.bounds ?? await frame.ready
  if (!bounds || request !== interaction) return
  const seat = nearestPoint(points.value, camera.value, local(point, bounds), bounds.width, bounds.height)
  if (seat) emit('seat', seat.seat)
}

function clickMap(event: MouseEvent) {
  if (Date.now() - lastTouch < 450 || !Number.isFinite(event.clientX) || !Number.isFinite(event.clientY)) return
  void locate({ x: event.clientX, y: event.clientY }, readFrame(), ++interaction)
}

function clickSeat(seat: Seat) {
  if (Date.now() - lastTouch >= 450) emit('seat', seat)
}

function zoomToSeat() {
  const point = focusPoint.value
  if (point) camera.value = moveMap(fullMap, point, { x: 0.5, y: 0.5 }, Math.max(2.5, camera.value.scale))
}

function resetMap() {
  gesture = undefined
  interaction++
  camera.value = fullMap
}

watch([() => props.venue.id, () => props.region?.id], () => {
  const number = Number(props.region?.floor)
  activeFloor.value = floors.value.find(floor => floor.number === number)?.number ?? floors.value[0]?.number
  resetMap()
}, { immediate: true })
watch(() => props.view, resetMap)
</script>
