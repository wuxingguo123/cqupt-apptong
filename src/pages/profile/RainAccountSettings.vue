<template>
  <view class="card">
    <view class="row">
      <view>
        <text class="heading">{{ domainLabel(domain) || '雨课堂' }}</text>
        <text class="muted">微信扫码登录</text>
      </view>
      <button v-if="isApp && !loginOpen" class="button" @tap="editLogin(domain)">添加账号</button>
    </view>
    <text v-if="!isApp" class="muted">请在手机 App 中扫码登录。</text>
    <view v-else-if="loginOpen" class="section">
      <picker :range="domains" range-key="label" :value="domainIndex" @change="changeDomain">
        <view class="field picker"><text>{{ domains[domainIndex].label }}</text><text>⌄</text></view>
      </picker>
      <view class="qr">
        <image v-if="qrPath" :src="qrPath" mode="aspectFit" class="qr-image" aria-label="雨课堂登录二维码" />
        <text v-else class="muted" role="status">{{ loginError || '正在获取二维码…' }}</text>
      </view>
      <text v-if="qrPath" class="muted">用微信扫一扫。也可以保存二维码后在微信从相册选择。</text>
      <view class="actions">
        <button v-if="qrPath" class="button primary" :disabled="savingQr" @tap="saveQr">保存二维码</button>
        <button class="button" @tap="beginLogin">刷新二维码</button>
        <button class="button" @tap="cancelLogin">取消</button>
      </view>
    </view>
    <template v-else>
      <text v-if="!accounts.length" class="muted section">暂无账号。</text>
      <view v-for="item in accounts" :key="item.key" class="item">
        <text class="name">{{ item.session.name }} · {{ domainLabel(item.session.domain) }}</text>
        <view class="actions">
          <button v-if="item.expired" class="button" @tap="editLogin(item.session.domain)">重新扫码</button>
          <text v-else-if="item.key === yuketang.selected" class="chosen">当前账号</text>
          <button v-else class="button" @tap="selectAccount(item.key)">使用此账号</button>
          <button class="button danger" @tap="confirmRemove(item)">移除</button>
        </view>
      </view>
    </template>
  </view>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref } from 'vue'
import { domains, startLogin, type Domain } from '@/features/yuketang/api'
import {
  isApp, loadAccounts, removeAccount, saveSession, selectAccount, yuketang, type Account,
} from '@/features/yuketang/state'

const props = defineProps<{ domain?: Domain }>()
loadAccounts()
const accounts = computed(() => yuketang.accounts.filter(item => !props.domain || item.session.domain === props.domain))
const loginOpen = ref(false)
const domainIndex = ref(0)
const qrPath = ref('')
const loginError = ref('')
const savingQr = ref(false)
let cancelQr: (() => void) | undefined

onBeforeUnmount(() => cancelQr?.())

function domainLabel(host?: Domain) {
  return domains.find(item => item.host === host)?.label
}

function editLogin(host?: Domain) {
  domainIndex.value = Math.max(0, domains.findIndex(item => item.host === host))
  beginLogin()
}

function beginLogin() {
  cancelQr?.()
  loginOpen.value = true
  qrPath.value = ''
  loginError.value = ''
  cancelQr = startLogin(domains[domainIndex.value].host, {
    qr: path => { qrPath.value = path },
    success: session => {
      saveSession(session)
      cancelLogin()
    },
    error: message => {
      qrPath.value = ''
      loginError.value = message
    },
  })
}

function cancelLogin() {
  cancelQr?.()
  cancelQr = undefined
  loginOpen.value = false
  qrPath.value = ''
}

function changeDomain(event: { detail: { value: string | number } }) {
  domainIndex.value = Number(event.detail.value)
  beginLogin()
}

function saveQr() {
  if (!qrPath.value || savingQr.value) return
  savingQr.value = true
  uni.saveImageToPhotosAlbum({
    filePath: qrPath.value,
    success: () => uni.showModal({
      title: '二维码已保存',
      content: '打开微信的扫一扫，从相册选刚保存的二维码。',
      confirmText: '打开微信',
      cancelText: '稍后',
      success: ({ confirm }) => {
        // #ifdef APP-PLUS
        if (confirm) plus.runtime.openURL('weixin://', () => uni.showToast({ title: '请手动打开微信', icon: 'none' }))
        // #endif
      },
    }),
    fail: () => uni.showToast({ title: '保存失败，请检查相册权限', icon: 'none' }),
    complete: () => { savingQr.value = false },
  })
}

function confirmRemove(item: Account) {
  uni.showModal({
    title: '移除雨课堂账号',
    content: `将清除 ${item.session.name} 在本机的登录和活动记录。`,
    confirmText: '移除',
    success: ({ confirm }) => { if (confirm) removeAccount(item) },
  })
}
</script>

<style scoped>
.card { padding: 16px; border: 1px solid #dae7e2; border-radius: 16px; background: #fff; }
.row { display: flex; justify-content: space-between; align-items: center; gap: 12px; }
.heading { display: block; font-size: 19px; font-weight: 700; }
.name { font-size: 15px; font-weight: 600; }
.muted { display: block; color: #51655e; font-size: 14px; line-height: 1.55; }
.heading + .muted { margin-top: 4px; }
.section, .actions { margin-top: 12px; }
.item { margin-top: 12px; padding-top: 12px; border-top: 1px solid #e8eeeb; }
.actions { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; }
.button { flex-shrink: 0; margin: 0; padding: 0 12px; border: 0; border-radius: 9px; background: #eef8f1; color: #176647; font-size: 14px; line-height: 38px; }
.primary { background: #007567; color: #fff; }
.danger { background: #f9f0ef; color: #9a4135; }
.chosen { color: #176647; font-size: 14px; }
.field { box-sizing: border-box; width: 100%; height: 44px; padding: 0 12px; border: 1px solid #dae7e2; border-radius: 9px; font-size: 15px; }
.picker { display: flex; justify-content: space-between; align-items: center; }
.qr { display: flex; align-items: center; justify-content: center; min-height: 200px; }
.qr-image { width: 185px; height: 185px; }
button::after { border: 0; }
</style>
