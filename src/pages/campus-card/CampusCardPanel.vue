<template>
  <view class="panel">
    <view class="hero">
      <view class="row">
        <text>{{ local ? '账单余额' : '重邮一卡通' }}</text>
        <button v-if="local || owner" :disabled="busy" class="exit" @click="reset">
          {{ local ? '清除账单' : '退出登录' }}
        </button>
      </view>
      <template v-if="owner || local">
        <text class="amount">{{ balance == null ? '—' : '¥ ' + balance.toFixed(2) }}</text>
        <text class="caption">{{ local ? '仅显示最新一笔提供的余额，非实时余额' : [owner, status].filter(Boolean).join(' · ') }}</text>
      </template>
      <text v-else class="caption">{{ origin ? '登录查看余额、流水和洗澡水控' : '此版本未连接学校一卡通，暂时只能查看本地账单。' }}</text>
    </view>

    <view class="body">
      <template v-if="!owner && !local">
        <template v-if="origin && !importing">
          <text class="hint">登录服务 {{ origin }}。请确认你信任此服务，账号和一卡通密码将发送给它。</text>
          <input v-model="account" class="field" placeholder="统一认证码" maxlength="32" :disabled="busy" />
          <input v-model="password" class="field" password placeholder="一卡通密码" maxlength="128" :disabled="busy" @confirm="login" />
          <button class="primary" :disabled="busy || !account.trim() || !password" @click="login">{{ busy ? '正在登录…' : '登录一卡通' }}</button>
          <button class="plain" :disabled="busy" @click="switchMode(true)">查看本地账单</button>
        </template>
        <template v-else>
          <text class="heading">粘贴交易流水</text>
          <text class="hint">每行一笔，用逗号或制表符分隔时间、项目、金额和可选的交易后余额。支出填负数。内容仅在本机处理，收起即清除。</text>
          <textarea v-model="statement" class="field sheet" :maxlength="60000" placeholder="格式示例&#10;2026-10-01 12:30,食堂,-8.50,21.50" />
          <button class="primary" :disabled="!statement.trim()" @click="importLedger">查看账单</button>
          <button v-if="origin" class="plain" @click="switchMode(false)">返回登录</button>
        </template>
      </template>

      <template v-else>
        <view v-if="owner" class="tabs">
          <button v-for="tab in tabs" :key="tab.key" :class="{ selected: kind === tab.key }" :disabled="busy" @click="selectTab(tab.key)">{{ tab.name }}</button>
        </view>
        <template v-if="owner && kind === 'water/history'">
          <view class="water">
            <text class="heading">洗澡水控</text>
            <text class="hint">用水从一卡通余额扣费。当前不支持在此充值。</text>
            <text v-if="submitting" class="hint">正在提交，请稍候…</text>
            <template v-else-if="confirming">
              <text class="question">{{ confirming.start ? '确认开启设备 ' : '确认结束用水并结算订单 ' }}{{ confirming.id }}？</text>
              <view class="row">
                <button class="plain" :disabled="busy" @click="confirming = undefined">取消</button>
                <button class="primary" :disabled="busy" @click="submitWater">{{ busy ? '提交中…' : '确认' }}</button>
              </view>
            </template>
            <template v-else-if="orders.length">
              <view v-for="order in orders" :key="order" class="row order">
                <text>用水订单 {{ order }}</text>
                <button class="plain" :disabled="busy || !verified" @click="confirming = { start: false, id: order }">结束并结算</button>
              </view>
            </template>
            <template v-else-if="verified">
              <input v-model="device" class="field" type="text" maxlength="20" placeholder="水控设备号（6 至 20 位数字）" :disabled="busy" />
              <button class="primary" :disabled="busy || !validDevice" @click="confirming = { start: true, id: device }">开始用水</button>
            </template>
            <text v-else class="hint">请刷新核对未结订单后再操作。</text>
          </view>
        </template>
        <view class="row">
          <text class="heading">{{ local ? '本地流水' : kind === 'water/history' ? '用水记录' : '交易流水' }}</text>
          <button v-if="owner" class="plain" :disabled="busy || !!confirming" @click="refresh">刷新</button>
        </view>
        <text v-if="busy" class="hint" role="status">正在处理…</text>
        <text v-else-if="!rows.length && !error" class="hint">暂无流水</text>
        <scroll-view v-else-if="rows.length" scroll-y class="ledger">
          <view v-for="(row, index) in rows" :key="index" class="row entry">
            <view class="details">
              <text>{{ row.title }}</text>
              <text class="meta">{{ [row.time, row.scene].filter(Boolean).join(' · ') }}</text>
            </view>
            <view class="value">
              <text :class="{ income: row.amount > 0 }">{{ row.amount > 0 ? '+' : '' }}{{ row.amount.toFixed(2) }}</text>
              <text v-if="row.balance != null" class="meta">余额 {{ row.balance.toFixed(2) }}</text>
            </view>
          </view>
          <button v-if="more" class="plain" :disabled="busy" @click="nextPage">加载更多</button>
        </scroll-view>
      </template>
      <text v-if="notice" class="hint" role="status">{{ notice }}</text>
      <text v-if="error" class="error" role="alert">{{ error }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, computed, onBeforeUnmount } from 'vue'
import { CardError, SessionExpired, createCardClient, type Entry, type Ledger } from '@/features/campus-card/api'
import { configuredOrigin, sendCardRequest } from '@/features/campus-card/transport'
import { readStatement } from '@/features/campus-card/statement'

const origin = configuredOrigin()
const client = createCardClient(origin, sendCardRequest)
const tabs = [
  { key: 'transactions', name: '一卡通' },
  { key: 'canteen', name: '食堂超市' },
  { key: 'water/history', name: '洗澡水控' },
] as const
const owner = ref('')
const account = ref('')
const password = ref('')
const statement = ref('')
const importing = ref(false)
const local = ref(false)
const balance = ref<number>()
const status = ref('')
const kind = ref<Ledger>('transactions')
const rows = ref<Entry[]>([])
const page = ref(0)
const more = ref(false)
const busy = ref(false)
const error = ref('')
const notice = ref('')
const device = ref('')
const validDevice = computed(() => /^\d{6,20}$/.test(device.value))
const submitting = ref(false)
defineExpose({ submitting })
const orders = ref<string[]>([])
const verified = ref(false)
const confirming = ref<{ start: boolean; id: string }>()
let disposed = false

function switchMode(useLocal: boolean) {
  importing.value = useLocal
  account.value = password.value = statement.value = error.value = notice.value = ''
}

function clearLedger() {
  rows.value = []
  page.value = 0
  more.value = false
}

function reset() {
  void client.logout().catch(() => undefined)
  switchMode(false)
  local.value = verified.value = false
  status.value = owner.value = device.value = ''
  balance.value = confirming.value = undefined
  orders.value = []
  kind.value = 'transactions'
  clearLedger()
}

onBeforeUnmount(() => {
  disposed = true
  reset()
})

function importLedger() {
  try {
    rows.value = readStatement(statement.value)
    balance.value = rows.value[0].balance
    local.value = true
    statement.value = error.value = ''
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : '请核对账单格式。'
  }
}

async function run(action: () => Promise<void>) {
  if (busy.value || disposed) return
  busy.value = true
  error.value = notice.value = ''
  try {
    await action()
  } catch (cause) {
    if (cause instanceof SessionExpired) {
      const warning = notice.value
      reset()
      notice.value = warning
    }
    error.value = cause instanceof CardError ? cause.message : '无法连接一卡通，请检查网络后刷新。'
  } finally {
    busy.value = false
  }
}

async function loadPage(number: number) {
  const result = await client.ledger(kind.value, number)
  rows.value = number === 1 ? result.rows : rows.value.concat(result.rows)
  page.value = number
  more.value = result.more
}

async function sync() {
  clearLedger()
  balance.value = undefined
  status.value = ''
  verified.value = false
  const tasks = [
    client.balance().then(result => {
      balance.value = result.value
      status.value = result.status
    }),
    loadPage(1),
  ]
  if (kind.value === 'water/history') {
    tasks.push(client.orders().then(result => {
      orders.value = result
      verified.value = true
    }))
  }
  const results = await Promise.allSettled(tasks)
  const failures = results.filter((r): r is PromiseRejectedResult => r.status === 'rejected')
  if (failures.some(r => r.reason instanceof SessionExpired)) throw new SessionExpired()
  if (failures.length) throw new CardError('部分数据未能读取，请刷新核对。')
}

function login() {
  if (!account.value.trim() || !password.value) return
  void run(async () => {
    const pending = client.login(account.value, password.value)
    password.value = ''
    owner.value = await pending
    account.value = ''
    if (disposed) return reset()
    await sync()
  })
}

function refresh() { void run(sync) }
function nextPage() { if (more.value) void run(() => loadPage(page.value + 1)) }
function selectTab(next: Ledger) {
  if (busy.value || next === kind.value) return
  confirming.value = undefined
  kind.value = next
  refresh()
}

function submitWater() {
  const action = confirming.value
  if (!action || !verified.value) return
  void run(async () => {
    verified.value = false
    confirming.value = undefined
    submitting.value = true
    try {
      if (action.start) {
        orders.value = [await client.start(action.id)]
        verified.value = true
        notice.value = '用水已开启，用完请点击「结束并结算」。'
      } else {
        await client.settle(action.id)
        orders.value = orders.value.filter(id => id !== action.id)
        notice.value = '结算已提交，请核对余额和用水记录。'
      }
    } catch (cause) {
      notice.value = '用水操作结果未确认，请先核对订单和现场设备，避免重复操作。'
      if (cause instanceof SessionExpired) throw cause
      return
    } finally {
      submitting.value = false
    }
    if (!action.start && !disposed) await sync()
  })
}
</script>

<style scoped>
.panel { background: white; border: 1px solid #d3e4da; border-radius: 16px; overflow: hidden; color: #17372b; font-size: 14px; line-height: 1.5; }
.hero { background: linear-gradient(115deg, #135744, #087a69); color: #fff; padding: 15px 16px; }
.row { display: flex; align-items: center; justify-content: space-between; gap: 10px; }
.amount, .caption, .heading, .hint, .error, .meta, .question { display: block; }
.amount { font-size: 32px; font-weight: 700; font-variant-numeric: tabular-nums; }
.caption { font-size: 13px; color: #def6e9; margin-top: 4px; }
.body { padding: 14px; }
.heading { font-weight: 650; font-size: 16px; }
.hint, .meta { color: #566e62; margin-top: 5px; font-size: 13px; overflow-wrap: anywhere; }
.error { margin-top: 10px; color: #993f27; }
.field { box-sizing: border-box; width: 100%; height: 44px; padding: 9px 10px; margin-top: 10px; border: 1px solid #ccdfd4; border-radius: 9px; font-size: 14px; }
.sheet { height: 116px; line-height: 1.6; }
button { font-size: 14px; margin: 0; line-height: 1.5; padding: 9px 10px; background: transparent; color: #10644b; }
button::after { border: 0; }
button[disabled] { opacity: .6; }
.exit { color: #fff; background: #ffffff20; font-size: 13px; padding: 6px 10px; }
.primary { margin-top: 12px; color: white; background: #087561; }
.row .primary { margin-top: 0; }
.plain { flex: none; }
.tabs { display: flex; padding: 3px; border-radius: 10px; background: #eff5f1; margin-bottom: 10px; }
.tabs button { flex: 1; padding: 8px 0; font-size: 13px; }
.tabs .selected { background: white; box-shadow: 0 1px 4px #1743291a; font-weight: bold; }
.ledger { max-height: 310px; }
.entry, .water { padding: 10px 0; border-bottom: 1px solid #e1ede6; }
.details, .question, .order { overflow-wrap: anywhere; min-width: 0; }
.order, .question { margin-top: 10px; }
.value { flex: none; text-align: right; font-variant-numeric: tabular-nums; font-weight: 600; }
.meta { font-weight: 400; font-size: 12px; }
.income { color: #007567; }
</style>
