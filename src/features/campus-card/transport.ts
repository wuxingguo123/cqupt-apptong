import { cardOrigin, type Transport } from './api'
// #ifdef APP-PLUS
import { create, invoke, type JavaObject } from '../xuezaicqupt/standard-android'
// #endif

const timeoutMs = 18000
export function configuredOrigin() {
  // #ifdef H5
  return cardOrigin(import.meta.env.VITE_CAMPUS_CARD_ORIGIN)
  // #endif
  // #ifdef APP-PLUS
  if (typeof plus !== 'undefined' && plus.os.name === 'Android') {
    return cardOrigin(import.meta.env.VITE_CAMPUS_CARD_ORIGIN)
  }
  // #endif
  return ''
}

// #ifdef APP-PLUS
let client: JavaObject | undefined

function androidClient() {
  if (!client) {
    const builder = create('okhttp3.OkHttpClient$Builder')
    invoke(builder, 'followRedirects', false)
    invoke(builder, 'followSslRedirects', false)
    invoke(builder, 'retryOnConnectionFailure', false)
    client = invoke(builder, 'build')
  }
  if (!client) throw new Error('Android 网络组件不可用。')
  return client
}
// #endif

export const sendCardRequest: Transport = async (url, sid, data) => {
  const headers: Record<string, string> = { Accept: 'application/json', 'Cache-Control': 'no-store' }
  if (sid) headers.Authorization = 'Bearer ' + sid
  if (data) headers['Content-Type'] = 'application/json'
  // #ifdef H5
  const controller = new AbortController()
  const timer = setTimeout(() => controller.abort(), timeoutMs)
  try {
    const response = await fetch(url, {
      method: data ? 'POST' : 'GET', headers, body: JSON.stringify(data), redirect: 'error',
      credentials: 'omit', cache: 'no-store', signal: controller.signal,
    })
    return { status: response.status, text: await response.text() }
  } finally {
    clearTimeout(timer)
  }
  // #endif
  // #ifdef APP-PLUS
  const builder = create('okhttp3.Request$Builder')
  invoke(builder, 'url', url)
  for (const [key, value] of Object.entries(headers)) invoke(builder, 'header', key, value)
  if (data) {
    const type = invoke('okhttp3.MediaType', 'parse', 'application/json')
    invoke(builder, 'post', invoke('okhttp3.RequestBody', 'create', type, JSON.stringify(data)))
  }
  const call = invoke(androidClient(), 'newCall', invoke(builder, 'build'))
  return new Promise<{ status: number; text: string }>((resolve, reject) => {
    const timeout = setTimeout(() => {
      reject(new Error('连接超时'))
      invoke(call, 'cancel')
    }, timeoutMs)
    const callbacks = plus.android.implements('okhttp3.Callback', {
      onFailure() {
        clearTimeout(timeout)
        reject(new Error('无法连接一卡通服务'))
      },
      onResponse(_: JavaObject, response: JavaObject) {
        try {
          const status = Number(invoke(response, 'code'))
          const body = invoke(response, 'peekBody', 1_000_001)
          if (Number(invoke(body, 'contentLength')) > 1_000_000) throw new Error('一卡通响应过长')
          resolve({ status, text: String(invoke(body, 'string')) })
        } catch (error) {
          reject(error)
        } finally {
          clearTimeout(timeout)
          invoke(response, 'close')
        }
      },
    })
    try {
      if (!callbacks) throw new Error('无法创建网络请求')
      invoke(call, 'enqueue', callbacks)
    } catch (error) {
      clearTimeout(timeout)
      reject(error)
    }
  })
  // #endif
  // #ifndef H5
  // #ifndef APP-PLUS
  throw new Error('此平台暂不支持一卡通服务。')
  // #endif
  // #endif
}
