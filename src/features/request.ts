export type RequestOptions = Pick<UniNamespace.RequestOptions, 'method' | 'data' | 'header' | 'timeout' | 'responseType'>

export class RequestError extends Error {
  constructor(public status: number, message: string) { super(message) }
}

export async function request<T>(url: string, options: RequestOptions = {}) {
  const response = await new Promise<UniNamespace.RequestSuccessCallbackResult>((resolve, reject) => {
    uni.request({
      url,
      timeout: 8000,
      ...options,
      success: resolve,
      fail: () => reject(new Error('网络连接失败，请稍后重试。')),
    })
  })
  if (response.statusCode < 200 || response.statusCode >= 300) {
    throw new RequestError(response.statusCode, `请求失败（HTTP ${response.statusCode}）`)
  }
  return { ...response, data: response.data as T }
}
