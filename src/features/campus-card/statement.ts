import type { Entry } from './api'

// Plain columns copied from a statement. Reject ambiguous amounts and incomplete rows.
export function readStatement(text: string): Entry[] {
  const lines = text.trim().split(/\r?\n/)
  if (/^(交易时间|时间|日期)[,，\t]/.test(lines[0])) lines.shift()
  if (!lines.length || lines.length > 500) throw new Error('每次可粘贴 1 至 500 条流水。')
  return lines.map((line, index) => {
    const parts = line.split(/[,，\t]/).map(part => part.trim())
    const [time, title, delta, balance] = parts
    const date = /^(\d{4})-(\d\d)-(\d\d)(?: ([01]\d|2[0-3]):[0-5]\d(?::[0-5]\d)?)?$/.exec(time)
    const money = /^[+-]?\d{1,10}(?:\.\d{1,2})?$/
    if (!date || new Date(time.slice(0, 10) + 'T00:00:00Z').toJSON()?.slice(0, 10) !== time.slice(0, 10)
      || !title || parts.length < 3 || parts.length > 4 || !money.test(delta) || (balance && !money.test(balance))) {
      throw new Error('第 ' + (index + 1) + ' 条流水格式不符，请核对日期和金额。')
    }
    return { title, time, amount: Number(delta), balance: balance ? Number(balance) : undefined }
  }).sort((a, b) => b.time.localeCompare(a.time))
}
