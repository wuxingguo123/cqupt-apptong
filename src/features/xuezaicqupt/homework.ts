import { LearningSignInRequired, postHomeworkJson, requestLearningJson, uploadHomeworkFile } from './android'
import { learningId as id, learningRows as rows, learningText as text, type LearningTodo } from './api'
import type { HomeworkFile } from './standard-android'

type Data = Record<string, unknown>

export interface HomeworkDetail {
  id: string
  title: string
  description: string
  deadline: string
  historyPath: string
  unavailable: string
  submissions: HomeworkSubmission[]
}

interface HomeworkSubmission {
  id: string
  time: string
}

export class HomeworkSubmissionUnconfirmed extends Error {}

function object(value: unknown): Data {
  return value && typeof value === 'object' && !Array.isArray(value) ? value as Data : {}
}

function requiredId(value: unknown): string {
  const result = id(value)
  if (!/^[1-9]\d*$/.test(result)) throw new Error('学在重邮返回的作业信息缺少编号。')
  return result
}

export async function loadHomeworkHistory(path: string): Promise<HomeworkSubmission[]> {
  const response = await requestLearningJson(path)
  if (response.list === null) return []
  return rows(response.list)
    .filter(item => item.is_draft !== true && id(item.id))
    .map(item => ({ id: id(item.id), time: text(item.submitted_at) || text(item.created_at) }))
}

export async function loadHomework(todo: LearningTodo, userId: string): Promise<HomeworkDetail> {
  const activityId = requiredId(todo.activityId)
  const courseId = requiredId(todo.courseId)
  const detail = await requestLearningJson(`/api/activities/${activityId}`)
  if (detail.type !== 'homework' || id(detail.id) !== activityId || (id(detail.course_id) && id(detail.course_id) !== courseId)) {
    throw new Error('学校返回的作业与待办事项不匹配。')
  }
  const data = object(detail.data)
  const group = detail.submit_by_group === true || data.submit_by_group === true
  const groupId = id(detail.group_id)
  const historyPath = group && (!groupId || groupId === '0') ? '' : `/api/activities/${activityId}/${group ? 'groups' : 'students'}/${requiredId(group ? groupId : userId)}/submission_list`
  const submissions = historyPath ? await loadHomeworkHistory(historyPath) : []
  const limit = Number(data.submit_times)
  const used = detail.user_submit_count == null ? submissions.length : Number(detail.user_submit_count)
  let unavailable = ''
  if (!historyPath) unavailable = '请先在学校平台加入作业小组。'
  else if (todo.locked || detail.is_locked === true) unavailable = '学校平台暂时锁定了这项作业。'
  else if (detail.is_started === false) unavailable = '这项作业还未开放提交。'
  else if (detail.need_make_up !== true && detail.need_resubmit !== true) {
    if (detail.submission_closed === true || detail.is_closed === true) unavailable = '这项作业的提交已截止。'
    else if (data.non_submit_times !== true && limit > 0 && used >= limit) unavailable = '已用完这项作业的提交次数。'
  }
  return {
    id: activityId,
    title: text(detail.title) || todo.title,
    description: text(data.description) || text(detail.description),
    deadline: text(detail.end_time) || text(data.end_time) || todo.deadline,
    historyPath,
    unavailable,
    submissions,
  }
}

function answerHtml(answer: string) {
  return answer.trim()
    .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
    .replace(/\r\n?|\n/g, '<br>')
}

const uploadedFiles = new WeakMap<HomeworkFile, number>()

async function uploadAttachment(file: HomeworkFile) {
  const uploaded = uploadedFiles.get(file)
  if (uploaded) return uploaded
  const created = await postHomeworkJson('/api/uploads', {
    name: file.name,
    size: file.size,
    parent_type: null,
    parent_id: 0,
  })
  if (created.status < 200 || created.status >= 300) {
    throw new Error(created.message || `学校文件服务未能准备附件「${file.name}」。`)
  }
  const record = object(created.data)
  const uploadId = Number(requiredId(record.id))
  const location = text(record.upload_url) || text(record.url)
  if (!location || !Number.isSafeInteger(uploadId)) throw new Error('学校文件服务未返回附件上传地址。')
  if (record.is_cc_video === true) throw new Error('请通过学校的视频上传入口提交这一附件。')
  const signedObject = record.storage_type === 'S3' && record.transcoder === 'WRPC'
  let fields: Record<string, string> | undefined
  if (/^https?:\/\/[a-z0-9.-]+\.(?:qiniup\.com|qbox\.me|qiniu\.com)(?:\/|$)/i.test(location)) {
    const key = text(record.key)
    if (!key) throw new Error('学校文件服务未返回附件上传授权。')
    const permission = await requestLearningJson(`/api/uptoken?key=${encodeURIComponent(key)}`)
    const token = text(permission.uptoken)
    if (!token) throw new Error('学校文件服务未返回附件上传授权。')
    fields = { key, token }
  }
  const result = await uploadHomeworkFile(fields ? location.replace(/^http:/i, 'https:') : location,
    file, signedObject ? 'raw' : 'multipart', fields)
  if (result.status < 200 || result.status >= 300 || result.data?.error || result.data?.success === false) {
    throw new Error(`附件「${file.name}」上传失败，请重试。`)
  }
  if (signedObject) {
    const callback = await postHomeworkJson(`/api/uploads/${uploadId}/callback`, {})
    if (callback.status < 200 || callback.status >= 300) throw new Error('学校未确认附件上传。')
  }
  uploadedFiles.set(file, uploadId)
  return uploadId
}

export async function submitHomework(
  detail: HomeworkDetail, answer: string, files: HomeworkFile[], status: (message: string) => void,
) {
  if (detail.unavailable) throw new Error(detail.unavailable)
  if (!answer.trim() && !files.length) throw new Error('请填写作业内容或添加附件。')
  const uploads: number[] = []
  for (const file of files) {
    status(`正在上传 ${file.name}…`)
    uploads.push(await uploadAttachment(file))
  }

  status('正在提交作业…')
  const unconfirmed = () => new HomeworkSubmissionUnconfirmed('学校尚未确认提交结果，请先核对提交记录。')
  let reply: Awaited<ReturnType<typeof postHomeworkJson>>
  try {
    reply = await postHomeworkJson(`/api/course/activities/${detail.id}/submissions`, {
      comment: answerHtml(answer),
      uploads,
      is_draft: false,
      slides: [],
    })
  } catch (error) {
    if (error instanceof LearningSignInRequired) throw error
    throw unconfirmed()
  }
  if (reply.status === 201) return
  if (reply.status >= 400 && reply.status < 500) throw new Error(reply.message || '学校未接受本次提交，请核对作业要求后重试。')
  throw unconfirmed()
}
