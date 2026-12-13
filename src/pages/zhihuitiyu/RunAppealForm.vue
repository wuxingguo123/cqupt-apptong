<template>
  <view class="card">
    <view class="heading">
      <text class="title">跑步申诉</text>
      <button class="secondary compact" :disabled="submitting || preparingPhoto || managingAttachments" @click="emit('close')">返回列表</button>
    </view>
    <text v-if="loading" class="message" role="status">正在读取学校的申诉表单…</text>
    <template v-else-if="form">
      <text class="message">{{ [form.date, form.place, `${form.originalKm} km`].filter(Boolean).join(' · ') }}</text>

      <text class="label">申诉分类</text>
      <picker :range="form.categories" range-key="label" :value="Math.max(categoryIndex, 0)"
        :disabled="submitting" @change="categoryIndex = Number($event.detail.value)">
        <view class="field picker-field">{{ form.categories[categoryIndex]?.label ?? '选择申诉分类' }} ›</view>
      </picker>

      <text class="label">申诉后的运动类型</text>
      <picker :range="sports" range-key="label" :value="sportIndex" :disabled="submitting"
        @change="sportIndex = Number($event.detail.value)">
        <view class="field picker-field">{{ sports[sportIndex]?.label }} ›</view>
      </picker>

      <view class="time-fields">
        <view>
          <text class="label">开始时间</text>
          <picker mode="time" :value="start" :disabled="submitting" @change="start = String($event.detail.value)">
            <view class="field picker-field">{{ start || '选择时间' }} ›</view>
          </picker>
        </view>
        <view>
          <text class="label">结束时间</text>
          <picker mode="time" :value="end" :disabled="submitting" @change="end = String($event.detail.value)">
            <view class="field picker-field">{{ end || '选择时间' }} ›</view>
          </picker>
        </view>
      </view>

      <template v-if="sportIndex === 0">
        <text class="label">跑步里程（公里）</text>
        <input v-model="distanceKm" class="field" type="digit" aria-label="跑步里程（公里）" :disabled="submitting" />
      </template>
      <view class="heading description-heading">
        <text class="label">申诉说明</text>
        <button class="secondary compact" :disabled="submitting || !!description.trim()"
          @click="fillDescription">填入记录信息</button>
      </view>
      <textarea v-model="description" class="field description" placeholder="填写需要学校核实的情况"
        aria-label="申诉说明" :maxlength="-1" :disabled="submitting" />
      <view class="heading description-heading">
        <text class="label">照片附件</text>
        <button class="secondary compact" :disabled="submitting || preparingPhoto || managingAttachments"
          @click="refreshPhotos">刷新附件</button>
      </view>
      <text v-if="!form.attachments.length" class="message">当前还未上传照片。</text>
      <view v-for="item in form.attachments" :key="`${item.name}-${item.index}`" class="photo-preview">
        <view class="heading">
          <text class="message">已上传照片{{ item.createdAt ? ` · ${item.createdAt}` : '' }}</text>
          <button v-if="item.name" class="secondary compact" :disabled="submitting || preparingPhoto || managingAttachments"
            @click="removeSavedPhoto(item.name)">移除</button>
        </view>
        <image v-if="savedPreviews.get(item.name)?.path" class="attachment saved-preview"
          :src="savedPreviews.get(item.name)?.path" mode="aspectFit" aria-label="预览已上传照片"
          @click="previewSavedPhoto(item.name)" />
        <text v-else-if="!item.name" class="message">学校返回的附件缺少文件地址。</text>
        <button v-else class="secondary compact" :disabled="savedPreviews.get(item.name)?.loading"
          @click="loadSavedPreview(item.name)">{{ savedPreviews.get(item.name)?.loading ? '正在读取照片…' : '查看已上传照片' }}</button>
        <text v-if="savedPreviews.get(item.name)?.error" class="message error" role="status">{{ savedPreviews.get(item.name)?.error }}</text>
      </view>
      <view class="photo-actions">
        <button class="secondary compact" :disabled="submitting || preparingPhoto || managingAttachments" @click="generateRecognitionPhoto">
          {{ preparingPhoto ? '正在准备照片…' : '生成识别记录照片' }}
        </button>
        <button class="secondary compact" :disabled="submitting || preparingPhoto || managingAttachments" @click="choosePhoto">从相册选择</button>
        <button class="secondary compact" :disabled="!photo || !!form.attachments.length || submitting || preparingPhoto || managingAttachments"
          @click="uploadPhoto">上传照片</button>
      </view>
      <view v-if="photo" class="photo-preview">
        <image class="attachment" :src="photo.path" mode="aspectFit" aria-label="预览申诉照片" @click="previewPhoto" />
        <text class="message">{{ recognitionCount ? `待上传识别记录照片 · ${recognitionCount} 条` : '待上传照片' }}</text>
        <button class="secondary compact" :disabled="submitting || preparingPhoto || managingAttachments"
          @click="clearPhoto">取消选择</button>
      </view>
      <text v-if="photo && form.attachments.length" class="message">先移除旧照片，即可上传所选照片。</text>
      <canvas v-if="canvasSize" :canvas-id="recognitionCanvasId" class="evidence-canvas"
        :style="{ width: `${canvasSize.width}px`, height: `${canvasSize.height}px` }" />
      <button class="primary" :disabled="submitting || preparingPhoto || managingAttachments || needsVerification" @click="submit">
        {{ submitting ? '正在提交…' : '提交申诉' }}
      </button>
    </template>
    <text v-if="error" class="message error" role="status">{{ error }}</text>
    <button v-if="needsLogin && hasSavedCredential('school')" class="secondary" :disabled="reconnecting" @click="reconnect">
      {{ reconnecting ? '正在重新登录…' : '使用已保存的校园账号重新登录' }}
    </button>
    <button v-if="needsLogin" class="secondary" :disabled="reconnecting" @click="emit('login')">在个人页设置校园账号</button>
    <button v-if="!loading && !form && error" class="secondary" @click="load">重新读取表单</button>
  </view>
</template>

<script setup lang="ts">
import { getCurrentInstance, nextTick, onMounted, onUnmounted, reactive, ref } from 'vue'
import {
  downloadSportsRecognitionPhoto, downloadSportsSavedPhoto, LearningSignInRequired, releaseSportsRecognitionPhoto, sportsAppealPhotoAvailable,
  SportsAppealStatusUnknown,
} from '@/features/xuezaicqupt/android'
import {
  loadRunAppeal, loadRunRecognition, refreshRunAppealPhotos, removeRunAppealPhoto, sendRunAppeal, uploadRunAppealPhoto,
  type RunAppealDraft,
} from '@/features/zhihuitiyu/appeals'
import { hasSavedCredential } from '@/features/credentials'
import { useSchoolSession } from '@/features/xuezaicqupt/school-session'
import type { SportsAppealPhoto } from '@/features/zhihuitiyu/portal'
import {
  drawRecognitionPhoto, recognitionCanvasId, recognitionPhotoLayout, type RecognitionPhotoRow,
} from '@/features/zhihuitiyu/recognition-photo'

const props = defineProps<{ recordId: string; term: string }>()
const emit = defineEmits<{ (event: 'close' | 'login' | 'submitted'): void }>()
const sports = [{ code: '1', label: '跑步' }, { code: '2', label: '其他' }] as const
const form = ref<Awaited<ReturnType<typeof loadRunAppeal>>>()
const loading = ref(true)
const submitting = ref(false)
const needsLogin = ref(false)
const reconnecting = ref(false)
const needsVerification = ref(false)
const error = ref('')
const categoryIndex = ref(-1)
const sportIndex = ref(0)
const start = ref('')
const end = ref('')
const distanceKm = ref('')
const description = ref('')
const photo = ref<SportsAppealPhoto>()
const recognitionCount = ref(0)
const preparingPhoto = ref(false)
const managingAttachments = ref(false)
const savedPreviews = reactive(new Map<string, { local?: string; path?: string; loading: boolean; error?: string }>())
const canvasSize = ref<{ width: number; height: number }>()
const component = getCurrentInstance()?.proxy
let disposed = false

function report(cause: unknown) {
  needsLogin.value = cause instanceof LearningSignInRequired
  needsVerification.value = cause instanceof SportsAppealStatusUnknown
  error.value = needsLogin.value ? '校园登录已失效，请重新登录。'
    : cause instanceof Error ? cause.message : '暂时无法办理申诉，请重试。'
}

async function load() {
  loading.value = true
  needsLogin.value = false
  error.value = ''
  try {
    const loaded = await loadRunAppeal(props.recordId, props.term)
    if (disposed) return
    form.value = loaded
    categoryIndex.value = loaded.categories.length === 1 ? 0 : -1
    start.value = loaded.start
    end.value = loaded.end
    distanceKm.value = loaded.originalKm
    syncSavedPreviews()
  } catch (cause) {
    if (!disposed) report(cause)
  } finally {
    if (!disposed) loading.value = false
  }
}

onMounted(load)
onUnmounted(() => {
  disposed = true
  for (const preview of savedPreviews.values()) {
    if (preview.local) releaseSportsRecognitionPhoto(preview.local)
  }
})

async function reconnect() {
  if (reconnecting.value) return
  reconnecting.value = true
  try {
    await useSchoolSession(true)
    if (disposed) return
    needsLogin.value = false
    error.value = ''
    if (!form.value) await load()
  } catch (cause) {
    if (!disposed) {
      report(cause)
      needsLogin.value = true
    }
  } finally {
    reconnecting.value = false
  }
}

function fillDescription() {
  if (!form.value || description.value.trim()) return
  const { date, place, originalKm } = form.value
  const record = [date, place, `原记录 ${originalKm} 公里`].filter(Boolean).join('，')
  description.value = `申请复核本次跑步记录（${record}）。`
}

function localImage(path: string) {
  return new Promise<UniApp.GetImageInfoSuccessData>((resolve, reject) => {
    uni.getImageInfo({ src: path, success: resolve, fail: () => reject(new Error('无法读取这张照片。')) })
  })
}

function photoActionAvailable() {
  if (submitting.value || preparingPhoto.value || managingAttachments.value) return false
  if (sportsAppealPhotoAvailable()) return true
  error.value = '请更新 Android 安装包后添加申诉照片。'
  return false
}

async function loadSavedPreview(name: string) {
  if (!name || savedPreviews.get(name)?.loading || savedPreviews.get(name)?.local) return
  savedPreviews.set(name, { loading: true })
  let path: string | undefined
  try {
    path = await downloadSportsSavedPhoto(name)
    const image = await localImage(`file://${path}`)
    if (!disposed && form.value?.attachments.some(item => item.name === name)) {
      savedPreviews.set(name, { local: path, path: image.path || `file://${path}`, loading: false })
      path = undefined
    }
  } catch (cause) {
    if (!disposed && form.value?.attachments.some(item => item.name === name)) {
      if (cause instanceof LearningSignInRequired) needsLogin.value = true
      savedPreviews.set(name, {
        loading: false, error: cause instanceof LearningSignInRequired ? '校园登录已失效，请重新登录。'
          : cause instanceof Error ? cause.message : '照片预览暂不可用。',
      })
    }
  } finally {
    if (path) releaseSportsRecognitionPhoto(path)
  }
}

function syncSavedPreviews() {
  const active = new Set(form.value?.attachments.map(item => item.name) ?? [])
  for (const [name, preview] of savedPreviews) {
    if (active.has(name)) continue
    if (preview.local) releaseSportsRecognitionPhoto(preview.local)
    savedPreviews.delete(name)
  }
  for (const name of active) if (!savedPreviews.has(name)) void loadSavedPreview(name)
}

function previewSavedPhoto(name: string) {
  const path = savedPreviews.get(name)?.path
  if (path) uni.previewImage({ urls: [path] })
}

async function refreshPhotos() {
  const current = form.value
  if (!current || submitting.value || preparingPhoto.value || managingAttachments.value) return
  managingAttachments.value = true
  error.value = ''
  needsLogin.value = false
  try {
    await refreshRunAppealPhotos(current)
    if (disposed) return
    for (const [name, preview] of savedPreviews) if (preview.error) savedPreviews.delete(name)
    syncSavedPreviews()
  } catch (cause) {
    if (!disposed) report(cause)
  } finally {
    if (!disposed) managingAttachments.value = false
  }
}

async function uploadPhoto() {
  const current = form.value
  const selected = photo.value
  if (!current || !selected || current.attachments.length || !photoActionAvailable()) return
  managingAttachments.value = true
  needsLogin.value = false
  error.value = ''
  try {
    await uploadRunAppealPhoto(current, selected)
    if (disposed) return
    clearPhoto()
    uni.showToast({ title: '照片已上传', icon: 'success' })
  } catch (cause) {
    if (!disposed) report(cause)
  } finally {
    if (!disposed) {
      managingAttachments.value = false
      syncSavedPreviews()
    }
  }
}

async function removeSavedPhoto(name: string) {
  const current = form.value
  if (!current || !photoActionAvailable()) return
  managingAttachments.value = true
  needsLogin.value = false
  error.value = ''
  try {
    const confirmed = await new Promise<boolean>(resolve => {
      uni.showModal({
        title: '移除已上传照片', content: '确认从这次跑步的学校附件中移除这张照片？', confirmText: '确认移除',
        success: result => resolve(result.confirm), fail: () => resolve(false),
      })
    })
    if (!confirmed || disposed) return
    await removeRunAppealPhoto(current, name)
    if (!disposed) uni.showToast({ title: '照片已移除', icon: 'success' })
  } catch (cause) {
    if (!disposed) report(cause)
  } finally {
    if (!disposed) {
      managingAttachments.value = false
      syncSavedPreviews()
    }
  }
}

async function generateRecognitionPhoto() {
  const run = form.value
  if (!run || !photoActionAvailable()) return
  preparingPhoto.value = true
  error.value = ''
  needsLogin.value = false
  const downloaded: string[] = []
  try {
    const records = await loadRunRecognition(run)
    if (!records.length) throw new Error('学校暂无这次跑步的识别记录，可以从相册选择一张照片。')
    const rows: RecognitionPhotoRow[] = []
    for (const record of records) {
      if (disposed) return
      if (!record.image) {
        rows.push(record)
        continue
      }
      try {
        const path = await downloadSportsRecognitionPhoto(record.image)
        downloaded.push(path)
        const image = await localImage(`file://${path}`)
        rows.push({ ...record, photo: { path: image.path || `file://${path}`, width: image.width, height: image.height } })
      } catch (cause) {
        if (cause instanceof LearningSignInRequired) throw cause
        rows.push(record)
      }
    }
    if (disposed) return
    canvasSize.value = recognitionPhotoLayout(rows)
    await nextTick()
    if (disposed) return
    const path = await drawRecognitionPhoto(rows, run, component)
    if (disposed) return
    photo.value = { path, name: 'appeal-recognition.jpg', mimeType: 'image/jpeg' }
    recognitionCount.value = rows.length
  } catch (cause) {
    if (!disposed) report(cause)
  } finally {
    for (const path of downloaded) releaseSportsRecognitionPhoto(path)
    if (!disposed) {
      canvasSize.value = undefined
      preparingPhoto.value = false
    }
  }
}

async function choosePhoto() {
  if (!photoActionAvailable()) return
  preparingPhoto.value = true
  error.value = ''
  try {
    const path = await new Promise<string | undefined>(resolve => {
      uni.chooseImage({
        count: 1, sourceType: ['album'], sizeType: ['compressed'],
        success: result => resolve(result.tempFilePaths[0]), fail: () => resolve(undefined),
      })
    })
    if (!path || disposed) return
    const selected = await localImage(path)
    const type = (selected.type || /\.([a-z]+)$/i.exec(path)?.[1] || '').toLowerCase().replace(/^jpg$/, 'jpeg')
    if (!/^(jpeg|png|webp|gif|heic|heif)$/.test(type)) throw new Error('无法识别所选照片的格式。')
    if (!disposed) {
      photo.value = { path, name: `appeal-photo.${type === 'jpeg' ? 'jpg' : type}`, mimeType: `image/${type}` }
      recognitionCount.value = 0
    }
  } catch (cause) {
    if (!disposed) report(cause)
  } finally {
    if (!disposed) preparingPhoto.value = false
  }
}

function clearPhoto() {
  photo.value = undefined
  recognitionCount.value = 0
}

function previewPhoto() {
  if (photo.value) uni.previewImage({ urls: [photo.value.path] })
}

async function submit() {
  const current = form.value
  if (!current || submitting.value || preparingPhoto.value || managingAttachments.value || needsVerification.value) return
  if (photo.value && current.attachments.length) {
    error.value = '已上传一张照片。可以取消当前选择，或移除旧照片后上传新照片。'
    return
  }
  const category = current.categories[categoryIndex.value]
  if (!category) {
    error.value = '请选择申诉分类。'
    return
  }
  const draft: RunAppealDraft = {
    category: category.code, sport: sports[sportIndex.value].code, start: start.value, end: end.value,
    distanceKm: distanceKm.value, description: description.value,
  }
  const attachment = photo.value
  submitting.value = true
  needsLogin.value = false
  error.value = ''
  try {
    const confirmed = await new Promise<boolean>(resolve => {
      uni.showModal({
        title: '确认提交申诉',
        content: `将向学校提交「${category.label}」申诉${attachment || current.attachments.length ? '及照片附件' : ''}。`,
        confirmText: '确认提交',
        success: result => resolve(result.confirm), fail: () => resolve(false),
      })
    })
    if (!confirmed || disposed) return
    await sendRunAppeal(current, draft, attachment)
    if (disposed) return
    uni.showToast({ title: '申诉已提交', icon: 'success' })
    emit('submitted')
  } catch (cause) {
    if (!disposed) report(cause)
  } finally {
    if (!disposed) {
      submitting.value = false
      syncSavedPreviews()
    }
  }
}
</script>

<style scoped>
.card { padding: 16px; border: 1px solid #dae7e2; border-radius: 16px; background: #fff; }
.heading { display: flex; align-items: center; justify-content: space-between; gap: 10px; }
.title { font-size: 19px; font-weight: 700; }
.message, .label { display: block; font-size: 14px; line-height: 1.55; }
.message { margin-top: 10px; color: #51655e; }
.error { color: #9e3838; }
.label { margin-top: 14px; font-weight: 600; }
.field {
  box-sizing: border-box;
  width: 100%;
  min-height: 40px;
  padding: 8px 12px;
  margin-top: 6px;
  border: 1px solid #cfded5;
  border-radius: 9px;
  background: #f8fbf9;
  color: #182b23;
  font-size: 15px;
}
.picker-field { display: flex; align-items: center; }
.time-fields { display: grid; gap: 10px; grid-template-columns: 1fr 1fr; }
.description-heading { margin-top: 14px; }
.description-heading .label { margin: 0; }
.description { min-height: 90px; }
.primary, .secondary {
  margin: 12px 0 0;
  border-radius: 9px;
  background: #eef8f1;
  color: #176647;
  font-size: 14px;
  line-height: 40px;
}
.primary { background: #007567; color: #fff; }
.compact { margin: 0; padding: 0 10px; line-height: 32px; }
.photo-actions { display: flex; flex-wrap: wrap; gap: 8px; margin-top: 8px; }
.photo-preview { margin-top: 10px; }
.attachment { display: block; width: 100%; height: 180px; border-radius: 9px; background: #eef8f1; }
.saved-preview { margin-top: 8px; }
.photo-preview .compact { margin-top: 8px; }
.evidence-canvas { position: fixed; left: -10000px; top: 0; pointer-events: none; }
button::after { border: 0; }
</style>
