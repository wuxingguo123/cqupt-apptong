// #ifdef APP-PLUS
import { create, invoke, type JavaObject } from '../xuezaicqupt/standard-android'
// #endif
import { catalogUrl, isCourseAddress, isLoginAddress } from './endpoints'

export class ChaoxingLoginRequired extends Error {}

export interface ChaoxingResponse {
  text: string
  url: string
}

export type ChaoxingGet = (url: string, referer?: string) => Promise<ChaoxingResponse>

export function isChaoxingAvailable() {
  // #ifdef APP-PLUS
  if (typeof plus !== 'undefined' && plus.os.name === 'Android') return true
  // #endif
  return false
}

function webCookie(url: string) {
  // #ifdef APP-PLUS
  if (isChaoxingAvailable()) {
    const manager = invoke('android.webkit.CookieManager', 'getInstance')
    return String(invoke(manager, 'getCookie', url) ?? '')
  }
  // #endif
  return ''
}

export function currentChaoxingAccount() {
  return /(?:^|;\s*)_uid=([1-9]\d*)(?:;|$)/.exec(webCookie(catalogUrl))?.[1] ?? ''
}

// #ifdef APP-PLUS
let client: JavaObject | undefined

function getClient() {
  if (!client) {
    const builder = create('okhttp3.OkHttpClient$Builder')
    invoke(builder, 'followRedirects', false)
    invoke(builder, 'followSslRedirects', false)
    client = invoke(builder, 'build')
  }
  if (!client) throw new Error('Android 网络组件暂不可用。')
  return client
}

function get(url: string, referer?: string) {
  const request = create('okhttp3.Request$Builder')
  invoke(request, 'url', url)
  if (referer && isCourseAddress(referer)) invoke(request, 'header', 'Referer', referer)
  const cookie = webCookie(url)
  if (cookie) invoke(request, 'header', 'Cookie', cookie)
  const call = invoke(getClient(), 'newCall', invoke(request, 'build'))
  return new Promise<{ status: number; location: string; text: string }>((resolve, reject) => {
    const timeout = setTimeout(() => {
      reject(new Error('学习通连接超时，请刷新重试。'))
      invoke(call, 'cancel')
    }, 15_000)
    const callbacks = plus.android.implements('okhttp3.Callback', {
      onFailure() {
        clearTimeout(timeout)
        reject(new Error('无法连接学习通，请检查网络后重试。'))
      },
      onResponse(_: JavaObject, response: JavaObject) {
        try {
          const status = Number(invoke(response, 'code'))
          const location = String(invoke(response, 'header', 'Location') ?? '')
          const body = status === 200 ? invoke(response, 'peekBody', 4_000_001) : undefined
          if (body && Number(invoke(body, 'contentLength')) > 4_000_000) {
            throw new Error('学习通返回的数据过长。')
          }
          resolve({ status, location, text: body ? String(invoke(body, 'string')) : '' })
        } catch (cause) {
          reject(cause)
        } finally {
          clearTimeout(timeout)
          invoke(response, 'close')
        }
      },
    })
    if (!callbacks) {
      clearTimeout(timeout)
      reject(new Error('Android 网络组件暂不可用。'))
      return
    }
    try {
      invoke(call, 'enqueue', callbacks)
    } catch (cause) {
      clearTimeout(timeout)
      reject(cause)
    }
  })
}
// #endif

export function chaoxingGet(account: string): ChaoxingGet {
  return async (initial, referer) => {
    // #ifdef APP-PLUS
    if (isChaoxingAvailable()) {
      let url = initial
      for (let redirects = 0; redirects < 6; redirects++) {
        if (!account || currentChaoxingAccount() !== account || isLoginAddress(url)) {
          throw new ChaoxingLoginRequired()
        }
        if (!isCourseAddress(url)) throw new Error('学习通返回的链接无效。')
        const response = await get(url, referer)
        if (currentChaoxingAccount() !== account || response.status === 401) throw new ChaoxingLoginRequired()
        if (response.status === 200) return { text: response.text, url }
        if (!response.location || ![301, 302, 303, 307, 308].includes(response.status)) {
          throw new Error(`读取学习通失败（HTTP ${response.status}）。`)
        }
        const previous = url
        const uri = create('java.net.URI', url)
        url = String(invoke(invoke(uri, 'resolve', response.location), 'toString'))
        referer = previous
      }
      throw new Error('学习通页面跳转次数过多。')
    }
    // #endif
    throw new Error('请在 Android App 中使用学习通。')
  }
}
