<template>
  <view class="page">
    <view class="card">
      <text class="heading">应用共用配置</text>
      <text class="muted intro">雨课堂助手和其他接入 AI 的功能会使用这里的主用密钥。</text>
      <text v-if="!settings.keys.length" class="muted empty">尚未添加 API 密钥。</text>

      <view v-for="key in settings.keys" :key="key.id" class="entry">
        <view class="row">
          <view class="entry-info">
            <text class="name">{{ key.name }}</text>
            <text class="muted">{{ providers[key.provider].label }} · {{ providers[key.provider].model }}</text>
          </view>
          <text v-if="key.id === settings.activeKey" class="chosen">主用</text>
        </view>
        <view class="actions">
          <button v-if="key.id !== settings.activeKey" class="button" @tap="update(() => setActiveAiKey(key.id))">设为主用</button>
          <button class="button" :disabled="testing[key.id]" @tap="checkKey(key)">{{ testing[key.id] ? '测试中…' : '测试连接' }}</button>
          <button class="button danger" @tap="confirmDelete(key)">删除</button>
        </view>
        <text v-if="testResults[key.id]" class="muted result" role="status">{{ testResults[key.id] }}</text>
      </view>

      <view v-if="settings.keys.length > 1" class="row entry fallback">
        <text>主用失败时尝试备用密钥</text>
        <switch :key="fallbackRevision" color="#007567" :checked="settings.fallback" @change="changeFallback" />
      </view>
    </view>

    <view class="card">
      <text class="heading">添加 API 密钥</text>
      <picker class="provider" :range="providerOptions" range-key="label" :value="providerIndex" @change="changeProvider">
        <view class="field row"><text>{{ selectedProvider.label }}</text><text aria-hidden="true">⌄</text></view>
      </picker>
      <text class="muted model">模型 {{ selectedProvider.model }}{{ selectedProvider.value === 'dashscope' ? ' · 使用中国内地百炼密钥' : '' }}</text>
      <input v-model="keyValue" class="field" password placeholder="API 密钥" aria-label="API 密钥" :maxlength="-1" />
      <input v-model="keyName" class="field" placeholder="密钥名称（可选）" aria-label="密钥名称" :maxlength="30" />
      <view class="actions">
        <button class="button primary" :disabled="!keyValue.trim()" @tap="saveKey">添加密钥</button>
      </view>
      <!-- #ifdef H5 -->
      <text class="muted result">网页端密钥在本次会话内有效，刷新后需重新填写。</text>
      <!-- #endif -->
    </view>
  </view>
</template>

<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { onHide } from '@dcloudio/uni-app'
import { testAiKey } from '@/features/ai/client'
import { providerOptions, providers } from '@/features/ai/providers'
import { addAiKey, deleteAiKey, getAiSettings, setActiveAiKey, setAiFallback, type AiKey } from '@/features/ai/settings'

const settings = computed(getAiSettings)
const providerIndex = ref(0)
const selectedProvider = computed(() => providerOptions[providerIndex.value])
const keyName = ref('')
const keyValue = ref('')
const fallbackRevision = ref(0)
const testing = reactive<Record<string, boolean>>({})
const testResults = reactive<Record<string, string>>({})

onHide(clearFields)

function clearFields() {
  keyValue.value = ''
  keyName.value = ''
}

function changeProvider(event: { detail: { value: string | number } }) {
  providerIndex.value = Number(event.detail.value)
  clearFields()
}

function update(action: () => void) {
  try {
    action()
  } catch (cause) {
    uni.showToast({ title: cause instanceof Error ? cause.message : '保存失败，请重试。', icon: 'none' })
  }
}

function saveKey() {
  const key = keyValue.value.trim()
  if (!key) return
  const { value: provider, label } = selectedProvider.value
  update(() => {
    addAiKey({ provider, name: keyName.value.trim() || label, key })
    clearFields()
  })
}

function changeFallback(event: Event) {
  const { value } = (event as CustomEvent<{ value: boolean }>).detail
  update(() => setAiFallback(value))
  if (settings.value.fallback !== value) fallbackRevision.value++
}

function confirmDelete(key: AiKey) {
  uni.showModal({
    title: '删除密钥',
    content: `从应用的 AI 配置中删除「${key.name}」？`,
    confirmText: '删除',
    success: ({ confirm }) => { if (confirm) update(() => deleteAiKey(key.id)) },
  })
}

async function checkKey(key: AiKey) {
  testing[key.id] = true
  delete testResults[key.id]
  try {
    await testAiKey(key)
    testResults[key.id] = '连接成功'
  } catch (cause) {
    testResults[key.id] = `连接失败 · ${cause instanceof Error ? cause.message : '请重试'}`
  } finally {
    delete testing[key.id]
  }
}
</script>

<style scoped>
.page { box-sizing: border-box; max-width: 650px; min-height: 100vh; margin: 0 auto; padding: 16px 16px calc(16px + env(safe-area-inset-bottom)); color: #182b23; }
.card { padding: 16px; border: 1px solid #dae7e2; border-radius: 16px; background: #fff; }
.card + .card { margin-top: 12px; }
.heading { display: block; font-size: 19px; font-weight: 700; }
.muted { display: block; color: #51655e; font-size: 14px; line-height: 1.55; overflow-wrap: anywhere; }
.intro { margin-top: 4px; }
.empty, .provider, .result, .actions { margin-top: 12px; }
.entry { margin-top: 12px; padding-top: 12px; border-top: 1px solid #e8eeeb; }
.entry-info { min-width: 0; }
.name { display: block; font-size: 15px; font-weight: 650; overflow-wrap: anywhere; }
.chosen { flex-shrink: 0; padding: 3px 8px; border-radius: 6px; background: #eef8f1; color: #176647; font-size: 13px; }
.row { display: flex; justify-content: space-between; align-items: center; gap: 8px; }
.fallback { font-size: 14px; }
.provider { display: block; }
.model { margin: 6px 0 12px; }
.field { box-sizing: border-box; width: 100%; height: 44px; padding: 0 12px; border: 1px solid #dae7e2; border-radius: 9px; font-size: 15px; }
input.field + input.field { margin-top: 10px; }
.actions { display: flex; flex-wrap: wrap; gap: 8px; }
.button { margin: 0; padding: 0 12px; border: 0; border-radius: 9px; background: #eef8f1; color: #176647; font-size: 14px; line-height: 42px; }
.primary { background: #007567; color: #fff; }
.danger { background: #f9f0ef; color: #9a4135; }
button::after { border: 0; }
</style>
