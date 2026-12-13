<template>
  <view class="page">
    <text v-if="!failed" role="status">正在打开校园 VPN 网页…</text>
    <template v-else>
      <text role="alert">无法打开校园 VPN 网页，请检查网络后重试。</text>
      <button @click="openPortal">重新加载</button>
      <button @click="copyAddress">复制门户网址</button>
    </template>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { onReady, onUnload } from '@dcloudio/uni-app'
import { campusVpnPortalUrl } from '@/features/campus-vpn'

const failed = ref(false)
let portal: PlusWebviewWebviewObject | undefined

function closePortal() {
  const view = portal
  portal = undefined
  view?.close('none')
}

function openPortal() {
  failed.value = false
  try {
    const pages = getCurrentPages()
    const parent = pages[pages.length - 1].$getAppWebview?.()
    if (!parent) {
      failed.value = true
      return
    }
    const view = plus.webview.create('', 'campus-vpn-portal', {
      plusrequire: 'none',
      scalable: true,
      progress: { color: '#007567' },
    })
    portal = view
    // Install the navigation rule before loading even the first portal response.
    view.overrideUrlLoading({ mode: 'allow', match: '^https?://.*', effect: 'instant' }, () => {
      uni.showToast({ title: '请在门户内选择网页资源', icon: 'none' })
    })
    view.addEventListener('error', () => {
      if (portal !== view) return
      closePortal()
      failed.value = true
    })
    parent.append(view)
    view.loadURL(campusVpnPortalUrl)
  } catch {
    closePortal()
    failed.value = true
  }
}

function copyAddress() {
  uni.setClipboardData({ data: campusVpnPortalUrl })
}

onReady(openPortal)
onUnload(closePortal)
</script>

<style scoped>
.page { padding: 32px 16px; text-align: center; color: #51655e; }
button { margin-top: 16px; background: #eef8f1; color: #176647; }
</style>
