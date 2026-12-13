<template>
  <swiper class="switcher" vertical :current="pane" :duration="240" :disable-touch="pane === 1 || cardOpen" @change="switchPane($event.detail.current)">
    <swiper-item>
      <view class="home">
        <text class="title">重邮APP通</text>
        <view class="features">
          <navigator class="feature" url="/pages/credits/index" hover-class="feature-hover">
            <view>
              <text class="feature-name">毕业学分</text>
              <text class="feature-description">培养方案、学期变化与毕业缺口</text>
            </view>
            <text class="arrow" aria-hidden="true">›</text>
          </navigator>
          <navigator class="feature" url="/pages/xiaoyuandian/index" hover-class="feature-hover">
            <view>
              <text class="feature-name">小源电</text>
              <text class="feature-description">查询校园充电插座和储值卡余额</text>
            </view>
            <text class="arrow" aria-hidden="true">›</text>
          </navigator>
          <button class="feature card-toggle" :aria-expanded="cardOpen" hover-class="feature-hover" @click="toggleCard">
            <view>
              <text class="feature-name">重邮一卡通</text>
              <text class="feature-description">{{ cardOpen ? '收起一卡通' : cardDescription }}</text>
            </view>
            <text class="arrow" aria-hidden="true">{{ cardOpen ? '−' : '＋' }}</text>
          </button>
          <navigator class="feature" url="/pages/yuketang/index" hover-class="feature-hover">
            <view>
              <text class="feature-name">雨课堂助手</text>
              <text class="feature-description">课堂签到、答题和点名提醒</text>
            </view>
            <text class="arrow" aria-hidden="true">›</text>
          </navigator>
          <view v-if="cardOpen" class="card-panel">
            <CampusCardPanel ref="card" />
          </view>
          <navigator class="feature" :url="campusVpnPortalPage" hover-class="feature-hover">
            <view>
              <text class="feature-name">校园 VPN</text>
              <text class="feature-description">网页登录，访问校内资源</text>
            </view>
            <text class="arrow" aria-hidden="true">›</text>
          </navigator>
          <navigator class="feature" url="/pages/xuezaicqupt/index" hover-class="feature-hover">
            <view>
              <text class="feature-name">学在重邮</text>
              <text class="feature-description">查看本学期课程、待办和缺勤记录</text>
            </view>
            <text class="arrow" aria-hidden="true">›</text>
          </navigator>
          <navigator class="feature" url="/pages/zhihuitiyu/index" hover-class="feature-hover">
            <view>
              <text class="feature-name">智慧体育</text>
              <text class="feature-description">查看跑步记录与申诉</text>
            </view>
            <text class="arrow" aria-hidden="true">›</text>
          </navigator>
          <navigator class="feature" url="/pages/chaoxing/index" hover-class="feature-hover">
            <view>
              <text class="feature-name">学习通</text>
              <text class="feature-description">汇总本学期作业和缺勤记录</text>
            </view>
            <text class="arrow" aria-hidden="true">›</text>
          </navigator>
          <navigator class="feature" url="/pages/library/index" hover-class="feature-hover">
            <view>
              <text class="feature-name">图书馆预约</text>
              <text class="feature-description">预约自习座位和查看预约记录</text>
            </view>
            <text class="arrow" aria-hidden="true">›</text>
          </navigator>
        </view>
        <button v-if="!cardOpen" class="schedule-handle" @click="switchPane(1)">
          <view class="handle-mark" aria-hidden="true" />
          <text>上滑查看课表</text>
        </button>
      </view>
    </swiper-item>
    <swiper-item>
      <SchedulePanel v-if="opened" ref="schedule" embedded @close="switchPane(0)" />
    </swiper-item>
  </swiper>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { onBackPress, onShow } from '@dcloudio/uni-app'
import { campusVpnPortalPage } from '@/features/campus-vpn'
import { configuredOrigin } from '@/features/campus-card/transport'
import SchedulePanel from '../schedule/SchedulePanel.vue'
import CampusCardPanel from '../campus-card/CampusCardPanel.vue'

const cardOpen = ref(false)
const card = ref<InstanceType<typeof CampusCardPanel>>()
const cardDescription = configuredOrigin() ? '余额、交易流水与洗澡水控' : '查看本地账单和交易流水'

function toggleCard() {
  if (card.value?.submitting) {
    uni.showToast({ title: '正在提交水控操作，请稍候', icon: 'none' })
    return
  }
  cardOpen.value = !cardOpen.value
}

const pane = ref(0)
const opened = ref(false)
const schedule = ref<InstanceType<typeof SchedulePanel>>()

function switchPane(next: number) {
  if (next === pane.value) return
  pane.value = next
  if (next === 1) {
    opened.value = true
    schedule.value?.resume()
  }
}

onShow(() => {
  if (pane.value === 1) schedule.value?.resume()
})

onBackPress(() => {
  if (cardOpen.value) {
    toggleCard()
    return true
  }
  if (pane.value !== 1) return false
  switchPane(0)
  return true
})
</script>

<style scoped>
.switcher {
  height: calc(100vh - var(--window-top, 0px) - var(--window-bottom, 0px));
}
.home {
  box-sizing: border-box;
  display: flex;
  flex-direction: column;
  height: 100%;
  max-width: 650px;
  margin: 0 auto;
  padding: 19px 14px 10px;
  color: #182b23;
  overflow-y: auto;
}
.title { display: block; margin-bottom: 16px; font-size: 26px; font-weight: 750; }
.features { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px; }
.feature {
  box-sizing: border-box;
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 4px;
  min-height: 84px;
  padding: 11px;
  border: 1px solid #cde8d8;
  border-radius: 14px;
  background: #eef8f1;
}
.feature-hover { background: #e1f3e8; }
.card-toggle { margin: 0; width: 100%; text-align: left; line-height: 1.35; }
.card-toggle::after { border: 0; }
.card-panel { grid-column: 1 / -1; min-width: 0; }
.feature-name, .feature-description { display: block; }
.feature-name { color: #176647; font-size: clamp(14px, 4vw, 19px); font-weight: 650; }
.feature-description { margin-top: 5px; color: #486155; font-size: 12px; line-height: 1.35; }
.arrow { flex: none; color: #176647; font-size: 23px; }
.schedule-handle { flex: none; width: 100%; margin: auto 0 0; padding: 8px 10px 5px; border: 0; background: transparent; color: #176647; font-size: 14px; line-height: 1.6; }
.schedule-handle::after { border: 0; }
.handle-mark { width: 36px; height: 4px; margin: 0 auto 5px; border-radius: 3px; background: #86b9ab; }
</style>
