<template>
  <!-- #ifdef APP-PLUS -->
  <web-view v-if="source" :src="source" :update-title="false" :webview-styles="webviewStyles" />
  <!-- #endif -->
  <view v-if="!source" class="message" role="status">{{ message }}</view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { onLoad, onReady } from '@dcloudio/uni-app'
import { homeworkUrl, loginUrl } from '@/features/chaoxing/endpoints'
import { isChaoxingAvailable } from '@/features/chaoxing/transport'

const source = ref('')
const message = ref('请在 Android App 中打开学习通。')
const webviewStyles = { plusrequire: 'none', progress: { color: '#007567' } }
let title = '学习通作业'

onLoad(query => {
  if (!isChaoxingAvailable()) return
  if (query?.target == null) {
    title = '学习通登录（完成后返回）'
    source.value = loginUrl
    return
  }
  try {
    source.value = homeworkUrl(decodeURIComponent(String(query.target)))
  } catch {
    source.value = ''
  }
  message.value = '作业链接无效，请返回列表重试。'
})

onReady(() => { uni.setNavigationBarTitle({ title }) })
</script>

<style scoped>
.message { box-sizing: border-box; max-width: 650px; margin: 0 auto; padding: 16px; color: #51655e; font-size: 14px; }
</style>
