<template>
  <view class="page">
    <!-- #ifdef H5 -->
    <a :href="campusVpnPortalUrl" rel="noreferrer">打开校园 VPN 网页门户</a>
    <!-- #endif -->
    <!-- #ifdef APP-PLUS -->
    <navigator :url="campusVpnPortalPage" open-type="redirect">打开校园 VPN 网页门户</navigator>
    <!-- #endif -->
    <text class="address" user-select>{{ campusVpnPortalUrl }}</text>
    <button @click="copyAddress">复制门户网址</button>
  </view>
</template>

<script setup lang="ts">
import { onLoad } from '@dcloudio/uni-app'
import { campusVpnPortalPage, campusVpnPortalUrl } from '@/features/campus-vpn'

onLoad(() => {
  // #ifdef APP-PLUS
  // Older links may still include ?connection=tunnel.
  uni.redirectTo({ url: campusVpnPortalPage })
  // #endif
  // #ifdef H5
  window.location.replace(campusVpnPortalUrl)
  // #endif
})

function copyAddress() {
  uni.setClipboardData({ data: campusVpnPortalUrl })
}
</script>

<style scoped>
.page { padding: 24px 16px; text-align: center; color: #176647; }
.address { display: block; margin: 16px 0; overflow-wrap: anywhere; }
button { background: #007567; color: #fff; }
</style>
