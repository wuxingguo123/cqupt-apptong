<template>
  <view class="page">
    <navigator v-if="!section" class="card header ai-link" url="/pages/profile/ai">
      <view>
        <text class="heading">AI 大模型</text>
        <text class="message">管理全应用共用的模型和 API 密钥</text>
      </view>
      <text class="chevron" aria-hidden="true">›</text>
    </navigator>

    <view v-for="entry in shownEntries" :key="entry.id" class="card">
      <view class="header">
        <view>
          <text class="heading">{{ entry.title }}</text>
          <text class="message">{{ entry.description }}</text>
        </view>
        <text v-if="entry.id !== 'chaoxing' || chaoxingAvailable" class="status">{{ storage[entry.id] === 'session' ? '本次会话' : storage[entry.id] ? '已加密保存' : '未填写' }}</text>
      </view>

      <template v-if="entry.id !== 'chaoxing' || chaoxingAvailable">
        <view v-if="entry.id === 'chaoxing'" class="login-section">
          <text class="message" role="status">{{ chaoxingLoginStatus }}</text>
          <view class="actions">
            <button class="button" @click="openChaoxingLogin">{{ chaoxingSignedIn ? '官方登录页' : '登录学习通' }}</button>
            <button v-if="chaoxingSignedIn" class="button" @click="openChaoxing">查看作业和缺勤</button>
          </view>
        </view>

        <view v-if="!storage[entry.id] || editing === entry.id" class="fields">
          <input v-if="entry.accountLabel" v-model="draft[entry.id].account" class="field" :maxlength="100"
            :placeholder="entry.accountLabel" :aria-label="entry.accountLabel" />
          <input v-model="draft[entry.id].secret" class="field" :placeholder="entry.secretLabel" :aria-label="entry.secretLabel"
            password :maxlength="-1" confirm-type="done" @confirm="save(entry.id)" />
          <view class="actions">
            <button class="button primary" @click="save(entry.id)">{{ entry.id === 'chaoxing' ? '保存到本机' : '保存' }}</button>
            <button v-if="editing === entry.id" class="button" @click="resetForm(entry.id)">取消</button>
          </view>
        </view>
        <template v-else>
          <view v-if="revealed?.id === entry.id" class="credential">
            <text v-if="revealed.account" selectable class="value">{{ revealed.account }}</text>
            <text selectable class="value">{{ revealed.secret }}</text>
          </view>
          <view class="actions">
            <button class="button" @click="edit(entry.id)">修改</button>
            <button class="button" @click="toggleReveal(entry.id)">{{ revealed?.id === entry.id ? '隐藏' : '查看' }}</button>
            <button class="button danger" @click="confirmRemove(entry.id)">删除</button>
          </view>
        </template>
        <text v-if="storage[entry.id] === 'session'" class="message availability">本次会话内有效，重开 App 或刷新网页后需重新填写。</text>
        <text v-if="feedback?.id === entry.id" class="message feedback" role="status">{{ feedback.text }}</text>
      </template>
      <text v-else class="message availability">请在 Android App 登录和保存学习通账号。</text>
    </view>

    <RainAccountSettings v-if="!section || section === 'rain'" class="rain-settings" :domain="domain" />
  </view>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue'
import { loadChaoxingCourses } from '@/features/chaoxing/records'
import { chaoxingGet, ChaoxingLoginRequired, currentChaoxingAccount, isChaoxingAvailable } from '@/features/chaoxing/transport'
import { credentialStorage, readCredential, removeCredential, saveCredential, type CredentialId } from '@/features/credentials'
import { parseChargingToken } from '@/features/xiaoyuandian/api'
import type { Domain } from '@/features/yuketang/api'
import RainAccountSettings from './RainAccountSettings.vue'

const props = defineProps<{ visible: boolean; section?: CredentialId | 'rain'; domain?: Domain }>()

const credentials: Record<CredentialId, { title: string; description: string; accountLabel?: string; secretLabel: string }> = {
  school: { title: '重邮统一身份认证', description: '学在重邮、智慧体育', accountLabel: '学号或工号', secretLabel: '学校统一认证密码' },
  charging: { title: '小源电', description: '查看储值卡、报价和订单', secretLabel: '小源电 Bearer 令牌' },
  chaoxing: { title: '学习通', description: '在本机保存账号和密码', accountLabel: '手机号或超星号', secretLabel: '学习通密码' },
}
const entryIds: CredentialId[] = ['school', 'charging', 'chaoxing']

const shownEntries = computed(() => entryIds.filter(id => !props.section || id === props.section)
  .map(id => ({ id, ...credentials[id] })))
const storage = reactive<Partial<Record<CredentialId, ReturnType<typeof credentialStorage>>>>({})
const editing = ref<CredentialId>()
const revealed = ref<{ id: CredentialId; account: string; secret: string }>()
const feedback = ref<{ id: CredentialId; text: string }>()
const draft = reactive({
  school: { account: '', secret: '' },
  charging: { account: '', secret: '' },
  chaoxing: { account: '', secret: '' },
})
const chaoxingAvailable = isChaoxingAvailable()
const chaoxingSignedIn = ref(false)
const chaoxingLoginStatus = ref('学习通未登录')
let chaoxingCheck = 0

watch([() => props.visible, () => props.section], ([visible, section]) => {
  const check = ++chaoxingCheck
  if (!visible) return resetForm()
  for (const { id } of shownEntries.value) storage[id] = credentialStorage(id)
  if (chaoxingAvailable && (!section || section === 'chaoxing')) void checkChaoxingLogin(check)
}, { immediate: true })
onBeforeUnmount(() => { chaoxingCheck++ })

async function checkChaoxingLogin(check: number) {
  chaoxingSignedIn.value = false
  chaoxingLoginStatus.value = '学习通未登录'
  try {
    const account = currentChaoxingAccount()
    if (!account) return
    chaoxingLoginStatus.value = '正在检查登录状态…'
    await loadChaoxingCourses(chaoxingGet(account))
    if (check !== chaoxingCheck) return
    chaoxingSignedIn.value = true
    chaoxingLoginStatus.value = '学习通已登录'
  } catch (cause) {
    if (check !== chaoxingCheck) return
    chaoxingLoginStatus.value = cause instanceof ChaoxingLoginRequired ? '学习通登录已失效' : '暂时无法确认学习通登录状态'
  }
}

function openChaoxingLogin() {
  uni.navigateTo({ url: '/pages/chaoxing/web' })
}

function openChaoxing() {
  uni.navigateTo({ url: '/pages/chaoxing/index' })
}

function resetForm(id?: CredentialId) {
  editing.value = undefined
  revealed.value = undefined
  feedback.value = undefined
  for (const entryId of id ? [id] : entryIds) {
    draft[entryId].account = ''
    draft[entryId].secret = ''
  }
}

function edit(id: CredentialId) {
  resetForm(id)
  editing.value = id
  if (credentials[id].accountLabel && storage[id]) {
    try {
      draft[id].account = readCredential(id)?.account ?? ''
    } catch {
      // A fresh entry replaces an unreadable local record.
    }
  }
}

function save(id: CredentialId) {
  const { accountLabel } = credentials[id]
  const value = id === 'charging' ? parseChargingToken(draft[id].secret) : draft[id].secret
  const username = accountLabel ? draft[id].account.trim() : ''
  if (accountLabel && (!username || !value)) {
    feedback.value = { id, text: `请输入${accountLabel}和密码。` }
    return
  }
  if (id === 'charging' && !value) {
    feedback.value = { id, text: '请输入小源电 Bearer 令牌。' }
    return
  }
  try {
    saveCredential(id, { account: username, secret: value })
    storage[id] = credentialStorage(id)
    resetForm(id)
  } catch {
    feedback.value = { id, text: '保存失败，请重试。' }
  }
}

function toggleReveal(id: CredentialId) {
  const wasRevealed = revealed.value?.id === id
  resetForm(id)
  if (wasRevealed) return
  try {
    const credential = readCredential(id)
    if (credential) revealed.value = { id, ...credential }
    else storage[id] = undefined
  } catch {
    feedback.value = { id, text: '无法读取已保存的凭据，请重新保存。' }
  }
}

function confirmRemove(id: CredentialId) {
  uni.showModal({
    title: '删除已保存的凭据',
    content: '确定删除这条本机记录吗？',
    confirmText: '删除',
    success: ({ confirm }) => {
      if (!confirm) return
      try {
        removeCredential(id)
        storage[id] = undefined
        resetForm(id)
      } catch {
        feedback.value = { id, text: '删除失败，请重试。' }
      }
    },
  })
}
</script>

<style scoped>
.page { box-sizing: border-box; max-width: 650px; margin: 0 auto; padding: 16px; color: #182b23; }
.card { padding: 16px; border: 1px solid #dae7e2; border-radius: 16px; background: #fff; }
.card + .card, .card + .rain-settings { margin-top: 12px; }
.header { display: flex; justify-content: space-between; align-items: center; gap: 12px; }
.ai-link { color: inherit; }
.chevron { color: #007567; font-size: 24px; }
.heading { display: block; font-size: 19px; font-weight: 700; }
.message { display: block; color: #51655e; font-size: 14px; line-height: 1.55; }
.heading + .message { margin-top: 4px; }
.availability { margin-top: 8px; }
.status { flex-shrink: 0; color: #51655e; font-size: 13px; }
.fields, .actions, .feedback, .credential { margin-top: 12px; }
.field { box-sizing: border-box; width: 100%; height: 44px; padding: 0 12px; border: 1px solid #dae7e2; border-radius: 9px; font-size: 15px; }
.field + .field { margin-top: 10px; }
.actions { display: flex; flex-wrap: wrap; gap: 8px; }
.button { margin: 0; padding: 0 12px; border: 0; border-radius: 9px; background: #eef8f1; color: #176647; font-size: 14px; line-height: 38px; }
.primary { background: #007567; color: #fff; }
.danger { background: #f9f0ef; color: #9a4135; }
.feedback { color: #9a4135; }
.login-section { margin-top: 14px; padding-top: 12px; border-top: 1px solid #e8eeeb; }
.credential { padding: 10px 12px; border-radius: 9px; background: #f5f8f6; }
.value { display: block; overflow-wrap: anywhere; font-size: 14px; line-height: 1.5; }
button::after { border: 0; }
</style>
