<template>
  <view class="page">
    <CampusCardPanel ref="card" />
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { onBackPress } from '@dcloudio/uni-app'
import CampusCardPanel from './CampusCardPanel.vue'

const card = ref<InstanceType<typeof CampusCardPanel>>()
onBackPress(() => !!card.value?.submitting)
</script>

<style scoped>
.page {
  box-sizing: border-box;
  max-width: 600px;
  margin: 0 auto;
  padding: 16px;
  color: #162e28;
}
</style>
