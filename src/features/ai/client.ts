import { request, RequestError } from '../request'
import { providers } from './providers'
import { orderedAiKeys, type AiKey } from './settings'

type ContentPart = { type: 'text'; text: string } | { type: 'image_url'; image_url: { url: string } }
export type AiMessage =
  | { role: 'system' | 'assistant'; content: string }
  | { role: 'user'; content: string | ContentPart[] }
type ChatOptions = { timeout?: number; maxTokens?: number }

const requestErrors: Record<number, string> = {
  401: '密钥无效，请核对服务商、地区和密钥。',
  402: '账号余额不足，请到服务商查看。',
  403: '密钥权限不足，请到服务商查看。',
  429: '服务限流，请检查额度或稍后重试。',
}

export async function chatWithKey(key: AiKey, messages: AiMessage[], { timeout = 30_000, maxTokens = 1024 }: ChatOptions = {}) {
  const provider = providers[key.provider]
  try {
    const { data } = await request<{ choices?: { message?: { content?: unknown } }[] }>(provider.url, {
      method: 'POST',
      header: { Authorization: `Bearer ${key.key}`, 'Content-Type': 'application/json' },
      timeout,
      data: { model: provider.model, messages, max_tokens: maxTokens, ...provider.settings },
    })
    const content = data?.choices?.[0]?.message?.content
    if (typeof content === 'string' && content.trim()) return content.trim()
    throw new Error('服务没有返回有效内容。')
  } catch (cause) {
    if (cause instanceof RequestError && requestErrors[cause.status]) {
      throw new Error(requestErrors[cause.status])
    }
    throw cause
  }
}

export async function chatWithAi(messages: AiMessage[], options?: ChatOptions) {
  let error: unknown = new Error('请先在「个人 → AI 大模型」添加 API 密钥。')
  for (const key of orderedAiKeys()) {
    try {
      return await chatWithKey(key, messages, options)
    } catch (cause) {
      error = cause
    }
  }
  throw error
}

export function testAiKey(key: AiKey) {
  return chatWithKey(key, [{ role: 'user', content: '请只回复 OK。' }], { timeout: 15_000, maxTokens: 64 })
}
