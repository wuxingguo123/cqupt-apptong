<template>
  <view class="page">
    <!-- #ifdef APP-PLUS -->
    <web-view v-if="source" :src="source" :update-title="false" :webview-styles="webviewStyles" />
    <!-- #endif -->
    <view v-if="!source" class="card">
      <text class="message" role="status">{{ message }}</text>
      <button v-if="needsLogin" class="button" @click="signIn">在个人页重新扫码</button>
      <button v-else-if="canRetry" class="button" @click="openAssignment">重试</button>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { onLoad, onShow, onUnload } from '@dcloudio/uni-app'
import { openAccountSettings } from '@/features/credentials'
import { classroomRequest, domains, headerValues, type Domain } from '@/features/yuketang/api'
import { loadAccounts, yuketang } from '@/features/yuketang/state'

const webviewStyles = { plusrequire: 'none', progress: { color: '#007567' } }
const source = ref('')
const message = ref('正在打开雨课堂作业…')
const needsLogin = ref(false)
const canRetry = ref(false)
let target = ''
let accountKey = ''
let domain: Domain | undefined
let webSession = ''
let preparing = false
let disposed = false

function assignmentUrl(value: string) {
  const host = domains.find(({ host }) => value.startsWith(`https://${host}/v2/web/`))?.host
  if (!host) return
  const path = value.slice(`https://${host}/v2/web/`.length)
  const assignmentPath = /^(?:studentQuiz\/\d+\/1|quizSummary\/\d+\/\d+|cloud\/student\/exercise\/\d+\/\d+\/\d+|exam\/\d+\/\d+(?:\?leaf_id=\d+)?|studentLog\/\d+\?classroom_id=\d+&platform_id=\d+(?:&university_id=\d+)?)$/
  if (assignmentPath.test(path)) return host
}

onLoad(query => {
  try {
    target = decodeURIComponent(typeof query?.target === 'string' ? query.target : '')
    accountKey = decodeURIComponent(typeof query?.account === 'string' ? query.account : '')
    domain = assignmentUrl(target)
  } catch {
    domain = undefined
  }
  loadAccounts()
})

// #ifdef APP-PLUS
function currentWebSession() {
  return (plus.navigator.getCookie(target) || '').split(';').flatMap(field => {
    const value = field.trim()
    return value.startsWith('sessionid=') ? [value.slice('sessionid='.length)] : []
  })
}

function clearWebSession() {
  if (domain && webSession && currentWebSession().includes(webSession)) {
    plus.navigator.setCookie(`https://${domain}/`, 'sessionid=; Path=/; Secure; HttpOnly; Max-Age=0')
  }
  webSession = ''
}
// #endif

async function openAssignment() {
  if (preparing || disposed) return
  if (!domain || !accountKey) {
    message.value = '作业链接无效，请返回列表重试。'
    return
  }
  // #ifdef APP-PLUS
  if (typeof plus !== 'undefined' && plus.os.name === 'Android') {
    const account = yuketang.accounts.find(item => item.key === accountKey && item.session.domain === domain)
    const cookie = account?.session.cookie
    if (!account || account.expired || !cookie) {
      clearWebSession()
      source.value = ''
      needsLogin.value = true
      message.value = '雨课堂登录已失效，请重新扫码登录。'
      return
    }
    if (source.value && webSession === cookie) return
    if (!/^[A-Za-z0-9._~+/%=-]+$/.test(cookie)) {
      source.value = ''
      message.value = '雨课堂登录信息异常，请重新扫码登录。'
      needsLogin.value = true
      return
    }
    const origin = `https://${domain}/`
    source.value = ''
    needsLogin.value = false
    canRetry.value = false
    message.value = '正在打开雨课堂作业…'
    preparing = true
    try {
      const response = await classroomRequest(account.session, '/v/course_meta/user_info')
      if (disposed) return
      if (account.expired || account.session.cookie !== cookie) {
        needsLogin.value = true
        message.value = '雨课堂登录已变更，请重新扫码登录。'
        return
      }
      const headers = [...headerValues(response.header, 'Set-Cookie'), ...(response.cookies ?? [])]
      const csrf = headers.join(',').match(/(?:^|[,;]\s*)csrftoken=([A-Za-z0-9]+)(?:[,;\s]|$)/i)?.[1]
      if (csrf) plus.navigator.setCookie(origin, `csrftoken=${csrf}; Path=/; Secure`)
      plus.navigator.setCookie(origin, `sessionid=${cookie}; Path=/; Secure; HttpOnly`)
      webSession = cookie
      const assigned = currentWebSession()
      if (!assigned.length || assigned.some(value => value !== cookie)) {
        clearWebSession()
        throw new Error('无法同步雨课堂登录。')
      }
      source.value = target
    } catch {
      if (!disposed) {
        canRetry.value = true
        message.value = '暂时无法打开雨课堂作业，请检查网络后重试。'
      }
    } finally {
      preparing = false
    }
    return
  }
  // #endif
  message.value = '请在 Android App 中打开并提交雨课堂作业。'
}

onShow(openAssignment)
onUnload(() => {
  disposed = true
  // #ifdef APP-PLUS
  if (webSession) clearWebSession()
  // #endif
})

function signIn() {
  if (domain) openAccountSettings('rain', domain)
}
</script>

<style scoped>
.page { box-sizing: border-box; max-width: 650px; margin: 0 auto; padding: 16px; }
.card { padding: 16px; border: 1px solid #dae7e2; border-radius: 16px; background: #fff; }
.message { display: block; color: #51655e; font-size: 14px; line-height: 1.55; }
.button { margin: 12px 0 0; border: 0; border-radius: 9px; background: #007567; color: #fff; font-size: 15px; line-height: 44px; }
.button::after { border: 0; }
</style>
