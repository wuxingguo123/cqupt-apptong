<template>
  <view class="page-frame">
    <LearningPanel homework-only :visible="visible" />
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { onHide, onShow } from '@dcloudio/uni-app'
import LearningPanel from '../xuezaicqupt/LearningPanel.vue'

const visible = ref(false)
onShow(() => { visible.value = true })
onHide(() => { visible.value = false })
</script>

<style scoped>
.page-frame { padding-top: 16px; }
</style>
