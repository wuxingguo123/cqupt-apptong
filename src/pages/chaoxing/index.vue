<template>
  <view class="page">
    <view class="tabs" aria-label="学习通分栏">
      <button class="tab" :class="{ selected: mode === 'homework' }" :aria-pressed="mode === 'homework'"
        @tap="mode = 'homework'">作业汇总</button>
      <button class="tab" :class="{ selected: mode === 'absences' }" :aria-pressed="mode === 'absences'"
        @tap="mode = 'absences'">缺勤记录</button>
    </view>
    <ChaoxingPanel :mode="mode" :visible="visible" />
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { onHide, onShow } from '@dcloudio/uni-app'
import ChaoxingPanel from './ChaoxingPanel.vue'

const mode = ref<'homework' | 'absences'>('homework')
const visible = ref(false)
onShow(() => { visible.value = true })
onHide(() => { visible.value = false })
</script>

<style scoped>
.page { box-sizing: border-box; max-width: 650px; margin: 0 auto; padding-top: 16px; }
.tabs { display: flex; gap: 4px; margin: 0 16px 12px; padding: 4px; border: 1px solid #dae7e2; border-radius: 12px; background: #fff; }
.tab { flex: 1; margin: 0; border: 0; border-radius: 8px; background: transparent; color: #51655e; font-size: 15px; line-height: 42px; }
.tab.selected { background: #eef8f1; color: #007567; font-weight: 700; }
.tab::after { border: 0; }
</style>
