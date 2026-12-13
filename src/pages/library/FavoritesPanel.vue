<template>
  <view class="lib-card">
    <view class="lib-heading">
      <text class="lib-title">收藏座位</text>
      <button class="lib-button lib-small" :disabled="loading || busy" @click="refresh">刷新</button>
    </view>
    <text v-if="error" class="lib-error" role="status">{{ error }}</text>
    <text v-if="notice" class="lib-success" role="status">{{ notice }}</text>
    <text v-if="loading" class="lib-muted">正在查询收藏…</text>
    <text v-else-if="!favorites.length && !error" class="lib-muted">暂无收藏。选座后可收藏常用座位。</text>
    <view v-for="item in favorites" :key="item.id" class="lib-line">
      <text class="lib-strong">{{ item.seat_number || item.seatNumber || item.seat_id || item.seatId }}号座位</text>
      <text class="lib-muted">{{ [item.venue_name || item.venueName, item.region_name || item.regionName].filter(Boolean).join(' · ') }}</text>
      <view class="lib-actions">
        <button class="lib-button lib-small" @click="open(item)">查看可约时段</button>
        <button class="lib-button lib-small lib-danger" :disabled="busy || loading" @click="remove(item)">取消收藏</button>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, watch } from 'vue'
import { library, type Favorite, type SeatLocation } from '@/features/library/api'
import { errorText } from './shared'

const props = defineProps<{ revision: number }>()
const emit = defineEmits<{ (event: 'open', item: SeatLocation): void; (event: 'changed'): void }>()
const favorites = ref<Favorite[]>([])
const loading = ref(false)
const busy = ref(false)
const error = ref('')
const notice = ref('')
let latest = 0

async function refresh() {
  const request = ++latest
  loading.value = true
  error.value = ''
  try {
    const entries = await library.favorites()
    if (request === latest) favorites.value = entries
  } catch (cause) {
    if (request === latest) error.value = errorText(cause, '收藏列表加载失败。')
  } finally {
    if (request === latest) loading.value = false
  }
}

function open(item: Favorite) {
  const seat = item.seat_id ?? item.seatId
  const venue = item.venue_id ?? item.venueId
  const region = item.region_id ?? item.regionId
  if (seat == null || venue == null || region == null) {
    error.value = '此收藏缺少座位位置，请在选座页搜索座位号。'
    return
  }
  emit('open', { seat_id: seat, venue_id: venue, region_id: region, seat_number: item.seat_number ?? item.seatNumber })
}

async function remove(item: Favorite) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  notice.value = ''
  try {
    await library.removeFavorite(item.id)
    favorites.value = favorites.value.filter(favorite => favorite.id !== item.id)
    notice.value = '已取消收藏。'
    emit('changed')
  } catch (cause) {
    error.value = errorText(cause, '取消收藏失败。')
  } finally {
    busy.value = false
  }
}

watch(() => props.revision, refresh, { immediate: true })
</script>
