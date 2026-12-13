<template>
  <!-- #ifdef H5 || APP-PLUS -->
  <view class="dashboard">
    <view class="dashboard-header">
      <view>
        <text class="title">小源电</text>
        <text class="subtitle">重邮校园 · 充电插座</text>
      </view>
      <button class="secondary refresh" size="mini" :disabled="refreshing" @click="refreshEquipment">
        {{ refreshing ? "刷新中" : "刷新状态" }}
      </button>
    </view>

    <view class="dashboard-layout">
      <view class="stations">
        <view class="status-bar">
          <view class="legend">
            <text class="legend-free">空闲</text>
            <text class="legend-working">充电中</text>
            <text class="legend-breakdown">故障</text>
          </view>
          <text class="muted">{{ updatedAt ? updatedAt + " 更新" : "每 30 秒刷新" }}</text>
        </view>

        <view v-for="station in stations" :key="station.code" class="panel station">
          <view class="section-header">
            <view>
              <text class="section-title">{{ station.name }}</text>
              <text class="muted device-number">设备 {{ station.code }}</text>
            </view>
            <text v-if="station.data && !station.error" class="availability">
              {{ station.data.socketList.filter((socket) => socket.status === "free").length }} 个空闲
            </text>
          </view>
          <text v-if="station.error" class="error status-message">
            {{ station.data ? "刷新失败，以下为上次状态。" : station.error }}
          </text>
          <text v-else-if="!station.data" class="muted status-message">正在加载插座状态…</text>
          <text v-else-if="!station.data.socketList.length" class="muted status-message">暂无插座数据</text>
          <view v-if="station.data?.socketList.length" class="socket-grid">
            <button
              v-for="socket in station.data.socketList"
              :key="socket.socketNumber"
              class="socket"
              :class="[
                'socket--' + socket.status,
                { selected: isSelected(station.code, socket.socketNumber) },
              ]"
              :disabled="socket.status !== 'free' || Boolean(station.error) || busy"
              @click="selectSocket(station, socket.socketNumber)"
            >
              <text class="socket-number">{{ socket.socketNumber }}</text>
              <text class="socket-state">{{ socketLabel(socket) }}</text>
            </button>
          </view>
        </view>
      </view>

      <view id="charge-panel" class="sidebar">
        <view class="panel token-panel">
          <view class="section-header">
            <text class="section-title">登录令牌</text>
            <button class="secondary" size="mini" :disabled="busy" @click="openAccountSettings('charging')">个人页设置</button>
          </view>
          <text v-if="token" class="muted">已使用个人页保存的令牌。</text>
          <text v-else-if="!tokenMessage" class="muted">请在个人页填写小源电令牌。</text>
          <text v-if="tokenMessage" class="error status-message">{{ tokenMessage }}</text>
        </view>

        <view class="panel quote-panel">
          <text class="section-title">充电报价</text>
          <text v-if="!selected" class="muted status-message">选择一个空闲插座开始。</text>
          <template v-else>
            <text class="selection">{{ selected.name }} · {{ selected.socketNumber }} 号插座</text>
            <view class="quote-controls">
              <picker :value="hours - 1" :range="durations" :disabled="busy" @change="setHours">
                <view class="hours-picker">{{ hours }} 小时 <text class="chevron">⌄</text></view>
              </picker>
              <button class="secondary" size="mini" :disabled="busy || !token || selectedUnavailable" @click="loadQuote">
                {{ pricing ? "报价中" : "获取报价" }}
              </button>
            </view>
            <text v-if="selectedUnavailable" class="error status-message">该插座暂不可下单，请刷新状态或选择其他插座。</text>
            <text v-if="quoteMessage" class="error status-message">{{ quoteMessage }}</text>

            <template v-if="quote">
              <view class="total">
                <view>
                  <text class="muted">应付金额</text>
                  <text class="amount">{{ formatMoney(quote.cents / 100) }}</text>
                </view>
                <text :class="secondsLeft ? 'muted' : 'error'">
                  {{ secondsLeft ? secondsLeft + " 秒内有效" : "报价已过期" }}
                </text>
              </view>
              <text class="field-label">储值卡</text>
              <text v-if="!quote.cards.length" class="muted status-message">暂无可用储值卡。</text>
              <radio-group v-else class="cards" @change="selectCard">
                <label v-for="card in quote.cards" :key="card.id" class="card-option">
                  <radio :value="card.id" :checked="cardId === card.id" :disabled="busy || !card.canPay || !secondsLeft" color="#176647" />
                  <view class="card-details">
                    <text>{{ card.name }}</text>
                    <text :class="card.canPay ? 'muted' : 'error'">
                      余额 {{ formatMoney(card.balance) }}{{ card.canPay ? "" : " · 余额不足" }}
                    </text>
                  </view>
                </label>
              </radio-group>
              <checkbox-group class="plugged" @change="setPluggedIn">
                <label class="checkbox-label">
                  <checkbox value="plugged" :checked="pluggedIn" :disabled="busy || !secondsLeft" color="#176647" />
                  <text>充电器已插好</text>
                </label>
              </checkbox-group>
              <button class="primary" :disabled="!canSubmit" @click="submitOrder">
                {{ submitting ? "提交中" : "确认下单" }}
              </button>
            </template>
          </template>
        </view>

        <view v-if="orders.length || orderMessage" class="panel orders-panel">
          <text class="section-title">本地订单</text>
          <text v-if="orderMessage" class="status-message" :class="orderFailed ? 'error' : 'muted'">{{ orderMessage }}</text>
          <view v-for="order in orders" :key="order.orderId || order.createdAt" class="order">
            <view class="section-header">
              <text>{{ equipment.find((item) => item.code === order.equipmentCode)?.name }} · {{ order.socketNumber }} 号</text>
              <text class="muted">{{ orderLabels[order.status] }}</text>
            </view>
            <text class="muted status-message">
              {{ order.hours }} 小时 · {{ formatMoney(order.cents / 100) }}{{ order.orderId ? " · 订单 " + order.orderId : "" }}
            </text>
            <button
              v-if="order.status === 'submitted'"
              class="secondary finish"
              size="mini"
              :disabled="busy"
              @click="finishOrder(order)"
            >结束充电</button>
          </view>
        </view>
      </view>
    </view>
  </view>
  <!-- #endif -->
  <!-- #ifndef H5 || APP-PLUS -->
  <view class="dashboard">
    <text class="title">小源电</text>
    <text class="subtitle">请在手机 App 中使用充电看板。</text>
  </view>
  <!-- #endif -->
</template>

<script setup lang="ts">
import { onHide, onShow, onUnload } from "@dcloudio/uni-app";
import { computed, nextTick, ref } from "vue";
import equipment from "@/features/xiaoyuandian/equipment.json";
import { openAccountSettings, readCredential } from "@/features/credentials";
import { ChargingError, chargingRequest, parseChargingToken } from "@/features/xiaoyuandian/api";
import type { EquipmentStatus, Order, Quote, Socket } from "@/features/xiaoyuandian/api";

const statuses: Record<string, string> = { free: "空闲", working: "充电中", breakdown: "故障" };
const orderLabels: Record<Order["status"], string> = {
  submitted: "已下单",
  finished: "已结束",
  unknown: "下单结果未知",
  finish_unknown: "结束结果未知",
};
const durations = Array.from({ length: 12 }, (_, index) => (index + 1) + " 小时");
const stations = ref(equipment.map((item) => ({ ...item, data: null as EquipmentStatus | null, error: "" })));
const refreshing = ref(false);
const updatedAt = ref("");
const token = ref("");
const tokenMessage = ref("");
const selected = ref<{ code: string; name: string; socketNumber: string }>();
const hours = ref(2);
const quote = ref<Quote>();
const quoteMessage = ref("");
const pricing = ref(false);
const submitting = ref(false);
const ending = ref(false);
const cardId = ref("");
const pluggedIn = ref(false);
const now = ref(Date.now());
const orders = ref<Order[]>([]);
const orderMessage = ref("");
const orderFailed = ref(false);
const uncertain = ref<string[]>([]);
let refreshTimer: ReturnType<typeof setInterval> | undefined;
let clockTimer: ReturnType<typeof setInterval> | undefined;
let orderRevision = 0;

const busy = computed(() => pricing.value || submitting.value || ending.value);
const secondsLeft = computed(() => quote.value ? Math.max(0, Math.ceil((quote.value.expiresAt - now.value) / 1000)) : 0);
const selectedUnavailable = computed(() => {
  const choice = selected.value;
  if (!choice) return false;
  const station = stations.value.find((item) => item.code === choice.code);
  return Boolean(station?.error) ||
    station?.data?.socketList.find((socket) => socket.socketNumber === choice.socketNumber)?.status !== "free" ||
    orders.value.some((order) => order.status === "unknown" && order.equipmentCode === choice.code &&
      order.socketNumber === choice.socketNumber) ||
    uncertain.value.includes(choice.code + ":" + choice.socketNumber);
});
const canSubmit = computed(() => Boolean(token.value && quote.value?.cards.some((card) => card.id === cardId.value && card.canPay) &&
  secondsLeft.value && pluggedIn.value && !busy.value && !selectedUnavailable.value));

function formatMoney(value: number) {
  return "¥" + value.toFixed(2);
}

function errorMessage(error: unknown) {
  return error instanceof Error ? error.message : "请求失败，请稍后再试。";
}

function uncertainOutcome(error: unknown) {
  return error instanceof ChargingError && ["connection", "outcome_unknown", "server"].includes(error.code || "");
}

function socketLabel(socket: Socket) {
  return statuses[socket.status] || socket.statusName || "不可用";
}

async function refreshEquipment() {
  if (refreshing.value) return;
  refreshing.value = true;
  const results = await Promise.all(stations.value.map(async (station) => {
    try {
      station.data = await chargingRequest<EquipmentStatus>("/equipment?equipmentCode=" + station.code);
      station.error = "";
      return true;
    } catch (error) {
      station.error = errorMessage(error);
      return false;
    }
  }));
  if (results.some(Boolean)) updatedAt.value = new Date().toLocaleTimeString("zh-CN", { hour12: false });
  refreshing.value = false;
}

function clearQuote() {
  quote.value = undefined;
  quoteMessage.value = "";
  cardId.value = "";
  pluggedIn.value = false;
}

function isSelected(code: string, socketNumber: string) {
  return selected.value?.code === code && selected.value.socketNumber === socketNumber;
}

function selectSocket(station: { code: string; name: string }, socketNumber: string) {
  if (!isSelected(station.code, socketNumber)) {
    selected.value = { code: station.code, name: station.name, socketNumber };
    clearQuote();
  }
  if (uni.getWindowInfo().windowWidth < 800) {
    nextTick(() => uni.pageScrollTo({ selector: "#charge-panel", duration: 200 }));
  }
}

function setHours(event: { detail: { value: number | string } }) {
  const newHours = Number(event.detail.value) + 1;
  if (newHours === hours.value) return;
  hours.value = newHours;
  clearQuote();
}

function selectCard(event: { detail: { value: string } }) {
  cardId.value = event.detail.value;
}

function setPluggedIn(event: { detail: { value: string[] } }) {
  pluggedIn.value = event.detail.value.includes("plugged");
}

function useSavedToken() {
  tokenMessage.value = "";
  try {
    const credential = readCredential("charging");
    const saved = parseChargingToken(credential?.secret ?? "");
    if (token.value !== saved) {
      clearToken();
      token.value = saved;
    }
    if (credential && !saved) tokenMessage.value = "请在个人页更新小源电令牌。";
  } catch {
    clearToken();
    tokenMessage.value = "无法读取已保存的令牌，请在个人页重新保存。";
  }
}

function clearToken() {
  token.value = "";
  tokenMessage.value = "";
  orderMessage.value = "";
  orderFailed.value = false;
  orders.value = [];
  orderRevision++;
  clearQuote();
}

async function refreshOrders() {
  const credential = token.value;
  if (!credential) return;
  const revision = ++orderRevision;
  try {
    const list = await chargingRequest<Order[]>("/orders", credential);
    if (revision === orderRevision) orders.value = list;
  } catch (error) {
    if (revision === orderRevision && !orderMessage.value) {
      orderFailed.value = true;
      orderMessage.value = errorMessage(error);
    }
  }
}

async function loadQuote() {
  const choice = selected.value;
  if (!choice || !token.value || busy.value || selectedUnavailable.value) return;
  clearQuote();
  pricing.value = true;
  try {
    quote.value = await chargingRequest<Quote>("/quote", token.value, "POST", {
      equipmentCode: choice.code,
      socketNumber: choice.socketNumber,
      hours: hours.value,
    });
    now.value = Date.now();
    cardId.value = quote.value.cards.find((card) => card.canPay)?.id || "";
  } catch (error) {
    quoteMessage.value = errorMessage(error);
  } finally {
    pricing.value = false;
  }
}

function confirmAction(title: string, content: string) {
  return new Promise<boolean>((resolve) => {
    uni.showModal({ title, content, confirmColor: "#176647", success: ({ confirm }) => resolve(confirm), fail: () => resolve(false) });
  });
}

async function submitOrder() {
  const choice = selected.value;
  const currentQuote = quote.value;
  if (!choice || !currentQuote || !canSubmit.value) return;
  submitting.value = true;
  quoteMessage.value = "";
  try {
    const confirmed = await confirmAction("确认充电下单",
      `${choice.name}\n设备 ${choice.code} · ${choice.socketNumber} 号插座\n充电 ${hours.value} 小时 · ${formatMoney(currentQuote.cents / 100)}\n确认后将从所选储值卡扣费。`);
    if (!confirmed || !token.value) return;
    if (currentQuote.expiresAt <= Date.now()) {
      quoteMessage.value = "报价已过期，请重新获取报价。";
      return;
    }
    const order = await chargingRequest<Order>("/orders", token.value, "POST", {
      quoteId: currentQuote.quoteId,
      cardId: cardId.value,
      pluggedIn: pluggedIn.value,
    });
    orderRevision++;
    orders.value = [order, ...orders.value.filter((item) => item.orderId !== order.orderId)];
    orderFailed.value = false;
    orderMessage.value = "下单成功，订单号 " + order.orderId;
    selected.value = undefined;
    clearQuote();
    void refreshEquipment();
  } catch (error) {
    if (uncertainOutcome(error)) {
      uncertain.value.push(choice.code + ":" + choice.socketNumber);
      clearQuote();
      orderFailed.value = true;
      orderMessage.value = "下单结果未知，请先到小源电小程序核对订单。";
      void refreshOrders();
      void refreshEquipment();
    } else {
      clearQuote();
      quoteMessage.value = errorMessage(error);
      void refreshEquipment();
    }
  } finally {
    submitting.value = false;
  }
}

async function finishOrder(order: Order) {
  const orderId = order.orderId;
  if (!orderId || !token.value || busy.value || order.status !== "submitted") return;
  ending.value = true;
  try {
    if (!await confirmAction("结束充电", "确认结束订单 " + orderId + " 的充电？") || !token.value) return;
    const updated = await chargingRequest<Order>("/orders/finish", token.value, "PUT", { orderId });
    orderRevision++;
    orders.value = orders.value.map((item) => item.orderId === orderId ? updated : item);
    orderFailed.value = false;
    orderMessage.value = "已结束充电。";
    void refreshEquipment();
  } catch (error) {
    orderRevision++;
    orderFailed.value = true;
    if (uncertainOutcome(error)) {
      orders.value = orders.value.map((item) => item.orderId === orderId ? { ...item, status: "finish_unknown" } : item);
      orderMessage.value = "结束充电的结果未知，请到小源电小程序查看。";
      void refreshEquipment();
    } else {
      orderMessage.value = errorMessage(error);
    }
  } finally {
    ending.value = false;
  }
}

function stopTimers() {
  clearInterval(refreshTimer);
  clearInterval(clockTimer);
}

// #ifdef H5 || APP-PLUS
onShow(() => {
  stopTimers();
  useSavedToken();
  now.value = Date.now();
  void refreshEquipment();
  void refreshOrders();
  refreshTimer = setInterval(refreshEquipment, 30_000);
  clockTimer = setInterval(() => { now.value = Date.now(); }, 1_000);
});
onHide(stopTimers);
onUnload(() => {
  stopTimers();
  clearToken();
});
// #endif
</script>

<style scoped>
.dashboard {
  max-width: 1100px;
  min-height: 100vh;
  margin: 0 auto;
  padding: 28px 20px 48px;
  box-sizing: border-box;
  color: #182b23;
}

.dashboard-header, .section-header, .status-bar, .quote-controls, .total {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.dashboard-header { margin-bottom: 26px; }
.title, .subtitle, .section-title, .amount, .device-number, .status-message, .selection { display: block; }
.title { font-size: 36px; font-weight: 750; letter-spacing: -0.04em; }
.subtitle { margin-top: 6px; color: #57685f; font-size: 14px; }
.dashboard-layout { display: grid; grid-template-columns: minmax(0, 1fr) minmax(280px, 340px); align-items: start; gap: 18px; }
.stations, .sidebar { display: grid; gap: 12px; min-width: 0; }
.sidebar { scroll-margin-top: 12px; }
.status-bar { flex-wrap: wrap; min-height: 24px; }
.legend { display: flex; flex-wrap: wrap; gap: 12px; color: #485b50; font-size: 13px; }
.legend text::before { display: inline-block; width: 7px; height: 7px; margin: 0 5px 2px 0; border-radius: 50%; content: ""; }
.legend-free::before { background: #2c9a68; }
.legend-working::before { background: #ad7522; }
.legend-breakdown::before { background: #ab494b; }
.panel { min-width: 0; padding: 16px; border: 1px solid #e0e8e2; border-radius: 14px; background: #fff; }
.section-title { font-size: 17px; font-weight: 650; }
.muted { color: #58675f; font-size: 13px; }
.error { color: #a32735; font-size: 13px; }
.device-number { margin-top: 4px; }
.availability { flex: none; color: #176647; font-size: 13px; }
.status-message { margin-top: 10px; }
.socket-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(47px, 1fr)); gap: 7px; margin-top: 14px; }
.socket {
  display: grid;
  min-height: 58px;
  margin: 0;
  padding: 5px 2px;
  justify-items: center;
  align-content: center;
  border: 1px solid #e1e8e4;
  border-radius: 8px;
  background: #f2f5f3;
  color: #4d5d53;
  line-height: 1.3;
}

.socket::after, .secondary::after, .primary::after { border: 0; }
.socket[disabled] { color: #4d5d53; }
.socket--free { border-color: #cde8d8; background: #e8f6ee; color: #176647; }
.socket--working[disabled] { border-color: #eee2ce; background: #f8f1e4; color: #79531b; }
.socket--breakdown[disabled] { border-color: #edd9dc; background: #f8ecee; color: #8d3e49; }
.socket.selected { border-color: #176647; box-shadow: inset 0 0 0 1px #176647; }
.socket-number { font-size: 18px; font-weight: 650; }
.socket-state { margin-top: 2px; font-size: 11px; }
.secondary { flex: none; margin: 0; border: 1px solid #d6e5db; border-radius: 7px; background: #f0f7f2; color: #176647; }
.secondary[disabled] { color: #66756c; }
.quote-controls { margin-top: 12px; }
.selection { margin-top: 12px; color: #235642; font-weight: 600; font-size: 14px; }
.hours-picker { padding: 7px 10px; border: 1px solid #d6e5db; border-radius: 7px; font-size: 14px; }
.chevron { margin-left: 4px; color: #58675f; }
.total { align-items: end; margin: 14px 0; padding: 12px; border-radius: 9px; background: #eff7f1; }
.amount { margin-top: 3px; color: #176647; font-size: 26px; font-weight: 700; font-variant-numeric: tabular-nums; }
.field-label { font-weight: 600; font-size: 14px; }
.cards { display: grid; gap: 6px; margin-top: 6px; }
.card-option, .checkbox-label { display: flex; align-items: center; gap: 7px; font-size: 14px; }
.card-option { padding: 7px 4px; }
.card-details { display: grid; gap: 2px; min-width: 0; }
.plugged { margin: 13px 0; }
.primary { margin: 0; border-radius: 8px; background: #176647; color: #fff; font-size: 15px; }
.primary[disabled] { background: #e3ece6; color: #55675c; }
.order { margin-top: 12px; padding-top: 11px; border-top: 1px solid #e0e8e2; font-size: 14px; }
.finish { margin-top: 8px; }

@media (max-width: 799px) {
  .dashboard { padding: 20px 12px 32px; }
  .dashboard-layout { grid-template-columns: minmax(0, 1fr); }
  .title { font-size: 30px; }
}
</style>
