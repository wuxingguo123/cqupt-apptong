<template>
  <view class="modules">
    <view class="row heading">
      <text class="title">模块要求</text>
      <button class="toggle" @click="gapsOnly = !gapsOnly">{{ gapsOnly ? '显示已修满' : '只看缺口' }}</button>
    </view>
    <text class="hint scope">选修按毕业要求展示，必修仅列本学年应修完的课程。</text>
    <text v-if="!visible.length" class="hint">当前范围暂无待修课程，请继续核对其他毕业条件。</text>
    <view v-for="item in visible" :key="item.name" class="module">
      <button class="header" :aria-expanded="opened === item.name" @click="opened = opened === item.name ? '' : item.name">
        <view class="row">
          <text class="name">{{ item.name }}</text>
          <text class="count">{{ item.earned }} / {{ item.quota.total }}　{{ opened === item.name ? '收起' : '展开' }}</text>
        </view>
        <view class="bar">
          <CreditProgress :earned="item.earned" :projected="item.projected" :failed="item.failed" :goal="item.quota.total" />
        </view>
        <view class="row small">
          <text>{{ item.section }}{{ item.projected ? ' · 本学期计入 ' + item.projected + ' 分' : '' }}</text>
          <text v-if="gapText(item.visibleGap)" class="gap">{{ gapText(item.visibleGap) }}</text>
          <text v-else-if="!item.missing.total" class="done">学分已满</text>
        </view>
      </button>
      <view v-if="opened === item.name" class="detail">
        <text class="hint">要求选修 {{ item.quota.elective }} 分、必修 {{ item.quota.required }} 分</text>
        <text v-if="item.note" class="note">{{ item.note }}</text>
        <template v-if="item.options.length">
          <text class="label">待修课程</text>
          <text class="hint">按模块要求选修或补修，分级、互选和免修请以方案说明为准。</text>
          <view v-for="c in item.options" :key="c.code" class="row course">
            <view class="grow">{{ c.name }}<text class="code">{{ c.code }}<text v-if="c.failedTerm !== undefined" class="failed"> · 未通过</text></text></view>
            <text>{{ c.kind === 'required' ? '必修' : '选修' }}{{ c.credits ? ' · ' + c.credits + ' 分' : '' }}</text>
          </view>
        </template>
        <template v-if="item.applied.length">
          <text class="label">已修课程与认定项目</text>
          <view v-for="a in item.applied" :key="a.course.code" class="row course">
            <view class="grow">{{ a.course.name }}
              <text class="code">{{ a.course.source === 'innovation' ? '实践认定' : a.course.code }}{{ a.course.enrolled ? ' · 本学期已选' : a.course.source === 'pool' ? ' · 预估' : '' }}</text>
            </view>
            <text :class="a.course.enrolled ? 'studying' : 'done'">{{ a.amount < a.course.earned ? '获 ' + a.course.earned + '，计 ' : '' }}{{ a.amount }} 分</text>
          </view>
        </template>
      </view>
    </view>
    <view v-if="conditions.length" class="module detail conditions">
      <text class="title">其他毕业条件 · 待核对</text>
      <view v-for="item in conditions" :key="item.name">
        <text class="label">{{ item.name }}</text>
        <text class="hint">{{ item.note || '请按培养方案核对完成情况。' }}</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import type { CreditReport } from '@/features/credits/audit'
import type { Quota } from '@/features/credits/plan'
import CreditProgress from './CreditProgress.vue'

type Item = CreditReport['details'][number]
const props = defineProps<{ details: Item[] }>()
const gapsOnly = ref(true)
const opened = ref('')
function moduleOrder(item: Item) {
  if (!item.missing.total) return item.quota.elective ? 3 : 4
  if (item.visibleGap.elective) return item.visibleGap.required ? 1 : 0
  return 2
}

const visible = computed(() => props.details
  .filter(item => item.quota.total
    && ((!gapsOnly.value && !item.missing.total) || item.visibleGap.required || item.visibleGap.elective || item.options.length))
  .sort((a, b) => moduleOrder(a) - moduleOrder(b)))
const conditions = computed(() => props.details.filter(item => !item.quota.total))

function gapText(q: Quota) {
  return [q.elective && '选修差 ' + q.elective, q.required && '本学年必修差 ' + q.required].filter(Boolean).join(' · ')
}
</script>

<style scoped>
.row { display: flex; justify-content: space-between; align-items: center; gap: 8px; }
.heading { margin: 18px 2px 10px; }
.scope { margin: 0 2px 10px; }
.title { font-size: 17px; font-weight: 700; }
.module { background: white; border: 1px solid #e2eae5; border-radius: 14px; margin-bottom: 10px; overflow: hidden; }
button { background: transparent; margin: 0; padding: 0; line-height: 1.5; border-radius: 0; }
button::after { border: 0; }
.toggle { color: #176647; font-size: 14px; padding: 4px; }
.header { padding: 13px 15px; color: #182b23; text-align: left; }
.name, .label { font-size: 15px; font-weight: 650; }
.count { flex: none; font-size: 13px; color: #176647; }
.bar { margin: 9px 0 6px; }
.studying { color: #596b87; }
.failed { color: #bc363d; }
.small, .hint, .code { font-size: 12px; color: #60736a; }
.done { color: #176647; }
.gap { color: #925610; text-align: right; }
.detail { padding: 0 15px 13px; font-size: 13px; line-height: 1.65; }
.note, .label, .code, .hint { display: block; }
.note { margin-top: 8px; padding: 10px; background: #f4f7f5; color: #41574c; border-radius: 8px; }
.label { margin: 12px 0 4px; }
.course { padding: 8px 0; border-bottom: 1px solid #edf2ef; }
.grow { flex: 1; min-width: 0; overflow-wrap: anywhere; }
.conditions { padding-top: 14px; }
</style>
