export const providers = {
  dashscope: {
    label: '通义千问（阿里云百炼）',
    url: 'https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions',
    model: 'qwen3-vl-plus',
    settings: { enable_thinking: false },
  },
  deepseek: {
    label: 'DeepSeek',
    url: 'https://api.deepseek.com/chat/completions',
    model: 'deepseek-flash',
    settings: { thinking: { type: 'disabled' } },
  },
  modelscope: {
    label: 'ModelScope',
    url: 'https://api-inference.modelscope.cn/v1/chat/completions',
    model: 'Qwen/Qwen3.5-397B-A17B',
    settings: { chat_template_kwargs: { enable_thinking: false } },
  },
} as const

export type Provider = keyof typeof providers
export const providerOptions = (Object.keys(providers) as Provider[]).map(value => ({ value, ...providers[value] }))
