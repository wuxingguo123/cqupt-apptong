import { removeSportsAppealPhoto, requestSportsData, submitSportsAppeal, uploadSportsAppealPhoto } from '../xuezaicqupt/android'
import {
  appealStatuses, sportsAppealDictionaryPath, sportsAppealsPath, sportsRunAttachmentsPath, sportsRunDetailPath,
  sportsRunRecognitionPath, sportsRunsPath, sportsTermId, sportsTermsPath, type AppealStatus,
  type SportsAppealPayload, type SportsAppealPhoto,
} from './portal'

function records(value: unknown) {
  if (!Array.isArray(value) || value.some(row => !row || typeof row !== 'object' || Array.isArray(row))) {
    throw new Error('智慧体育返回的数据格式异常。')
  }
  return value as Record<string, unknown>[]
}

function text(value: unknown) {
  return typeof value === 'string' || (typeof value === 'number' && Number.isFinite(value)) ? String(value).trim() : ''
}

function sportDateTime(value: unknown) {
  const date = text(value)
  let milliseconds: number
  if (/^\d{10}(?:\d{3})?$/.test(date)) {
    milliseconds = Number(date) * (date.length === 10 ? 1000 : 1)
  } else if (/^\d{4}-\d{2}-\d{2}[T ]\d{2}:\d{2}.*(?:Z|[+-]\d{2}:?\d{2})$/.test(date)) {
    milliseconds = Date.parse(date.replace(' ', 'T'))
  } else {
    return /^\d{4}-\d{2}-\d{2}/.test(date) ? date.slice(0, 16) : ''
  }
  if (!Number.isFinite(milliseconds)) return ''
  return new Date(milliseconds + 8 * 60 * 60 * 1000).toISOString().slice(0, 16)
}

function sportDate(value: unknown) {
  return sportDateTime(value).slice(0, 10)
}

function numeric(value: unknown) {
  const raw = text(value)
  const number = raw ? Number(raw) : Number.NaN
  return Number.isFinite(number) ? number : undefined
}

function isAppealableRun(row: Record<string, unknown>) {
  return text(row.sportsType) === '1' && text(row.isAppeal) === '0' && !row.reckonType
    && text(row.isValid) !== '1' && row.isValid !== true
}

export async function loadSportsTerms() {
  const terms = records(await requestSportsData(sportsTermsPath)).flatMap(row => {
    const id = sportsTermId(row.yearTerm)
    return id ? [{ id, label: text(row.yearTermName) || id, current: text(row.isCurrent) === '1' }] : []
  })
  return terms.sort((a, b) => b.id.localeCompare(a.id, undefined, { numeric: true }))
}

export async function loadSportsAppeals(status: AppealStatus, term: string) {
  const items = records(await requestSportsData(sportsAppealsPath(status, term)))
  return items.map((row, index) => ({
    key: text(row.appealNo) || `${text(row.sportsResultRecordNo)}-${index}`,
    status: appealStatuses.find(item => item.code === text(row.appealStatus))?.label ?? '状态待确认',
    createdAt: text(row.createTime),
    sportDate: sportDate(row.appealSportsStartTime),
    description: text(row.appealDesc),
    review: text(row.processDesc),
  }))
}

export async function loadAppealableRuns(term: string) {
  const items = records(await requestSportsData(sportsRunsPath(term)))
  return items.flatMap(row => {
    const key = text(row.sportsResultNo)
    const metres = numeric(row.distance)
    if (!key || !isAppealableRun(row) || metres === undefined || metres < 1500) return []

    return [{
      key,
      distanceKm: (metres / 1000).toFixed(2),
      date: sportDate(row.sportsStartTime),
      place: text(row.placeName),
    }]
  })
}

export interface RunAppealDraft {
  category: string
  sport: '1' | '2'
  start: string
  end: string
  distanceKm: string
  description: string
}

async function readAppealableRun(id: string, term: string) {
  const result = await requestSportsData(sportsRunDetailPath(id, term))
  if (!result || typeof result !== 'object' || Array.isArray(result)) throw new Error('学校未返回跑步记录。')
  const row = result as Record<string, unknown>
  const metres = numeric(row.distance)
  if ((text(row.sportsResultNo) && text(row.sportsResultNo) !== id) || !isAppealableRun(row)
    || metres === undefined || metres < 1500) throw new Error('这条跑步记录的申诉条件已变化，请刷新列表。')
  return { row, metres }
}

export async function loadRunAppeal(id: string, term: string) {
  const { row, metres } = await readAppealableRun(id, term)
  const dictionary = records(await requestSportsData(sportsAppealDictionaryPath))
  const categories = records(dictionary.find(item => item.dictKey === 'appeal_type')?.children ?? []).flatMap(item => {
    const code = text(item.value)
    const label = text(item.label)
    return code && label ? [{ code, label }] : []
  })
  if (!categories.length) throw new Error('学校暂未提供申诉分类，请稍后重试。')
  const recognitionLabels = Object.fromEntries(['camera_function_type', 'is_class'].map(key => [key,
    Object.fromEntries(records(dictionary.find(item => item.dictKey === key)?.children ?? [])
      .map(item => [text(item.value), text(item.label)])),
  ]))
  const attachments = await listRunAppealPhotos(id)
  const originalKm = String(metres / 1000)
  return {
    id, term, categories, originalKm, originalMetres: metres, recognitionLabels, attachments,
    date: sportDate(row.sportsStartTime),
    place: text(row.placeName),
    start: sportDateTime(row.sportsStartTime).slice(11),
    end: sportDateTime(row.sportsEndTime).slice(11),
  }
}

type RunAppealForm = Awaited<ReturnType<typeof loadRunAppeal>>

async function listRunAppealPhotos(id: string) {
  const rows = records(await requestSportsData(sportsRunAttachmentsPath(id)) ?? [])
  return rows.map((row, index) => ({ name: text(row.attachName), createdAt: text(row.createTime), index }))
}

export async function refreshRunAppealPhotos(form: RunAppealForm) {
  form.attachments = await listRunAppealPhotos(form.id)
}

async function saveRunAppealPhoto(form: RunAppealForm, photo: SportsAppealPhoto) {
  if (form.attachments.length) throw new Error('这条记录已有上传照片。更换前请先移除旧照片。')
  try {
    await uploadSportsAppealPhoto(form.id, form.term, photo)
  } catch (cause) {
    await refreshRunAppealPhotos(form)
    if (!form.attachments.length) throw cause
    return
  }
  await refreshRunAppealPhotos(form)
  if (!form.attachments.length) throw new Error('学校暂未显示刚上传的照片，请刷新附件核对。')
}

export async function uploadRunAppealPhoto(form: RunAppealForm, photo: SportsAppealPhoto) {
  await readAppealableRun(form.id, form.term)
  await refreshRunAppealPhotos(form)
  await saveRunAppealPhoto(form, photo)
}

export async function removeRunAppealPhoto(form: RunAppealForm, name: string) {
  await readAppealableRun(form.id, form.term)
  await refreshRunAppealPhotos(form)
  if (!name || !form.attachments.some(item => item.name === name)) throw new Error('这张照片已从学校附件列表中移除。')
  try {
    await removeSportsAppealPhoto(name, form.term)
  } catch (cause) {
    await refreshRunAppealPhotos(form)
    if (form.attachments.some(item => item.name === name)) throw cause
    return
  }
  await refreshRunAppealPhotos(form)
  if (form.attachments.some(item => item.name === name)) throw new Error('学校仍显示这张照片，请稍后刷新核对。')
}

export async function loadRunRecognition(form: RunAppealForm) {
  const response = await requestSportsData(sportsRunRecognitionPath(form.id))
  const groups = Array.isArray(response) ? response : response == null ? [] : [response]
  return records(groups.flat()).map(row => ({
    time: text(row.recordTime),
    place: text(row.placeName),
    channel: text(row.cameraChannelName),
    labels: [form.recognitionLabels.camera_function_type[text(row.cameraFunctionType)],
      form.recognitionLabels.is_class[text(row.isClass)], text(row.isRepeat) === '1' ? '重复识别' : ''].filter(Boolean),
    image: text(row.imgUrl),
  }))
}

export async function sendRunAppeal(form: RunAppealForm, draft: RunAppealDraft, photo?: SportsAppealPhoto) {
  if (!form.categories.some(category => category.code === draft.category)) throw new Error('请选择学校提供的申诉分类。')
  const time = /^(?:[01][0-9]|2[0-3]):[0-5][0-9]$/
  if (!time.test(draft.start) || !time.test(draft.end)) throw new Error('请填写运动开始和结束时间。')
  const distance = draft.distanceKm.trim()
  const kilometres = /^(?:[0-9]+(?:\.[0-9]+)?|\.[0-9]+)$/.test(distance) ? Number(distance) : Number.NaN
  const metres = kilometres * 1000
  if (draft.sport === '1' && (!Number.isFinite(metres) || metres <= 0)) throw new Error('请输入大于 0 的跑步里程。')

  const original = await readAppealableRun(form.id, form.term)
  if (original.metres !== form.originalMetres) throw new Error('原记录里程已更新，请返回列表重新打开申诉。')
  await refreshRunAppealPhotos(form)
  if (photo) await saveRunAppealPhoto(form, photo)
  const payload: SportsAppealPayload = {
    sportsResultRecordNo: form.id, yearTerm: form.term, appealType: draft.category,
    appealDesc: draft.description.trim(), isAttach: form.attachments.length ? '1' : '0',
    sportsTypeBefore: '1', appealSportDuraBefore: numeric(original.row.duration),
    appealSportRunMileBefore: original.metres, appealSportsType: draft.sport, appealSportDura: '',
    appealSportRunMile: draft.sport === '2' ? null : distance === form.originalKm ? form.originalMetres : metres,
    sportsStartTime: draft.start, sportsEndTime: draft.end,
  }
  await submitSportsAppeal(payload)
}
