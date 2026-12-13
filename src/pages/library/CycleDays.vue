<template>
  <view class="lib-cycle-days">
    <view class="lib-heading">
      <text class="lib-strong">每日签到记录</text>
      <button class="lib-button lib-small" @click="$emit('close')">收起</button>
    </view>
    <text v-if="loading" class="lib-muted">正在加载…</text>
    <view v-else-if="error" class="lib-alert">
      <text class="lib-error">{{ error }}</text>
      <button class="lib-button lib-small" @click="load">重试</button>
    </view>
    <text v-else-if="!days.length" class="lib-muted">暂无签到记录。</text>
    <view v-for="day in days" :key="day.reserve_date" class="lib-line">
      <text class="lib-strong">{{ day.reserve_date }}</text>
      <text class="lib-muted">
        {{ day.check_in_time ? '签到 ' + timeText(day.check_in_time) : '未签到' }}
        {{ day.check_out_time ? ' · 签退 ' + timeText(day.check_out_time) : '' }}
        {{ day.study_minutes != null ? ' · ' + day.study_minutes + ' 分钟' : '' }}
      </text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, watch } from 'vue'
import { library, type CycleDay, type LibraryId } from '@/features/library/api'
import { errorText, timeText } from './shared'

const props = defineProps<{ id: LibraryId }>()
defineEmits<{ (event: 'close'): void }>()
const days = ref<CycleDay[]>([])
const loading = ref(false)
const error = ref('')
let latest = 0

async function load() {
  const request = ++latest
  days.value = []
  error.value = ''
  loading.value = true
  try {
    const result = await library.cycleDays(props.id)
    if (request === latest) days.value = result
  } catch (cause) {
    if (request === latest) error.value = errorText(cause, '签到记录加载失败。')
  } finally {
    if (request === latest) loading.value = false
  }
}

watch(() => props.id, load, { immediate: true })
</script>
