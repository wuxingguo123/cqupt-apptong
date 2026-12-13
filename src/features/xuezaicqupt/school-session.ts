import { credentialRevision, readCredential } from '../credentials'
import { LearningSignInRequired, SchoolLoginUnavailable } from './android'
import { signInLearning } from './api'

type SchoolProfile = Awaited<ReturnType<typeof signInLearning>>
type Session = { revision: number; promise: Promise<SchoolProfile>; pending: boolean }
let session: Session | undefined

export class SchoolLoginFailed extends Error {}

export class SchoolAccountRequired extends SchoolLoginFailed {
  constructor() { super('请在个人页填写重邮统一身份认证账号和密码。') }
}

export async function useSchoolSession(retry = false): Promise<SchoolProfile> {
  const revision = credentialRevision('school')
  if (session?.revision === revision && (session.pending || !retry)) return session.promise
  if (session?.pending) {
    await session.promise.catch(() => undefined)
    return useSchoolSession(retry)
  }

  const credential = (() => {
    try {
      return readCredential('school')
    } catch {
      throw new SchoolLoginFailed('无法读取已保存的校园账号，请在个人页重新填写。')
    }
  })()
  if (!credential?.account || !credential.secret) throw new SchoolAccountRequired()

  const next: Session = {
    revision,
    pending: true,
    promise: signInLearning(credential.account, credential.secret).then(profile => {
      if (revision !== credentialRevision('school')) throw new SchoolAccountRequired()
      return profile
    }).catch(cause => {
      if (cause instanceof SchoolLoginUnavailable && session === next) session = undefined
      if (cause instanceof SchoolLoginFailed) throw cause
      throw new SchoolLoginFailed(cause instanceof Error ? cause.message : '校园登录失败，请重试。')
    }).finally(() => { next.pending = false }),
  }
  session = next
  return next.promise
}

export async function readWithSchoolSession<T>(read: (profile: SchoolProfile) => Promise<T>, retry = false) {
  const revision = credentialRevision('school')
  const profile = await useSchoolSession(retry)
  const attemptedSession = session
  try {
    return await read(profile)
  } catch (cause) {
    if (!(cause instanceof LearningSignInRequired)) throw cause
    if (revision !== credentialRevision('school')) throw new SchoolAccountRequired()
    return read(await useSchoolSession(session === attemptedSession))
  }
}
