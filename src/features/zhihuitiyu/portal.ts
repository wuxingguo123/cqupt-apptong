export const sportsOrigin = 'http://172.20.2.228'
export const sportsCallback = `${sportsOrigin}/portal/pages/casLogin/index`
export const sportsLoginUrl = `https://ids.cqupt.edu.cn/authserver/login?service=${encodeURIComponent(sportsCallback)}`
export const sportsTermsPath = '/api/fbp/yearTerm/listAll'
export const sportsAppealDictionaryPath = '/api/fbp/dictDetail/cache'
export const sportsAppealSubmitPath = '/api/sunlight/mobile/appeal'
export const sportsAppealUploadPath = '/api/utils/attach/save'
export const sportsAppealRemovePhotoPath = '/api/utils/attach/deleteByAttachName'
export const sportsRecognitionPhotoOrigin = 'http://172.24.0.22'
export const sportsAppealAttachmentService = '阳光体育锻炼申诉'
const appealsPath = /^\/api\/sunlight\/mobile\/appeal\/listAll\?appealStatus=[1-4](?:&yearTerm=[0-9]+(?:-[0-9]+)*)?$/
const runsPath = /^\/api\/sunlight\/mobile\/sportsResult\/list\?sportsType=1(?:&yearTerm=[0-9]+(?:-[0-9]+)*)?$/
const runDetailPath = /^\/api\/sunlight\/mobile\/sportsResult\/[A-Za-z0-9_-]{1,128}\?yearTerm=[0-9]+(?:-[0-9]+)*$/
const attachmentsPath = /^\/api\/utils\/attach\/listByServiceNo\/[A-Za-z0-9_-]{1,128}$/
const recognitionPath = /^\/api\/sunlight\/mobile\/cameraRecord\/listByNo\/[A-Za-z0-9_-]{1,128}$/
const resultNumber = /^[A-Za-z0-9_-]{1,128}$/

export class SportsConnectionUnavailable extends Error {
  constructor() {
    super('无法连接智慧体育，请检查校园网连接。')
  }
}

export const appealStatuses = [
  { code: '1', label: '申诉中' },
  { code: '2', label: '申诉成功' },
  { code: '3', label: '申诉失败' },
  { code: '4', label: '已撤回' },
] as const

export type AppealStatus = typeof appealStatuses[number]['code']

export interface SportsAppealPhoto {
  path: string
  name: string
  mimeType: string
}

export interface SportsAppealPayload {
  sportsResultRecordNo: string
  yearTerm: string
  sportsTypeBefore: '1'
  appealSportDuraBefore?: number
  appealSportRunMileBefore: number
  appealSportsType: '1' | '2'
  appealSportRunMile: number | null
  sportsStartTime: string
  sportsEndTime: string
  appealSportDura: ''
  appealType: string
  appealDesc: string
  isAttach: '0' | '1'
}

export function isSportsAttachmentsPath(path: string) {
  return attachmentsPath.test(path)
}

export function isSportsReadPath(path: string) {
  return path === sportsTermsPath || path === sportsAppealDictionaryPath
    || (path.length < 240 && (appealsPath.test(path) || runsPath.test(path) || runDetailPath.test(path)
      || isSportsAttachmentsPath(path) || recognitionPath.test(path)))
}

export function sportsTermId(value: unknown) {
  const id = typeof value === 'string' || typeof value === 'number' ? String(value) : ''
  return /^[0-9]+(?:-[0-9]+)*$/.test(id) && id.length <= 24 ? id : ''
}

export function sportsAppealsPath(status: AppealStatus, term: string) {
  if (!appealStatuses.some(item => item.code === status) || (term && !sportsTermId(term))) {
    throw new Error('申诉查询条件无效。')
  }
  return `/api/sunlight/mobile/appeal/listAll?appealStatus=${status}${term ? `&yearTerm=${term}` : ''}`
}

export function sportsRunsPath(term: string) {
  if (term && !sportsTermId(term)) throw new Error('运动记录查询学期无效。')
  return `/api/sunlight/mobile/sportsResult/list?sportsType=1${term ? `&yearTerm=${term}` : ''}`
}

export function sportsRunDetailPath(id: string, term: string) {
  if (!resultNumber.test(id) || !sportsTermId(term)) throw new Error('无法确认这条跑步记录的编号或学期。')
  return `/api/sunlight/mobile/sportsResult/${id}?yearTerm=${term}`
}

export function sportsRunAttachmentsPath(id: string) {
  if (!resultNumber.test(id)) throw new Error('无法确认这条跑步记录的编号。')
  return `/api/utils/attach/listByServiceNo/${id}`
}

export function sportsRunRecognitionPath(id: string) {
  if (!resultNumber.test(id)) throw new Error('无法确认这条跑步记录的编号。')
  return `/api/sunlight/mobile/cameraRecord/listByNo/${id}`
}

export function sportsRecognitionPhotoPath(value: string) {
  const path = value.startsWith(`${sportsRecognitionPhotoOrigin}/`)
    ? value.slice(sportsRecognitionPhotoOrigin.length + 1) : value.replace(/^\//, '')
  return encodeSportsPicturePath(path)
}

function encodeSportsPicturePath(path: string) {
  let parts: string[]
  try {
    parts = path.split('/').map(part => decodeURIComponent(part))
  } catch {
    throw new Error('学校返回的照片地址异常。')
  }
  if (path.length > 2048 || parts.some(part => !part || part === '.' || part === '..'
    || /[\\/?#:\u0000-\u001f\u007f]/.test(part))) throw new Error('学校返回的照片地址异常。')
  return '/' + parts.map(part => encodeURIComponent(part)).join('/')
}

export function sportsSavedPhotoName(value: string) {
  const prefix = `${sportsOrigin}/file/study/`
  const name = value.startsWith(prefix) ? value.slice(prefix.length) : value
  encodeSportsPicturePath(name.replace(/^\//, ''))
  return name
}

export function sportsSavedPhotoPath(value: string) {
  const name = sportsSavedPhotoName(value).replace(/^\//, '').replace(/^file\/study\//, '')
  return '/file/study' + encodeSportsPicturePath(name)
}
