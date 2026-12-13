import { reactive } from 'vue'
import { adoptLegacyAiSettings, type AiKey, type AiSettings } from '../ai/settings'
import { requestNotificationPermission, showNotification, speak } from './alerts'
import { ClassroomMonitor } from './monitor'
import type { Activity, MonitorStatus } from './monitor'
import type { Session } from './api'

const storageKey = 'cqupt-yuketang-v1'
export const alertTypes = [
  { value: 'signin', label: '签到' },
  { value: 'problem', label: '答题' },
  { value: 'call', label: '点名' },
] as const
export type AlertType = typeof alertTypes[number]['value']
type AlertSettings = { enabled: boolean; events: AlertType[] }
export type Account = {
  key: string
  session: Session
  expired: boolean
  monitoring: boolean
  autoAnswer: boolean
  notification: AlertSettings
  voice: AlertSettings
  events: Activity[]
}
type StoredAccount = Account & {
  ai?: Omit<AiSettings, 'keys'> & { keys: (Omit<AiKey, 'provider'> & { provider: 'deepseek' | 'qwen' })[] }
}

export const yuketang = reactive({
  accounts: [] as Account[],
  selected: '',
  statuses: {} as Record<string, MonitorStatus>,
})

let loaded = false
const monitors = new Map<string, ClassroomMonitor>()
let isApp = false
// #ifdef APP-PLUS
isApp = true
// #endif
export { isApp }

function defaultAlert(): AlertSettings {
  return { enabled: true, events: alertTypes.map(({ value }) => value) }
}

function save() {
  uni.setStorageSync(storageKey, { accounts: yuketang.accounts, selected: yuketang.selected })
}

export function loadAccounts() {
  if (loaded || !isApp) return
  const stored = uni.getStorageSync(storageKey)
  const accounts: StoredAccount[] = Array.isArray(stored?.accounts) ? stored.accounts : []
  yuketang.accounts = accounts
  yuketang.selected = yuketang.accounts.some(account => account.key === stored?.selected)
    ? stored.selected
    : yuketang.accounts[0]?.key ?? ''
  migrateAiSettings(accounts)
  loaded = true
}

function migrateAiSettings(accounts: StoredAccount[]) {
  const selected = accounts.find(({ key }) => key === yuketang.selected)
  const ordered = selected ? [selected, ...accounts.filter(account => account !== selected)] : accounts
  const legacy = ordered.flatMap(({ ai }) => ai && Array.isArray(ai.keys) ? [ai] : [])
  if (!legacy.length) return

  const preferred = legacy.find(({ keys }) => keys.length)
  const keys: AiKey[] = []
  for (const settings of legacy) {
    for (const entry of settings.keys) {
      const provider = entry.provider === 'qwen' ? 'modelscope' : entry.provider
      if (!keys.some(saved => saved.provider === provider && saved.key === entry.key)) keys.push({ ...entry, provider })
    }
  }
  const activeKey = keys.find(({ id }) => id === preferred?.activeKey)?.id ?? keys[0]?.id ?? ''
  if (!adoptLegacyAiSettings({ keys, activeKey, fallback: preferred?.fallback ?? true })) return

  for (const account of accounts) delete account.ai
  try {
    save()
  } catch {
    // Saved app-wide settings take precedence when legacy cleanup is retried.
  }
}

export function selectAccount(key: string) {
  yuketang.selected = key
  save()
}

export function saveSession(session: Session) {
  const key = `${session.domain}/${session.id}`
  stopMonitor(key)
  let account = yuketang.accounts.find(account => account.key === key)
  if (account) {
    account.session = session
    account.expired = false
  } else {
    yuketang.accounts.push({
      key,
      session,
      expired: false,
      monitoring: true,
      autoAnswer: true,
      notification: defaultAlert(),
      voice: defaultAlert(),
      events: [],
    })
    account = yuketang.accounts[yuketang.accounts.length - 1]
  }
  selectAccount(key)
  syncMonitor(account)
  if (account.notification.enabled) requestNotificationPermission()
}

export function removeAccount(account: Account) {
  stopMonitor(account.key)
  delete yuketang.statuses[account.key]
  yuketang.accounts = yuketang.accounts.filter(({ key }) => key !== account.key)
  if (yuketang.selected === account.key) yuketang.selected = yuketang.accounts[0]?.key ?? ''
  save()
}

export function expireSession(session: Session) {
  const account = yuketang.accounts.find(({ session: current }) =>
    current.id === session.id && current.domain === session.domain && current.cookie === session.cookie)
  if (!account || account.expired) return
  account.session.cookie = ''
  account.expired = true
  syncMonitor(account)
  save()
}

export function updateSettings(account: Account) {
  save()
  syncMonitor(account)
  monitors.get(account.key)?.updateAnswering()
}

function stopMonitor(key: string) {
  monitors.get(key)?.stop()
  monitors.delete(key)
}

function syncMonitor(account: Account) {
  const { key } = account
  if (!account.monitoring || account.expired || !account.session.cookie) {
    stopMonitor(key)
    yuketang.statuses[key] = { state: 'paused', lessons: [] }
    return
  }
  if (monitors.has(key)) return
  yuketang.statuses[key] = { state: 'connecting', lessons: [] }
  const session = { ...account.session }
  const monitor = new ClassroomMonitor(session, () => account, {
    status: status => { yuketang.statuses[key] = status },
    activity: event => {
      account.events = [event, ...account.events].slice(0, 6)
      save()
      if (event.kind === 'lesson' || event.kind === 'session') return
      const spoken = event.lesson ? `${event.lesson}，${event.title}` : event.title
      if (account.notification.enabled && account.notification.events.includes(event.kind)) showNotification(spoken)
      if (account.voice.enabled && account.voice.events.includes(event.kind)) speak(spoken)
    },
    expired: () => expireSession(session),
  })
  monitors.set(key, monitor)
  void monitor.refresh()
}

export function resumeYuketang() {
  if (!isApp) return
  loadAccounts()
  for (const account of yuketang.accounts) {
    const previous = monitors.get(account.key)
    if (previous) void previous.refresh()
    else syncMonitor(account)
  }
}
