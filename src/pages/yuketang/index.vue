<template>
  <view class="page">
    <view v-if="!isApp" class="card login">
      <text class="heading">雨课堂助手</text>
      <text class="muted">请在重邮APP通的手机应用中使用微信扫码登录、课堂监听和提醒。</text>
    </view>
    <view v-else-if="!account" class="card login">
      <text class="heading">雨课堂账号</text>
      <text class="muted">请先在个人页添加雨课堂账号。</text>
      <button class="primary" @tap="openAccountSettings('rain')">在个人页扫码登录</button>
    </view>

    <template v-else>
      <view class="card monitor">
        <view class="row">
          <view class="fill">
            <text class="eyebrow">{{ accountDomain }}</text>
            <text class="account-name">{{ account.session.name }}</text>
          </view>
          <button class="text-button account-menu" @tap="openAccountSettings('rain')">个人页账号设置 ›</button>
        </view>
        <view class="status">
          <text class="status-dot" :class="{ live: status?.state === 'ready' && !account.expired }"></text>
          <text>{{ statusText }}</text>
        </view>
        <button v-if="account.expired" class="primary" @tap="openAccountSettings('rain', account.session.domain)">在个人页重新扫码</button>
        <template v-else>
          <view class="row setting">
            <text>课堂监听与自动签到</text>
            <switch color="#007567" :checked="account.monitoring" @change="setAutomation('monitoring', $event)" />
          </view>
          <view class="row setting">
            <text>半程自动答题</text>
            <switch color="#007567" :checked="account.autoAnswer" @change="setAutomation('autoAnswer', $event)" />
          </view>
          <text class="muted">上课时请保持应用在前台。若未设置 AI 密钥，选择题将随机作答，简答题将提交空答案。</text>
          <navigator class="text-button" url="/pages/profile/ai">AI 大模型设置 ›</navigator>
        </template>
      </view>

      <navigator v-if="!account.expired" class="card homework-link" url="/pages/yuketang/homework"
        hover-class="homework-link-hover">
        <text class="heading">未完成作业</text>
        <text aria-hidden="true">›</text>
      </navigator>

      <view class="card">
        <text class="heading">最近活动</text>
        <text v-if="!account.events.length" class="muted">课堂事件会显示在这里。</text>
        <view v-for="(event, index) in account.events" :key="`${event.time}-${index}`" class="event">
          <view class="row">
            <text class="event-title">{{ event.title }}</text>
            <text class="event-time">{{ eventTime(event.time) }}</text>
          </view>
          <text v-if="event.lesson" class="event-detail">{{ event.lesson }}</text>
          <text v-if="event.detail" class="event-detail">{{ event.detail }}</text>
        </view>
      </view>

      <view class="card">
        <button class="disclosure" :aria-expanded="showAlerts" @tap="showAlerts = !showAlerts">
          <text class="heading">提醒设置</text>
          <text class="disclosure-state">{{ showAlerts ? '⌃' : '⌄' }}</text>
        </button>
        <view v-if="showAlerts" class="details">
          <view v-for="channel in alertChannels" :key="channel.key">
            <view class="row setting">
              <text>{{ channel.key === 'notification' && !androidApp ? '应用内提示' : channel.label }}</text>
              <switch color="#007567" :checked="account[channel.key].enabled" @change="setAlert(channel.key, $event)" />
            </view>
            <view v-if="account[channel.key].enabled" class="actions">
              <button v-for="type in alertTypes" :key="type.value" class="chip"
                :class="{ chosen: account[channel.key].events.includes(type.value) }"
                :aria-pressed="account[channel.key].events.includes(type.value)"
                @tap="toggleAlert(channel.key, type.value)">{{ type.label }}</button>
              <button v-if="channel.key === 'notification' && androidApp" class="text-button" @tap="openNotificationSettings">系统权限</button>
            </view>
          </view>
        </view>
      </view>
    </template>
  </view>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { onLoad } from '@dcloudio/uni-app'
import { openAccountSettings } from '@/features/credentials'
import { domains } from '@/features/yuketang/api'
import { requestNotificationPermission } from '@/features/yuketang/alerts'
import { alertTypes, isApp, loadAccounts, updateSettings, yuketang, type AlertType } from '@/features/yuketang/state'

const alertChannels = [
  { key: 'notification', label: '消息通知' },
  { key: 'voice', label: '语音播报' },
] as const
type AlertChannel = typeof alertChannels[number]['key']

const account = computed(() => yuketang.accounts.find(({ key }) => key === yuketang.selected))
const accountDomain = computed(() => domains.find(({ host }) => host === account.value?.session.domain)?.label)
const status = computed(() => yuketang.statuses[yuketang.selected])
const statusText = computed(() => {
  if (account.value?.expired) return '登录已过期'
  switch (status.value?.state) {
    case 'ready': return status.value.lessons.length ? `正在监听 · ${status.value.lessons.join('、')}` : '监听中 · 暂无进行中的课程'
    case 'retrying': return '连接中断，正在重试'
    case 'paused': return '监听已暂停'
    default: return '正在连接雨课堂…'
  }
})
const showAlerts = ref(false)
const androidApp = isApp && uni.getSystemInfoSync().platform === 'android'

onLoad(loadAccounts)
watch(() => yuketang.selected, () => { showAlerts.value = false })

function switched(event: Event) {
  return (event as CustomEvent<{ value: boolean }>).detail.value
}

function setAutomation(key: 'monitoring' | 'autoAnswer', event: Event) {
  if (!account.value) return
  account.value[key] = switched(event)
  updateSettings(account.value)
}

function setAlert(channel: AlertChannel, event: Event) {
  if (!account.value) return
  account.value[channel].enabled = switched(event)
  updateSettings(account.value)
  if (channel === 'notification' && switched(event)) requestNotificationPermission()
}

function toggleAlert(channel: AlertChannel, type: AlertType) {
  if (!account.value) return
  const settings = account.value[channel]
  settings.events = settings.events.includes(type) ? settings.events.filter(value => value !== type) : [...settings.events, type]
  updateSettings(account.value)
}

function openNotificationSettings() {
  uni.openAppAuthorizeSetting({
    fail: () => uni.showToast({ title: '请在手机设置中开启通知', icon: 'none' }),
  })
}

function eventTime(value: number) {
  const date = new Date(value)
  const time = [date.getHours(), date.getMinutes()].map(part => String(part).padStart(2, '0')).join(':')
  return `${date.getMonth() + 1}/${date.getDate()} ${time}`
}
</script>

<style scoped>
.page {
  box-sizing: border-box;
  min-height: 100vh;
  max-width: 600px;
  margin: 0 auto;
  padding: 16px 16px calc(24px + env(safe-area-inset-bottom));
  color: #162e28;
}
.card {
  padding: 16px;
  margin-bottom: 12px;
  border: 1px solid #dae7e2;
  border-radius: 17px;
  background: #fff;
}
.login { max-width: 340px; margin: 0 auto; text-align: center; }
.row, .actions, .disclosure, .status { display: flex; align-items: center; }
.row, .disclosure { justify-content: space-between; gap: 10px; }
.fill { min-width: 0; }
.heading, .account-name, .eyebrow, .muted, .event-detail { display: block; }
.heading { font-size: 17px; font-weight: 700; }
.account-name { font-size: 23px; font-weight: 700; overflow-wrap: anywhere; }
.eyebrow { margin-bottom: 4px; color: #47635a; font-size: 12px; }
.account-menu { min-width: 86px; padding: 10px 0 10px 8px; color: #00675b; font-size: 13px; text-align: right; }
.monitor { background: #e9f6f0; border-color: #cde7da; }
.homework-link { display: flex; align-items: center; justify-content: space-between; color: #00675b; }
.homework-link-hover { background: #e9f6f0; }
.status {
  gap: 8px;
  margin: 14px 0 8px;
  padding: 10px 12px;
  border-radius: 9px;
  background: #fff;
  color: #37594e;
  font-size: 13px;
  overflow-wrap: anywhere;
}
.status-dot { flex: 0 0 7px; height: 7px; border-radius: 50%; background: #858f8b; }
.status-dot.live { background: #00856d; }
.setting { min-height: 48px; font-size: 14px; }
.muted { margin-top: 8px; color: #51655e; font-size: 13px; line-height: 1.55; overflow-wrap: anywhere; }
.event { margin-top: 10px; padding-top: 10px; border-top: 1px solid #e8efec; }
.event-title { font-weight: 650; font-size: 14px; overflow-wrap: anywhere; }
.event-time { flex-shrink: 0; color: #576a62; font-size: 12px; }
.event-detail { margin-top: 3px; color: #49635a; font-size: 13px; overflow-wrap: anywhere; }
.primary {
  width: 100%;
  margin: 12px 0 0;
  border-radius: 9px;
  background: #007567;
  color: #fff;
  font-size: 15px;
  font-weight: 650;
  line-height: 44px;
}
.disclosure {
  width: 100%;
  margin: -5px 0;
  padding: 5px 0;
  min-height: 42px;
  border: 0;
  background: transparent;
  text-align: left;
  line-height: 1.35;
}
.disclosure-state { min-width: 0; color: #00675b; font-size: 13px; overflow-wrap: anywhere; }
.details { padding-top: 10px; }
.actions { flex-wrap: wrap; column-gap: 10px; }
.text-button, .chip {
  min-height: 42px;
  margin: 0;
  padding: 0 5px;
  border: 0;
  background: transparent;
  color: #00675b;
  font-size: 13px;
  line-height: 42px;
}
.chip { min-width: 46px; padding: 0 8px; background: #eef2f0; }
.chip.chosen { background: #d8eee4; color: #005a4f; }
button::after { border: 0; }
</style>
