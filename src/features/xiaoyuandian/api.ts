export interface EquipmentStatus {
  stationName: string;
  stationId: string;
  socketList: Socket[];
}

export interface Socket {
  socketNumber: string;
  status: string;
  statusName: string;
}

export interface Card {
  id: string;
  name: string;
  balance: number;
  canPay: boolean;
}

export interface Quote {
  quoteId: string;
  cents: number;
  expiresAt: number;
  cards: Card[];
}

export interface Order {
  orderId?: string;
  equipmentCode: string;
  socketNumber: string;
  hours: number;
  cents: number;
  createdAt: number;
  status: "submitted" | "finished" | "unknown" | "finish_unknown";
}

export class ChargingError extends Error {
  constructor(message: string, public readonly code?: string) {
    super(message);
  }
}

export function parseChargingToken(value: string) {
  const token = value.trim().replace(/^Bearer\s+/i, "");
  return /^[\x21-\x7e]+$/.test(token) ? token : "";
}

// #ifdef APP-PLUS
let quoteSequence = 0;
const nativeRoute = createChargingService({
  equipment,
  vendorRequest: createVendorRequest(({ url, method, headers, body }) => new Promise((resolve, reject) => {
    uni.request({
      url,
      method,
      header: headers,
      data: body,
      timeout: 8_000,
      success: ({ statusCode, data }) => resolve({ status: statusCode, data }),
      fail: reject,
    });
  })),
  ownerKey: (authorization) => bytesToHex(sha256(Uint8Array.from(authorization, (char) => char.charCodeAt(0)))),
  newQuoteId: () => String(++quoteSequence),
});

async function requestFromApp<T>(path: string, token: string, method: "GET" | "POST" | "PUT", body?: object): Promise<T> {
  const [route, query] = path.split("?", 2);
  const equipmentCode = query?.startsWith("equipmentCode=") ? decodeURIComponent(query.slice("equipmentCode=".length)) : null;
  try {
    return await nativeRoute({
      path: route,
      method,
      equipmentCode,
      authorization: token ? "Bearer " + token : undefined,
      readBody: () => body ?? {},
    }) as T;
  } catch (error) {
    if (error instanceof ApiError) throw new ChargingError(error.message, error.code ?? "request_failed");
    throw new ChargingError("小源电请求失败，请稍后再试。", "server");
  }
}
// #endif

export async function chargingRequest<T>(
  path: string,
  token = "",
  method: "GET" | "POST" | "PUT" = "GET",
  body?: object,
): Promise<T> {
  // #ifdef APP-PLUS
  return requestFromApp<T>(path, token, method, body);
  // #endif
  // #ifndef APP-PLUS
  const headers: Record<string, string> = {};
  if (token) headers.authorization = "Bearer " + token;
  if (body) headers["content-type"] = "application/json";

  let response: Response;
  let data;
  try {
    response = await fetch("/api/xiaoyuandian" + path, {
      method,
      headers,
      body: body ? JSON.stringify(body) : undefined,
    });
    data = await response.json();
  } catch {
    throw new ChargingError("无法连接本地小源电服务。", "connection");
  }
  if (!response.ok) {
    throw new ChargingError(data.message || "小源电请求失败。", data.code || (response.status >= 500 ? "server" : undefined));
  }
  return data;
  // #endif
}
// #ifdef APP-PLUS
import { sha256 } from "@noble/hashes/sha256";
import { bytesToHex } from "@noble/hashes/utils";
import equipment from "./equipment.json";
import { ApiError, createChargingService, createVendorRequest } from "./service.mjs";
// #endif
