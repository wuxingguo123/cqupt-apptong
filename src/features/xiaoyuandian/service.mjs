const vendorUrl = "https://api.dingdingzn.com";
const quoteLifetime = 90_000;
const chargePower = 100;
const vendorHeaders = {
  accept: "application/json",
  merchant: encodeURIComponent(JSON.stringify({ id: 2572, name: "小源电充电桩" })),
  keycode: "DING",
  referer: "https://servicewechat.com/wx990c61a3da0c3e51/31/page-frame.html",
  xweb_xhr: "1",
};

export class ApiError extends Error {
  constructor(status, message, code) {
    super(message);
    this.status = status;
    this.code = code;
  }
}

export function createVendorRequest(send) {
  return async (path, authorization, method = "GET", body) => {
    const headers = { ...vendorHeaders };
    if (authorization) headers.authorization = authorization;
    if (body) headers["content-type"] = "application/json";

    let response;
    try {
      response = await send({ url: vendorUrl + path, method, headers, body });
      if (response.status >= 500 || typeof response.data?.code !== "number") {
        throw new Error("Invalid vendor response");
      }
    } catch {
      if (method !== "GET") {
        throw new ApiError(502, "操作结果未知，请先到小源电小程序核对订单。", "outcome_unknown");
      }
      throw new ApiError(502, "暂时无法读取小源电数据，请稍后再试。");
    }
    const { status, data: result } = response;
    if (status < 200 || status >= 300 || result.code !== 200) {
      if ([401, 403].includes(status) || [401, 403].includes(result.code)) {
        throw new ApiError(401, "登录令牌无效或已过期，请重新填写。");
      }
      throw new ApiError(422, result.msg || "小源电拒绝了这次请求。");
    }
    return result.data;
  };
}

function encodeQuery(params) {
  return Object.entries(params).map(([key, value]) =>
    encodeURIComponent(key) + "=" + encodeURIComponent(value)
  ).join("&");
}

export function createChargingService({ equipment, vendorRequest, ownerKey, newQuoteId }) {
  const equipmentCodes = new Set(equipment.map(({ code }) => code));

  async function getEquipment(code) {
    if (!equipmentCodes.has(code)) throw new ApiError(400, "设备号无效。");
    const query = encodeQuery({ equipmentCode: code });
    const data = await vendorRequest("/uapp/charging/order/equipment?" + query);
    if (!data?.stationId || !Array.isArray(data.socketList)) {
      throw new ApiError(502, "小源电返回的插座数据不完整。");
    }
    return {
      stationName: data.stationName,
      stationId: String(data.stationId),
      socketList: data.socketList.map((socket) => ({
        socketNumber: String(socket.socketNumber),
        status: socket.socketStatusCode,
        statusName: socket.socketStatusName,
      })),
    };
  }

  function requireFreeSocket(station, socketNumber) {
    const socket = station.socketList.find((item) => item.socketNumber === socketNumber);
    if (socket?.status !== "free") throw new ApiError(409, "该插座当前不可用，请重新选择。");
  }

  function readNumber(value) {
    if (typeof value === "number") return value;
    if (typeof value === "string" && value.trim()) return Number(value);
    return NaN;
  }

  async function getPrice(stationId, hours, authorization) {
    const data = await vendorRequest("/uapp/ext/station/" + encodeURIComponent(stationId), authorization);
    const { priceMode, servicePriceMode, servicePriceUnit } = data?.stationRateVO ?? {};
    const rates = data?.stationPowerPriceVO;
    if (priceMode !== "byEnergy" || !Array.isArray(rates) || !rates.length ||
      rates.some((rate) => [rate?.startTime, rate?.endTime].some((time) => time != null && time !== ""))) {
      throw new ApiError(422, "该站点使用的计价方式暂不支持在线下单。");
    }

    const price = readNumber(rates[0]?.price);
    const servicePrice = readNumber(rates[0]?.servicePrice);
    const cents = Math.round((price * chargePower / 1000 + servicePrice) * hours * 100 + 1e-8);
    if (price < 0 || servicePrice < 0 || !Number.isSafeInteger(cents)) {
      throw new ApiError(502, "站点电价或服务费数据无效。");
    }
    return { cents, servicePriceMode, servicePriceUnit };
  }

  async function getCards(stationId, hours, cents, authorization) {
    const query = encodeQuery({
      productType: "equipment",
      stationId,
      money: (cents / 100).toFixed(2),
      duration: String(hours),
    });
    const data = await vendorRequest("/uapp/charging/order/payment?" + query, authorization);
    if (!Array.isArray(data?.ecardList)) return [];
    return data.ecardList.flatMap((card) => {
      const balance = readNumber(card.totalResidueBalance);
      if (card.usable !== true || card.ecardId == null || !Number.isFinite(balance) || balance < 0) return [];
      return [{
        id: String(card.ecardId),
        vendorId: card.ecardId,
        name: card.ecardName || "储值卡",
        balance,
        canPay: balance >= cents / 100,
      }];
    });
  }

  const quotes = new Map();
  const orders = new Map();
  const placing = new Set();
  const finishing = new Set();
  const recentOrders = new Map();
  const uncertainSockets = new Set();

  return async function route({ method, path, equipmentCode, authorization, readBody }) {
    if (method === "GET" && path === "/equipment") return getEquipment(equipmentCode);
    if (typeof authorization !== "string" || !/^Bearer [\x21-\x7e]+$/.test(authorization)) {
      throw new ApiError(401, "请先填写小源电登录令牌。");
    }
    const owner = ownerKey(authorization);
    if (method === "GET" && path === "/orders") return orders.get(owner) || [];

    if (method === "POST" && path === "/quote") {
      const { equipmentCode, socketNumber, hours } = await readBody();
      if (typeof socketNumber !== "string" || !/^[0-9]+$/.test(socketNumber) ||
        !Number.isInteger(hours) || hours < 1 || hours > 12) {
        throw new ApiError(400, "请选择插座和 1–12 小时的充电时长。");
      }
      if (uncertainSockets.has(equipmentCode + ":" + socketNumber)) {
        throw new ApiError(409, "该插座有一笔结果未知的订单，请到小源电小程序核对。");
      }
      const station = await getEquipment(equipmentCode);
      requireFreeSocket(station, socketNumber);
      const price = await getPrice(station.stationId, hours, authorization);
      const { cents } = price;
      const cards = await getCards(station.stationId, hours, cents, authorization);
      const quoteId = newQuoteId();
      const now = Date.now();
      const expiresAt = now + quoteLifetime;
      for (const [id, quote] of quotes) {
        if (quote.expiresAt <= now) quotes.delete(id);
      }
      quotes.set(quoteId, { owner, equipmentCode, socketNumber, hours, price, expiresAt, stationId: station.stationId });
      return {
        quoteId, cents, expiresAt,
        cards: cards.map(({ id, name, balance, canPay }) => ({ id, name, balance, canPay })),
      };
    }

    if (method === "POST" && path === "/orders") {
      const { quoteId, cardId, pluggedIn } = await readBody();
      if (pluggedIn !== true) throw new ApiError(400, "请先确认充电器已插好。");
      const quote = quotes.get(quoteId);
      if (!quote || quote.owner !== owner || quote.expiresAt <= Date.now()) {
        throw new ApiError(409, "报价已失效，请重新获取报价。", "quote_invalid");
      }
      const { equipmentCode, socketNumber, hours, price, expiresAt } = quote;
      const { cents } = price;
      const socketKey = equipmentCode + ":" + socketNumber;
      if (uncertainSockets.has(socketKey)) {
        throw new ApiError(409, "该插座有一笔结果未知的订单，请到小源电小程序核对。", "outcome_unknown");
      }
      if (placing.has(socketKey) || (recentOrders.get(socketKey) ?? 0) > Date.now()) {
        throw new ApiError(409, "该插座刚提交过订单，请刷新插座状态。");
      }
      placing.add(socketKey);
      try {
        const station = await getEquipment(equipmentCode);
        requireFreeSocket(station, socketNumber);
        const currentPrice = station.stationId === quote.stationId
          ? await getPrice(station.stationId, hours, authorization)
          : null;
        if (currentPrice?.cents !== cents || currentPrice.servicePriceMode !== price.servicePriceMode ||
          currentPrice.servicePriceUnit !== price.servicePriceUnit) {
          throw new ApiError(409, "站点价格已变化，请重新获取报价。", "quote_invalid");
        }
        const cards = await getCards(station.stationId, hours, cents, authorization);
        const card = cards.find((item) => item.id === cardId && item.canPay);
        if (!card) throw new ApiError(422, "所选储值卡不可用或余额不足，请重新获取报价。", "quote_invalid");
        if (expiresAt <= Date.now()) throw new ApiError(409, "报价已过期，请重新获取报价。", "quote_invalid");
        quotes.delete(quoteId);

        const order = { equipmentCode, socketNumber, hours, cents, createdAt: Date.now() };
        try {
          const data = await vendorRequest("/uapp/charging/order", authorization, "POST", {
            chargeChannel: "ONLINE",
            isAssuredCharge: false,
            assuredChargeType: null,
            equipmentCode,
            socketNumber,
            chargeTime: String(hours),
            payType: "rechargePay",
            payMethod: "rechargePay",
            orderSource: "wxmp",
            chargeMoney: cents / 100,
            autoStop: true,
            ecardId: card.vendorId,
            userChoosePower: chargePower,
            realPayMoney: cents / 100,
            userEndType: "smartStop",
            couponId: "",
            onceRemarkUserEndType: "",
          });
          if (!data?.orderId) {
            throw new ApiError(502, "小源电未返回订单号，请先到小程序核对订单。", "outcome_unknown");
          }
          const result = { ...order, orderId: String(data.orderId), status: "submitted" };
          orders.set(owner, [result, ...(orders.get(owner) || [])]);
          recentOrders.set(socketKey, Date.now() + 30_000);
          return result;
        } catch (error) {
          if (error.code === "outcome_unknown") {
            uncertainSockets.add(socketKey);
            orders.set(owner, [{ ...order, status: "unknown" }, ...(orders.get(owner) || [])]);
          }
          throw error;
        }
      } catch (error) {
        if (error.code === "quote_invalid") quotes.delete(quoteId);
        throw error;
      } finally {
        placing.delete(socketKey);
      }
    }

    if (method === "PUT" && path === "/orders/finish") {
      const { orderId } = await readBody();
      const order = orders.get(owner)?.find((item) => item.orderId === orderId);
      if (!order || order.status !== "submitted") throw new ApiError(409, "该订单无法从当前页面结束。");
      if (finishing.has(orderId)) throw new ApiError(409, "正在提交结束充电请求。");
      finishing.add(orderId);
      try {
        await vendorRequest("/uapp/charging/order/finish", authorization, "PUT", {
          orderId,
          orderEndType: "userHandStop",
        });
        order.status = "finished";
        return order;
      } catch (error) {
        if (error.code === "outcome_unknown") order.status = "finish_unknown";
        throw error;
      } finally {
        finishing.delete(orderId);
      }
    }

    throw new ApiError(404, "接口不存在。");
  };
}
