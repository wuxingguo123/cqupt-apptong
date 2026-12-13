<template>
  <view class="library-page">
    <view v-if="ready" class="lib-nav" aria-label="图书馆预约功能">
      <button v-for="item in tabs" :key="item.id" class="lib-tab"
        :class="{ 'lib-current-tab': active === item.id }" :aria-pressed="active === item.id" @click="show(item.id)">
        {{ item.label }}
      </button>
    </view>

    <view v-if="!ready" class="lib-login lib-card">
      <text class="lib-title">{{ opening ? '正在连接学校预约系统' : '校园账号登录' }}</text>
      <text class="lib-muted lib-space" role="status">{{ status }}</text>
      <button v-if="supported && savedAccount && !opening" class="lib-button lib-primary lib-full" @click="connect(true)">重新登录</button>
      <button v-if="supported && !opening" class="lib-button lib-full" @click="openAccountSettings('school')">
        {{ savedAccount ? '管理校园账号' : '设置校园账号' }}
      </button>
    </view>

    <template v-else>
      <view v-if="seen.reserve" v-show="active === 'reserve'">
        <ReservePanel :key="seatVersion" :active="visible && active === 'reserve'" :eligible="eligible" :initial="initialSeat" :favorite-revision="favoriteVersion"
          @reserved="onReserve" @favorite-changed="favoriteVersion++" />
      </view>
      <view v-if="seen.favorites" v-show="active === 'favorites'">
        <FavoritesPanel :revision="favoriteVersion" @open="openFavorite" @changed="favoriteVersion++" />
      </view>
      <view v-if="seen.records" v-show="active === 'records'">
        <text v-if="reservationNotice" class="lib-card lib-success" role="status">{{ reservationNotice }}</text>
        <RecordsPanel :revision="recordVersion" @manage-cycle="show('cycles')" />
      </view>
      <view v-if="seen.cycles" v-show="active === 'cycles'">
        <CyclesPanel :revision="cycleVersion" :eligible="eligible" @changed="recordVersion++" />
      </view>
    </template>

    <view class="lib-footer">
      <!-- #ifdef APP-PLUS -->
      <button class="lib-button lib-link" @click="openOfficial">在浏览器中打开学校系统</button>
      <navigator v-if="!ready && !opening" class="lib-button lib-link" :url="campusVpnPortalPage">打开校园 VPN 网页门户</navigator>
      <button v-if="ready" class="lib-button lib-link" @click="connect(true)">重新连接</button>
      <!-- #endif -->
      <!-- #ifdef H5 -->
      <a class="lib-button lib-link" :href="libraryUrl" target="_blank" rel="noopener noreferrer">打开学校预约系统</a>
      <!-- #endif -->
      <!-- #ifndef APP-PLUS || H5 -->
      <text class="lib-muted" selectable>{{ libraryUrl }}</text>
      <!-- #endif -->
    </view>
  </view>
</template>

<script setup lang="ts">
import { reactive, ref } from 'vue'
import { onHide, onShow, onUnload } from '@dcloudio/uni-app'
import './library.css'
import { credentialRevision, hasSavedCredential, openAccountSettings } from '@/features/credentials'
import { campusVpnPortalPage } from '@/features/campus-vpn'
import { libraryUrl } from '@/features/library'
import { library, libraryModuleAvailable, resetLibrarySession, type SeatLocation } from '@/features/library/api'
import ReservePanel from './ReservePanel.vue'
import FavoritesPanel from './FavoritesPanel.vue'
import RecordsPanel from './RecordsPanel.vue'
import CyclesPanel from './CyclesPanel.vue'
import { errorText } from './shared'

const tabs = [
  { id: 'reserve', label: '选座' },
  { id: 'favorites', label: '收藏' },
  { id: 'records', label: '预约记录' },
  { id: 'cycles', label: '周期预约' },
] as const
type Tab = typeof tabs[number]['id']

const active = ref<Tab>('reserve')
const seen = reactive({ reserve: true, favorites: false, records: false, cycles: false })
const initialSeat = ref<SeatLocation>()
const seatVersion = ref(0)
const favoriteVersion = ref(0)
const recordVersion = ref(0)
const cycleVersion = ref(0)
const reservationNotice = ref('')
const supported = ref(false)
const savedAccount = ref(false)
const ready = ref(false)
const eligible = ref(false)
const opening = ref(false)
const visible = ref(false)
const status = ref('此设备可通过学校预约系统选座和管理记录。')
let priorRevision: number | undefined
let connection = 0

onShow(() => {
  visible.value = true
  supported.value = libraryModuleAvailable()
  if (!supported.value) return
  savedAccount.value = hasSavedCredential('school')
  const revision = credentialRevision('school')
  if (revision === priorRevision) return
  priorRevision = revision
  active.value = 'reserve'
  seen.favorites = false
  seen.records = false
  seen.cycles = false
  initialSeat.value = undefined
  reservationNotice.value = ''
  seatVersion.value++
  void connect()
})

onHide(() => { visible.value = false })
onUnload(() => { connection++ })

async function connect(retry = false) {
  if (!supported.value) return
  const attempt = ++connection
  ready.value = false
  eligible.value = false
  if (!savedAccount.value) {
    opening.value = false
    resetLibrarySession()
    status.value = '使用「个人」页保存的重邮校园账号，即可在 App 内选座和管理预约。'
    return
  }
  opening.value = true
  status.value = '正在通过重邮统一身份认证登录。'
  try {
    const profile = await library.profile(retry)
    if (attempt !== connection) return
    eligible.value = profile?.is_kaoyan === true
    ready.value = true
  } catch (error) {
    if (attempt === connection) status.value = errorText(error, '图书馆登录失败，请稍后重试。')
  } finally {
    if (attempt === connection) opening.value = false
  }
}

function show(tab: Tab) {
  if (active.value === tab) return
  active.value = tab
  seen[tab] = true
  if (tab === 'favorites') favoriteVersion.value++
  if (tab === 'records') recordVersion.value++
  if (tab === 'cycles') cycleVersion.value++
  if (tab !== 'records') reservationNotice.value = ''
  uni.pageScrollTo({ scrollTop: 0, duration: 0 })
}

function openFavorite(item: SeatLocation) {
  initialSeat.value = item
  seatVersion.value++
  show('reserve')
}

function onReserve() {
  reservationNotice.value = '预约已提交，可在此查看。'
  initialSeat.value = undefined
  seatVersion.value++
  show('records')
}

function openOfficial() {
  // #ifdef APP-PLUS
  plus.runtime.openURL(libraryUrl, () => uni.setClipboardData({ data: libraryUrl }))
  // #endif
}
</script>
