import { chatWithKey } from '../ai/client'
import type { AiKey } from '../ai/settings'
import { headerValues, request } from './api'
import type { Id } from './api'

export type Problem = {
  problemId: Id
  problemType: number
  cover?: string
  presentation: Id
  options?: { key: string }[]
  pollingCount?: number
  limit?: number | string
  sendTime?: number | string
  result?: unknown
}
export type Answer = { value: string | string[]; source: 'ai' | 'random' | 'blank' }

export function choices(problem: Problem) {
  return Array.from(new Set((problem.options ?? []).map(({ key }) => key).filter(Boolean)))
}

function choiceLimit(problem: Problem, options: string[]) {
  if (problem.problemType === 1) return 1
  if (problem.problemType === 3) return Math.max(1, Math.min(Math.floor(Number(problem.pollingCount)) || 1, options.length))
  return options.length
}

export function fallbackAnswer(problem: Problem): Answer | undefined {
  if (problem.problemType === 5) return { value: ' ', source: 'blank' }
  const options = choices(problem)
  if (!options.length) return
  const count = 1 + Math.floor(Math.random() * choiceLimit(problem, options))
  const value: string[] = []
  while (value.length < count) {
    const index = Math.floor(Math.random() * options.length)
    value.push(options.splice(index, 1)[0])
  }
  return { value, source: 'random' }
}

export async function aiAnswer(problem: Problem, keys: AiKey[], cutoff: number): Promise<Answer | undefined> {
  const cover = problem.cover
  const options = choices(problem)
  if (!cover || !/^https?:\/\//i.test(cover) || (problem.problemType !== 5 && !options.length)) return
  const count = choiceLimit(problem, options)
  const prompt = problem.problemType === 5
    ? '请阅读图片中的简答题，只回复简洁的答案。'
    : `请阅读图片并从 ${options.join('、')} 中${problem.problemType === 3 ? '选择最合理的选项' : '选出正确选项'}，最多选 ${count} 项。只回复选项编号，用空格分隔。`

  let inlineImage: string | undefined
  for (const key of keys) {
    if (Date.now() >= cutoff) return
    try {
      if (key.provider === 'deepseek' && !inlineImage) {
        const { data, header } = await request<ArrayBuffer>(cover, {
          responseType: 'arraybuffer',
          timeout: Math.min(5000, cutoff - Date.now()),
        })
        if (!data?.byteLength || data.byteLength > 16 * 1024 * 1024) throw new Error('课件图片无法读取。')
        const mime = headerValues(header, 'Content-Type')[0]?.split(';')[0]?.trim()
        inlineImage = `data:${mime?.startsWith('image/') ? mime : 'image/jpeg'};base64,${uni.arrayBufferToBase64(data)}`
      }
      const remaining = cutoff - Date.now()
      if (remaining <= 0) return
      const reply = await chatWithKey(key, [{
        role: 'user',
        content: [
          { type: 'text', text: prompt },
          { type: 'image_url', image_url: { url: key.provider === 'deepseek' && inlineImage ? inlineImage : cover } },
        ],
      }], { timeout: Math.min(30_000, remaining), maxTokens: problem.problemType === 5 ? 512 : 64 })
      if (Date.now() >= cutoff) return
      if (problem.problemType === 5) return { value: reply, source: 'ai' }
      const tokens = reply.toUpperCase().split(/[\s,，、;；]+/)
      const value = options.filter(option => tokens.includes(option.toUpperCase())).slice(0, count)
      if (value.length) return { value, source: 'ai' }
    } catch {
      // The next saved key can use the remaining time.
    }
  }
}
