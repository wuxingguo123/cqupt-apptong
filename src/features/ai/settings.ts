import { shallowRef } from 'vue'
import type { Provider } from './providers'

export type AiKey = { id: string; provider: Provider; name: string; key: string }
export type AiSettings = { keys: AiKey[]; activeKey: string; fallback: boolean }

const storageKey = 'cqupt-ai-v1'
const settings = shallowRef<AiSettings>({ keys: [], activeKey: '', fallback: true })
let loaded = false
let persisted = false
let sequence = 0

export function getAiSettings() {
  if (!loaded) {
    // #ifdef APP-PLUS
    const stored = uni.getStorageSync(storageKey)
    if (Array.isArray(stored?.keys)) {
      settings.value = stored
      persisted = true
    }
    // #endif
    loaded = true
  }
  return settings.value
}

function save(next: AiSettings) {
  // #ifdef APP-PLUS
  uni.setStorageSync(storageKey, next)
  persisted = true
  // #endif
  settings.value = next
}

export function adoptLegacyAiSettings(legacy: AiSettings) {
  getAiSettings()
  if (persisted) return true
  try {
    save(legacy)
    return true
  } catch {
    settings.value = legacy
    return false
  }
}

export function addAiKey(entry: Omit<AiKey, 'id'>) {
  const current = getAiSettings()
  if (current.keys.some(saved => saved.provider === entry.provider && saved.key === entry.key)) {
    throw new Error('这个密钥已经添加。')
  }
  const id = `${Date.now()}-${++sequence}`
  save({ ...current, keys: [...current.keys, { ...entry, id }], activeKey: current.activeKey || id })
}

export function deleteAiKey(id: string) {
  const current = getAiSettings()
  const keys = current.keys.filter(key => key.id !== id)
  save({ ...current, keys, activeKey: current.activeKey === id ? keys[0]?.id ?? '' : current.activeKey })
}

export function setActiveAiKey(id: string) {
  const current = getAiSettings()
  if (current.keys.some(key => key.id === id)) save({ ...current, activeKey: id })
}

export function setAiFallback(fallback: boolean) {
  save({ ...getAiSettings(), fallback })
}

export function orderedAiKeys() {
  const { keys, activeKey, fallback } = getAiSettings()
  const active = keys.find(key => key.id === activeKey) ?? keys[0]
  if (!active) return []
  return fallback ? [active, ...keys.filter(key => key.id !== active.id)] : [active]
}
