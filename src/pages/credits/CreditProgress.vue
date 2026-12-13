<template>
  <view class="progress" :class="{ prominent: legend }">
    <view class="track" :aria-label="description">
      <view class="passed" :style="{ width: width(passed) }" />
      <view class="studying" :style="{ width: width(projected, passed) }" />
      <view class="failed" :style="{ width: width(failed, earned) }" />
    </view>
    <view v-if="legend" class="legend">
      <view><view class="dot passed" />已通过 {{ passed }}</view>
      <view><view class="dot studying" />在修 {{ projected }}</view>
      <view><view class="dot failed" />未通过 {{ failed }}</view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { rounded } from '@/features/credits/audit'

const props = defineProps<{ earned: number; projected: number; failed: number; goal: number; legend?: boolean }>()
const passed = computed(() => rounded(props.earned - props.projected))
const description = computed(() => `已通过 ${passed.value} 分，在修 ${props.projected} 分，未通过 ${props.failed} 分，目标 ${props.goal} 分`)

function width(amount: number, offset = 0) {
  if (!props.goal) return '0%'
  return Math.max(0, Math.min(amount, props.goal - offset)) / props.goal * 100 + '%'
}
</script>

<style scoped>
.track { display: flex; height: 7px; border-radius: 8px; overflow: hidden; background: #eaf0ed; }
.passed { background: #199467; }
.studying { background: #8495ad; }
.failed { background: #df5055; }
.prominent { margin: 10px 0 8px; }
.prominent .track { height: 10px; background: #ffffff2b; }
.prominent .passed { background: #84efb4; }
.prominent .studying { background: #c4cee2; }
.prominent .failed { background: #ff8985; }
.legend { display: flex; flex-wrap: wrap; justify-content: space-between; margin-top: 8px; font-size: 12px; }
.legend > view { display: flex; align-items: center; white-space: nowrap; }
.dot { width: 8px; height: 8px; border-radius: 50%; margin-right: 5px; }
</style>
