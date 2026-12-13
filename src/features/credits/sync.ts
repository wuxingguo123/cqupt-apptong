import { accountHash } from '../account-hash'
import { credentialRevision, readCredential } from '../credentials'
import { loadCreditReport, rounded, type CreditReport } from './audit'
// #ifdef APP-PLUS
import { academicPageReader, standardLearningAvailable } from '../xuezaicqupt/standard-android'
// #endif

export function creditsAvailable() {
  // #ifdef APP-PLUS
  return typeof plus !== 'undefined' && plus.os.name === 'Android' && standardLearningAvailable()
  // #endif
  return false
}

function recordChange(account: string, report: CreditReport) {
  if (report.warnings.length) return
  const key = 'cqupt-credits-v1:' + accountHash(JSON.stringify([account, report.student, report.plan?.id]))
  try {
    const last = uni.getStorageSync(key)
    uni.setStorageSync(key, { earned: report.earned, checkedAt: report.checkedAt })
    if (Number.isFinite(last?.earned) && Number.isFinite(last?.checkedAt)) {
      return { delta: rounded(report.earned - last.earned), since: last.checkedAt as number }
    }
  } catch {
    report.warnings.push('本次无法保存学分合计，仍可查看学期变化。')
  }
}

export async function syncCredits() {
  // #ifdef APP-PLUS
  if (creditsAvailable()) {
    const revision = credentialRevision('school')
    const credentials = readCredential('school')
    if (!credentials?.account || !credentials.secret) throw new Error('请先在个人页填写校园账号和密码。')
    const read = academicPageReader(credentials.account, credentials.secret)
    const checkAccount = () => {
      if (credentialRevision('school') !== revision) throw new Error('校园账号已更改，请重新同步。')
    }
    const report = await loadCreditReport(async (page, id) => {
      checkAccount()
      return read(page, id)
    })
    checkAccount()
    return { report, change: recordChange(credentials.account, report) }
  }
  // #endif
  throw new Error('请在 Android App 中同步教务学分。')
}
