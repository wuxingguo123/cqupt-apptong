import {
  SportsConnectionUnavailable, sportsRecognitionPhotoPath, sportsSavedPhotoName, sportsSavedPhotoPath,
  type SportsAppealPayload, type SportsAppealPhoto,
} from '../zhihuitiyu/portal'

// #ifdef APP-PLUS
import {
  create, downloadSportsRecognitionPhotoWithStandardAndroid, downloadSportsSavedPhotoWithStandardAndroid,
  getSportsWithStandardAndroid, getWithStandardAndroid,
  invoke, loginWithStandardAndroid, postSportsAppealWithStandardAndroid,
  postWithStandardAndroid, standardLearningAvailable,
  removeSportsAppealPhotoWithStandardAndroid, uploadSportsAppealPhotoWithStandardAndroid, uploadWithStandardAndroid,
  type HomeworkFile, type LearningReply,
} from './standard-android'
// #endif

const bridgeClass = 'cn.cqupt.apptong.learning.CampusLearning'

export class LearningSignInRequired extends Error {}
export class SchoolLoginUnavailable extends Error {}
export class SportsAppealStatusUnknown extends Error {}

function customLearningAvailable() {
  // #ifdef APP-PLUS
  if (typeof plus !== 'undefined' && plus.os.name === 'Android') {
    try {
      return Number(plus.android.invoke(bridgeClass, 'version')) === 4
    } catch {
      return false
    }
  }
  // #endif
  return false
}

export function learningModuleAvailable() {
  // #ifdef APP-PLUS
  if (typeof plus !== 'undefined' && plus.os.name === 'Android') {
    return standardLearningAvailable() || customLearningAvailable()
  }
  // #endif
  return false
}

function sportsBridgeVersion() {
  // #ifdef APP-PLUS
  if (typeof plus !== 'undefined' && plus.os.name === 'Android') {
    try {
      return Number(plus.android.invoke(bridgeClass, 'sportsVersion')) || 0
    } catch {
      return 0
    }
  }
  // #endif
  return 0
}

export function sportsLoginAvailable() {
  // #ifdef APP-PLUS
  if (typeof plus !== 'undefined' && plus.os.name === 'Android' && standardLearningAvailable()) return true
  // #endif
  return sportsBridgeVersion() >= 1
}

async function readReply(task: PlusAndroidInstanceObject | null | undefined, timeout: number) {
  // #ifdef APP-PLUS
  if (!task) throw new Error('无法连接学在重邮。')
  const { android } = plus
  const deadline = Date.now() + timeout
  while (Date.now() < deadline) {
    if (android.invoke(task, 'isDone')) {
      return JSON.parse(String(android.invoke(task, 'get'))) as LearningReply
    }
    await new Promise(resolve => setTimeout(resolve, 150))
  }
  android.invoke(task, 'cancel', true)
  throw new Error('连接超时，请重试。')
  // #endif
  throw new Error('请在 Android App 中使用学在重邮。')
}

function readData(reply: LearningReply) {
  if (reply.message) throw new Error(reply.message)
  if (reply.status === 401 || reply.status === 403) throw new LearningSignInRequired()
  if (reply.status === 0) throw new Error('无法连接学在重邮，请检查网络或稍后再试。')
  if (reply.status !== 200) throw new Error('学在重邮暂时无法返回数据，请稍后重试。')
  if (!reply.data || typeof reply.data !== 'object' || Array.isArray(reply.data)) {
    throw new Error('学在重邮返回的数据格式异常。')
  }
  return reply.data as Record<string, unknown>
}

export async function requestSchoolLogin(username: string, password: string) {
  // #ifdef APP-PLUS
  if (standardLearningAvailable()) {
    const reply = await loginWithStandardAndroid(username, password)
    if (reply.status >= 500 && reply.status <= 599) throw new SchoolLoginUnavailable(reply.message)
    return readData(reply)
  }
  const { android } = plus
  const invoke = android.invoke.bind(android) as typeof android.invoke & (
    (target: string, method: string, username: string, password: string) => PlusAndroidInstanceObject
  )
  return readData(await readReply(invoke(bridgeClass, 'login', username, password), 90_000))
  // #endif
  throw new Error('请在 Android App 中登录。')
}

export async function requestLearningJson(path: string) {
  // #ifdef APP-PLUS
  if (standardLearningAvailable()) return readData(await getWithStandardAndroid(path))
  return readData(await readReply(plus.android.invoke(bridgeClass, 'get', path), 40_000))
  // #endif
  throw new Error('请在 Android App 中查看课程。')
}

export async function requestSportsData(path: string): Promise<unknown> {
  // #ifdef APP-PLUS
  const reply = standardLearningAvailable()
    ? await getSportsWithStandardAndroid(path)
    : await readReply(plus.android.invoke(bridgeClass, 'sportsGet', path), 65_000)
  if (reply.status === 401) throw new LearningSignInRequired()
  if (reply.status === 0) throw new SportsConnectionUnavailable()
  if (reply.status !== 200) throw new Error('学校暂时无法返回智慧体育数据，请稍后重试。')
  return reply.data
  // #endif
  throw new Error('请在 Android App 中查看申诉。')
}

export function sportsAppealAvailable() {
  // #ifdef APP-PLUS
  if (typeof plus !== 'undefined' && plus.os.name === 'Android' && standardLearningAvailable()) return true
  // #endif
  return sportsBridgeVersion() >= 2
}

export async function submitSportsAppeal(payload: SportsAppealPayload) {
  // #ifdef APP-PLUS
  if (!sportsAppealAvailable()) throw new Error('请更新 Android 安装包后提交申诉。')
  let reply: LearningReply
  try {
    reply = standardLearningAvailable()
      ? await postSportsAppealWithStandardAndroid(payload)
      : await readReply(plus.android.invoke(bridgeClass, 'sportsSubmit', JSON.stringify(payload)), 45_000)
  } catch {
    throw new SportsAppealStatusUnknown('暂未确认提交结果。请先回列表核对申诉状态。')
  }
  if (reply.status === 401) throw new LearningSignInRequired()
  if (reply.status === 200) return
  if (reply.message) throw new Error(reply.message)
  throw new SportsAppealStatusUnknown('暂未确认提交结果。请先回列表核对申诉状态。')
  // #endif
  throw new Error('请在 Android App 中提交申诉。')
}

export function sportsAppealPhotoAvailable() {
  // #ifdef APP-PLUS
  if (typeof plus !== 'undefined' && plus.os.name === 'Android' && standardLearningAvailable()) return true
  // #endif
  return sportsBridgeVersion() >= 3
}

export async function downloadSportsRecognitionPhoto(value: string): Promise<string> {
  // #ifdef APP-PLUS
  const path = sportsRecognitionPhotoPath(value)
  let reply: LearningReply
  try {
    reply = standardLearningAvailable()
      ? await downloadSportsRecognitionPhotoWithStandardAndroid(path)
      : await readReply(invoke(bridgeClass, 'sportsRecognitionPhoto', plus.android.runtimeMainActivity(), path), 45_000)
  } catch {
    throw new Error('无法读取学校的识别照片，请检查校园网或校园 VPN。')
  }
  if (reply.status === 401) throw new LearningSignInRequired()
  if (reply.status !== 200 || typeof reply.data !== 'string') throw new Error('学校暂未返回这张识别照片。')
  return reply.data
  // #endif
  throw new Error('请在 Android App 中生成识别记录照片。')
}

export function releaseSportsRecognitionPhoto(path: string) {
  // #ifdef APP-PLUS
  invoke(create('java.io.File', path), 'delete')
  // #endif
}

export async function downloadSportsSavedPhoto(name: string): Promise<string> {
  // #ifdef APP-PLUS
  const path = sportsSavedPhotoPath(name)
  const standard = standardLearningAvailable()
  if (!standard && sportsBridgeVersion() < 4) throw new Error('请更新 Android 安装包后预览已上传照片。')
  let reply: LearningReply
  try {
    reply = standard ? await downloadSportsSavedPhotoWithStandardAndroid(name)
      : await readReply(invoke(bridgeClass, 'sportsSavedPhoto', plus.android.runtimeMainActivity(), path), 45_000)
  } catch {
    throw new Error('无法下载已上传照片，请检查校园网或校园 VPN。')
  }
  if (reply.status === 401) throw new LearningSignInRequired()
  if (reply.status !== 200 || typeof reply.data !== 'string') throw new Error('学校暂未返回照片文件。')
  return reply.data
  // #endif
  throw new Error('请在 Android App 中预览已上传照片。')
}

export async function removeSportsAppealPhoto(name: string, term: string) {
  // #ifdef APP-PLUS
  const standard = standardLearningAvailable()
  if (!standard && sportsBridgeVersion() < 4) throw new Error('请更新 Android 安装包后移除照片。')
  const reply = standard ? await removeSportsAppealPhotoWithStandardAndroid(name, term)
    : await readReply(invoke(bridgeClass, 'sportsRemovePhoto', sportsSavedPhotoName(name), term), 30_000)
  if (reply.status === 401) throw new LearningSignInRequired()
  if (reply.status !== 200) throw new Error(reply.message || '暂未确认照片是否移除。')
  return
  // #endif
  throw new Error('请在 Android App 中移除照片。')
}

export async function uploadSportsAppealPhoto(id: string, term: string, photo: SportsAppealPhoto) {
  // #ifdef APP-PLUS
  if (!sportsAppealPhotoAvailable()) throw new Error('请更新 Android 安装包后上传申诉照片。')
  let reply: LearningReply
  try {
    reply = standardLearningAvailable()
      ? await uploadSportsAppealPhotoWithStandardAndroid(id, term, photo)
      : await readReply(invoke(bridgeClass, 'sportsUploadPhoto', JSON.stringify({
        ...photo, id, term, path: plus.io.convertLocalFileSystemURL(photo.path),
      })), 55_000)
  } catch {
    throw new Error('暂未确认照片是否上传。再次确认前会先核对学校已有的附件。')
  }
  if (reply.status === 401) throw new LearningSignInRequired()
  if (reply.status === 200) return
  throw new Error(reply.message || '暂未确认照片是否上传。再次确认前会先核对学校已有的附件。')
  // #endif
  throw new Error('请在 Android App 中上传申诉照片。')
}

export function homeworkAvailable() {
  // #ifdef APP-PLUS
  return typeof plus !== 'undefined' && plus.os.name === 'Android' && standardLearningAvailable()
  // #endif
  return false
}

export async function postHomeworkJson(path: string, data: object) {
  // #ifdef APP-PLUS
  if (homeworkAvailable()) {
    const reply = await postWithStandardAndroid(path, data)
    if (reply.status === 401) throw new LearningSignInRequired()
    return reply
  }
  // #endif
  throw new Error('此 Android 基座暂不支持提交作业。')
}

export async function uploadHomeworkFile(
  url: string, file: HomeworkFile, encoding: 'multipart' | 'raw', fields?: Record<string, string>,
) {
  // #ifdef APP-PLUS
  if (homeworkAvailable()) {
    const reply = await uploadWithStandardAndroid(url, file, encoding, fields)
    if (reply.status === 401) throw new LearningSignInRequired()
    return reply
  }
  // #endif
  throw new Error('此 Android 基座暂不支持上传附件。')
}
