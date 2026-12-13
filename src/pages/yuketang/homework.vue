<template>
  <view class="page-frame">
    <RainHomeworkPanel :domain="domain" :visible="visible" />
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { onHide, onLoad, onShow } from '@dcloudio/uni-app'
import { domains, type Domain } from '@/features/yuketang/api'
import RainHomeworkPanel from './RainHomeworkPanel.vue'

const visible = ref(false)
const domain = ref<Domain>()
onLoad(query => {
  const source = domains.find(item => item.host === query?.domain)
  if (!source) return
  domain.value = source.host
  uni.setNavigationBarTitle({ title: `${source.label}作业` })
})
onShow(() => { visible.value = true })
onHide(() => { visible.value = false })
</script>

<style scoped>
.page-frame { padding-top: 16px; }
</style>
