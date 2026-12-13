// #ifdef APP-PLUS
import { create, invoke } from './xuezaicqupt/standard-android'
// #endif

export type CredentialId = 'school' | 'charging' | 'chaoxing'
type Credential = { account: string; secret: string }

const storagePrefix = 'cqupt-credential-v1:'
const revisions: Record<CredentialId, number> = { school: 0, charging: 0, chaoxing: 0 }
const sessionCredentials: Partial<Record<CredentialId, Credential>> = {}

function encryptedStorageAvailable() {
  // #ifdef APP-PLUS
  if (typeof plus !== 'undefined' && plus.os.name === 'Android') return true
  // #endif
  return false
}

export function credentialRevision(id: CredentialId) {
  return revisions[id]
}

export function hasSavedCredential(id: CredentialId) {
  return credentialStorage(id) !== undefined
}

export function credentialStorage(id: CredentialId) {
  if (sessionCredentials[id]) return 'session'
  if (encryptedStorageAvailable() && uni.getStorageSync(storagePrefix + id)) return 'encrypted'
}

export function removeCredential(id: CredentialId) {
  if (encryptedStorageAvailable()) uni.removeStorageSync(storagePrefix + id)
  delete sessionCredentials[id]
  revisions[id]++
}

export function openAccountSettings(section: CredentialId | 'rain', domain?: string) {
  const query = `section=${section}${domain ? `&domain=${encodeURIComponent(domain)}` : ''}`
  uni.navigateTo({ url: `/pages/profile/accounts?${query}` })
}

// #ifdef APP-PLUS
const keyAlias = 'cn.cqupt.apptong.credentials.v1'
const cipherName = 'AES/GCM/NoPadding'
const base64 = 'android.util.Base64'
const encryptMode = 1
const decryptMode = 2
const noWrap = 2

function keystoreKey(generate: boolean) {
  const store = invoke('java.security.KeyStore', 'getInstance', 'AndroidKeyStore')
  invoke(store, 'load', null)
  const existing = invoke(store, 'getKey', keyAlias, null)
  if (existing || !generate) return existing

  const purposes = 3 // PURPOSE_ENCRYPT | PURPOSE_DECRYPT
  const builder = create('android.security.keystore.KeyGenParameterSpec$Builder', keyAlias, purposes)
  const modes = invoke(create('java.lang.String', 'GCM'), 'split', ',')
  const paddings = invoke(create('java.lang.String', 'NoPadding'), 'split', ',')
  invoke(builder, 'setBlockModes', modes)
  invoke(builder, 'setEncryptionPaddings', paddings)
  const parameters = invoke(builder, 'build')
  const generator = invoke('javax.crypto.KeyGenerator', 'getInstance', 'AES', 'AndroidKeyStore')
  invoke(generator, 'init', parameters)
  return invoke(generator, 'generateKey')
}

function utf8(value: string) {
  return invoke(create('java.lang.String', value), 'getBytes', 'UTF-8')
}

function encode(bytes: unknown) {
  if (bytes == null) throw new Error('系统加密失败。')
  const value = invoke(base64, 'encodeToString', bytes, noWrap)
  if (typeof value !== 'string' || !value) throw new Error('系统加密失败。')
  return value
}
// #endif

export function saveCredential(id: CredentialId, credential: Credential) {
  // #ifdef APP-PLUS
  if (encryptedStorageAvailable()) {
    try {
      const key = keystoreKey(true)
      if (!key) throw new Error('无法读取系统加密密钥。')
      const cipher = invoke('javax.crypto.Cipher', 'getInstance', cipherName)
      invoke(cipher, 'init', encryptMode, key)
      const iv = encode(invoke(cipher, 'getIV'))
      const encrypted = encode(invoke(cipher, 'doFinal', utf8(JSON.stringify({ id, ...credential }))))
      uni.setStorageSync(storagePrefix + id, `${iv}.${encrypted}`)
      delete sessionCredentials[id]
      revisions[id]++
      return
    } catch {
      uni.removeStorageSync(storagePrefix + id)
    }
  }
  // #endif
  sessionCredentials[id] = { ...credential }
  revisions[id]++
}

export function readCredential(id: CredentialId): Credential | undefined {
  const temporary = sessionCredentials[id]
  if (temporary) return { ...temporary }
  // #ifdef APP-PLUS
  if (encryptedStorageAvailable()) {
    const stored = uni.getStorageSync(storagePrefix + id)
    if (!stored) return
    const [iv, encrypted, extra] = typeof stored === 'string' ? stored.split('.') : []
    const key = keystoreKey(false)
    if (!iv || !encrypted || extra !== undefined || !key) throw new Error('已保存的凭据无法解密。')
    const cipher = invoke('javax.crypto.Cipher', 'getInstance', cipherName)
    const parameters = create('javax.crypto.spec.GCMParameterSpec', 128, invoke(base64, 'decode', iv, noWrap))
    invoke(cipher, 'init', decryptMode, key, parameters)
    const decoded = invoke(cipher, 'doFinal', invoke(base64, 'decode', encrypted, noWrap))
    if (decoded == null) throw new Error('已保存的凭据无法解密。')
    const credential = JSON.parse(String(invoke(create('java.lang.String', decoded, 'UTF-8'), 'toString')))
    if (credential?.id !== id || typeof credential.account !== 'string' || typeof credential.secret !== 'string') {
      throw new Error('已保存的凭据格式异常。')
    }
    return { account: credential.account, secret: credential.secret }
  }
  // #endif
}
