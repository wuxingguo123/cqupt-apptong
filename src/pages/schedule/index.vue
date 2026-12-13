<template>
  <view class="schedule-page">
    <SchedulePanel ref="schedule" />
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import SchedulePanel from './SchedulePanel.vue'

const schedule = ref<InstanceType<typeof SchedulePanel>>()
onShow(() => schedule.value?.resume())
</script>

<style scoped>
.schedule-page {
  height: calc(100vh - var(--window-top, 0px) - var(--window-bottom, 0px));
}
</style>
