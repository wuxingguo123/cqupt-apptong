<template>
  <view class="homework-overview" :class="{ 'assignment-open': detailOpen }">
    <view v-if="!detailOpen" class="filters" aria-label="作业分栏">
      <button v-for="tab in tabs" :key="tab.id" class="filter-tab"
        :class="{ selected: filter === tab.id }" :aria-pressed="filter === tab.id"
        @click="filter = tab.id">{{ tab.label }}</button>
    </view>

    <RainHomeworkPanel v-show="(filter === 'rain' || filter === 'all') && !detailOpen" ref="rainPanel" domain="changjiang.yuketang.cn"
      :visible="visible" :summary-only="filter === 'all'" />
    <LearningPanel v-show="filter === 'learning' || filter === 'all'" ref="learningPanel" homework-only
      :visible="visible" :summary-only="filter === 'all'" />
    <ChaoxingPanel v-show="showChaoxing" ref="chaoxingPanel" mode="homework"
      :visible="visible && showChaoxing" :summary-only="filter === 'all'" />

    <view v-if="filter === 'all' && !detailOpen && homework.length" class="task-list">
      <text class="scope">当前学期 · 按截止时间排序</text>
      <view v-for="entry in homework" :key="entry.key" class="task">
        <view class="task-info">
          <text class="task-title">{{ entry.item.title }}</text>
          <text class="meta">{{ sourceNames[entry.source] }}{{ entry.item.course ? ` · ${entry.item.course}` : '' }}{{ entry.source === 'chaoxing' ? ` · ${entry.item.status}` : '' }}</text>
          <text class="deadline">{{ entry.due === undefined ? '暂无截止时间' : `截止 ${entry.source === 'chaoxing' && entry.item.estimated ? '约 ' : ''}${displaySchoolTime(entry.due)}` }}</text>
        </view>
        <button v-if="entry.source === 'learning' ? learningPanel?.canOpenHomework(entry.item) : entry.item.url"
          class="open-task" @click="openHomework(entry)">打开 ›</button>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { onHide, onShow } from '@dcloudio/uni-app'
import type { ChaoxingHomework } from '@/features/chaoxing/homework'
import { chinaTimeOffset, displaySchoolTime } from '@/features/school-calendar'
import type { LearningTodo } from '@/features/xuezaicqupt/api'
import type { RainHomework } from '@/features/yuketang/homework'
import LearningPanel from '../xuezaicqupt/LearningPanel.vue'
import RainHomeworkPanel from '../yuketang/RainHomeworkPanel.vue'
import ChaoxingPanel from '../chaoxing/ChaoxingPanel.vue'

const sourceNames = { rain: '长江雨课堂', learning: '学在重邮', chaoxing: '学习通' }
const tabs = [
  { id: 'all', label: '全部作业' },
  { id: 'rain', label: sourceNames.rain },
  { id: 'learning', label: sourceNames.learning },
  { id: 'chaoxing', label: sourceNames.chaoxing },
] as const

type HomeworkEntry = { key: string; due?: number } & (
  | { source: 'rain'; item: RainHomework }
  | { source: 'learning'; item: LearningTodo }
  | { source: 'chaoxing'; item: ChaoxingHomework }
)

const filter = ref<typeof tabs[number]['id']>('all')
const visible = ref(false)
const rainPanel = ref<InstanceType<typeof RainHomeworkPanel>>()
const learningPanel = ref<InstanceType<typeof LearningPanel>>()
const chaoxingPanel = ref<InstanceType<typeof ChaoxingPanel>>()
const detailOpen = computed(() => learningPanel.value?.homeworkOpen === true)
const showChaoxing = computed(() => (filter.value === 'all' || filter.value === 'chaoxing') && !detailOpen.value)

const homework = computed(() => {
  const entries: HomeworkEntry[] = [
    ...(rainPanel.value?.homeworkItems ?? []).map(item => ({
      key: `rain:${item.key}`, source: 'rain' as const, item, due: deadline(item.deadline),
    })),
    ...(learningPanel.value?.homeworkItems ?? []).map(item => ({
      key: `learning:${item.key}`, source: 'learning' as const, item, due: deadline(item.deadline),
    })),
    ...(chaoxingPanel.value?.homeworkItems ?? []).map(item => ({
      key: `chaoxing:${item.key}`, source: 'chaoxing' as const, item, due: item.deadline,
    })),
  ]
  return entries.sort((left, right) => (left.due ?? Infinity) - (right.due ?? Infinity) || left.key.localeCompare(right.key))
})

onShow(() => { visible.value = true })
onHide(() => { visible.value = false })

function deadline(value: string | number) {
  if (typeof value === 'number') return value > 0 && value <= 8.64e15 - chinaTimeOffset ? value : undefined

  // Interpret a school timestamp without a timezone in China time.
  const input = value.trim()
  const localTime = /^\d{4}-\d{2}-\d{2}[T ]\d{2}:\d{2}(?::\d{2}(?:\.\d+)?)?$/.test(input)
  const parsed = Date.parse(localTime ? `${input.replace(' ', 'T')}+08:00` : input)
  return Number.isFinite(parsed) && parsed <= 8.64e15 - chinaTimeOffset ? parsed : undefined
}

function openHomework(entry: HomeworkEntry) {
  if (entry.source === 'rain') rainPanel.value?.openHomework(entry.item)
  else if (entry.source === 'learning') learningPanel.value?.openHomework(entry.item)
  else chaoxingPanel.value?.openHomework(entry.item)
}
</script>

<style scoped>
.homework-overview { box-sizing: border-box; max-width: 650px; margin: 0 auto; padding-bottom: 16px; color: #182b23; }
.homework-overview.assignment-open { padding-top: 16px; }
.filters { display: flex; margin: 0 0 16px; border-bottom: 1px solid #e0e9e4; background: #fff; }
.filter-tab { flex: 1; min-width: 0; margin: 0; padding: 0 3px; border: 0; border-bottom: 2px solid transparent; border-radius: 0; background: transparent; color: #51655e; font-size: 15px; line-height: 46px; white-space: nowrap; }
.filter-tab.selected { border-bottom-color: #007567; color: #007567; font-weight: 700; }
.task-list { margin: 0 16px 12px; padding: 13px 16px 4px; border: 1px solid #dae7e2; border-radius: 16px; background: #fff; }
.scope { display: block; color: #51655e; font-size: 13px; }
.task { display: flex; align-items: center; justify-content: space-between; gap: 12px; padding: 12px 0; }
.task + .task { border-top: 1px solid #e8eeeb; }
.task-info { min-width: 0; overflow-wrap: anywhere; }
.task-title, .meta, .deadline { display: block; }
.task-title { font-size: 15px; font-weight: 680; }
.meta, .deadline { margin-top: 4px; font-size: 13px; }
.meta { color: #51655e; }
.deadline { color: #176647; }
.open-task { flex-shrink: 0; margin: 0; padding: 0 12px; border: 0; border-radius: 9px; background: #eef8f1; color: #176647; font-size: 14px; line-height: 36px; }
button::after { border: 0; }
</style>
