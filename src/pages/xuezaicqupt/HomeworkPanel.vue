<template>
  <view class="homework">
    <button class="secondary back" :disabled="busy || picking" @click="$emit('close')">返回待办</button>
    <text class="title">{{ detail?.title || item.title }}</text>
    <text v-if="item.course" class="message">{{ item.course }}</text>
    <text v-if="detail?.deadline" class="message">截止 {{ displayTime(detail.deadline) }}</text>

    <text v-if="loading" class="message" role="status">正在读取作业…</text>
    <view v-else-if="!detail">
      <text class="message" role="status">{{ error }}</text>
      <button class="secondary" @click="refresh">重试</button>
    </view>
    <template v-else>
      <rich-text v-if="detail.description" class="description" :nodes="detail.description" :preview="false" />
      <text v-if="receipt" class="receipt" role="status">{{ receipt }}</text>
      <template v-else>
        <text v-if="detail.submissions.length" class="message">
          已有 {{ detail.submissions.length }} 次提交{{ detail.submissions[0].time ? ' · ' + displayTime(detail.submissions[0].time) : '' }}
        </text>
        <text v-if="detail.unavailable" class="message">{{ detail.unavailable }}</text>
        <template v-else>
          <textarea v-model="answer" class="answer" :maxlength="-1" :disabled="busy || uncertain"
            placeholder="填写作业内容" aria-label="作业内容" />
          <view v-for="(file, index) in files" :key="index" class="attachment">
            <text>{{ file.name }}</text>
            <button class="secondary" :disabled="busy || picking || uncertain" @click="removeFile(index)">移除</button>
          </view>
          <button class="secondary" :disabled="busy || picking || uncertain" @click="addFile">
            {{ picking ? '正在选择附件…' : '添加附件' }}
          </button>
          <button v-if="uncertain" class="primary" :disabled="busy" @click="verify">核对提交记录</button>
          <button v-else class="primary" :disabled="busy || picking || (!answer.trim() && !files.length)" @click="submit">
            {{ detail.submissions.length ? '再次提交作业' : '提交作业' }}
          </button>
        </template>
        <text v-if="progress" class="message" role="status">{{ progress }}</text>
        <text v-if="error" class="message error" role="status">{{ error }}</text>
      </template>
    </template>
  </view>
</template>

<script setup lang="ts">
import { onUnmounted, ref, shallowRef } from 'vue'
import { LearningSignInRequired } from '@/features/xuezaicqupt/android'
import type { LearningTodo } from '@/features/xuezaicqupt/api'
import { chooseHomeworkFile, releaseHomeworkFile } from '@/features/xuezaicqupt/homework-files'
import { HomeworkSubmissionUnconfirmed, loadHomework, loadHomeworkHistory, submitHomework, type HomeworkDetail } from '@/features/xuezaicqupt/homework'
import type { HomeworkFile } from '@/features/xuezaicqupt/standard-android'

const props = defineProps<{ item: LearningTodo; userId: string }>()
const emit = defineEmits<{ (event: 'close' | 'submitted' | 'session-expired'): void }>()
const detail = ref<HomeworkDetail>()
const files = shallowRef<HomeworkFile[]>([])
const answer = ref('')
const loading = ref(false)
const picking = ref(false)
const busy = ref(false)
const uncertain = ref(false)
const error = ref('')
const progress = ref('')
const receipt = ref('')
let disposed = false

function releaseFiles() {
  for (const file of files.value) releaseHomeworkFile(file)
  files.value = []
}

onUnmounted(() => {
  disposed = true
  if (!busy.value) releaseFiles()
})

function displayTime(value: string) {
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? value : date.toLocaleString('zh-CN', { hour12: false })
}

function showError(cause: unknown) {
  if (disposed) return
  if (cause instanceof LearningSignInRequired) emit('session-expired')
  else error.value = cause instanceof Error && cause.message ? cause.message : '操作失败，请重试。'
}

async function refresh() {
  loading.value = true
  error.value = ''
  try {
    const item = await loadHomework(props.item, props.userId)
    if (!disposed) detail.value = item
  } catch (cause) {
    showError(cause)
  } finally {
    loading.value = false
  }
}

async function addFile() {
  if (picking.value || busy.value) return
  picking.value = true
  error.value = ''
  try {
    const file = await chooseHomeworkFile()
    if (!file) return
    if (disposed) releaseHomeworkFile(file)
    else files.value = [...files.value, file]
  } catch (cause) {
    showError(cause)
  } finally {
    picking.value = false
  }
}

function removeFile(index: number) {
  releaseHomeworkFile(files.value[index])
  files.value = files.value.filter((_, position) => position !== index)
}

function complete(message: string) {
  receipt.value = message
  answer.value = ''
  releaseFiles()
  if (!disposed) emit('submitted')
}

async function submit() {
  if (busy.value || picking.value || uncertain.value || !detail.value || detail.value.unavailable) return
  busy.value = true
  error.value = ''
  try {
    const confirmed = await uni.showModal({
      title: '提交作业',
      content: `将内容提交给学校平台的「${detail.value.title}」${files.value.length ? `，含 ${files.value.length} 个附件` : ''}。`,
      confirmText: '提交',
    })
    if (!confirmed.confirm || disposed) return
    const latest = await loadHomework(props.item, props.userId)
    if (disposed) return
    detail.value = latest
    await submitHomework(latest, answer.value, files.value, message => { progress.value = message })
    complete('学校已确认提交成功。')
  } catch (cause) {
    if (cause instanceof HomeworkSubmissionUnconfirmed) uncertain.value = true
    showError(cause)
  } finally {
    busy.value = false
    progress.value = ''
    if (disposed) releaseFiles()
  }
}

async function verify() {
  if (busy.value || !detail.value) return
  busy.value = true
  error.value = ''
  try {
    const previous = new Set(detail.value.submissions.map(item => item.id))
    const history = await loadHomeworkHistory(detail.value.historyPath)
    const latest = history.find(item => !previous.has(item.id))
    if (latest) {
      complete(latest.time ? `学校已显示一条新提交记录 · ${displayTime(latest.time)}` : '学校已显示一条新提交记录。')
    } else {
      uncertain.value = false
      error.value = '学校暂未显示新提交。请核对后再决定是否重试。'
    }
  } catch (cause) {
    showError(cause)
  } finally {
    busy.value = false
    if (disposed) releaseFiles()
  }
}

void refresh()
</script>

<style scoped>
.homework { padding: 16px; border: 1px solid #dae7e2; border-radius: 16px; background: #fff; }
.title { display: block; margin: 14px 0 4px; font-size: 18px; font-weight: 700; }
.message, .receipt { display: block; margin: 6px 0; color: #51655e; font-size: 14px; line-height: 1.55; }
.receipt { color: #176647; font-weight: 700; }
.error { color: #a2372a; }
.description { display: block; margin: 12px 0; overflow-wrap: anywhere; }
.answer { box-sizing: border-box; width: 100%; min-height: 120px; margin-top: 12px; padding: 12px; border: 1px solid #dae7e2; border-radius: 9px; font-size: 15px; }
.primary, .secondary { margin: 10px 0 0; border: 0; border-radius: 9px; font-size: 15px; line-height: 42px; }
.primary { background: #007567; color: #fff; }
.secondary { background: #eef8f1; color: #176647; }
.back { margin-top: 0; }
.attachment { display: flex; align-items: center; justify-content: space-between; gap: 8px; padding-top: 8px; font-size: 14px; overflow-wrap: anywhere; }
.attachment .secondary { flex-shrink: 0; margin: 0; line-height: 34px; }
button::after { border: 0; }
</style>
