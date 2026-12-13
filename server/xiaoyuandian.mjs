import { createHash, randomUUID } from "node:crypto";
import { readFileSync } from "node:fs";
import { ApiError, createChargingService, createVendorRequest } from "../src/features/xiaoyuandian/service.mjs";

const equipment = JSON.parse(readFileSync(new URL("../src/features/xiaoyuandian/equipment.json", import.meta.url)));
const apiPrefix = "/api/xiaoyuandian";

const vendorRequest = createVendorRequest(async ({ url, method, headers, body }) => {
  const response = await fetch(url, {
    method,
    headers,
    body: body ? JSON.stringify(body) : undefined,
    signal: AbortSignal.timeout(8_000),
    redirect: "error",
  });
  if (response.status >= 500) throw new Error("Vendor server error");
  return { status: response.status, data: await response.json() };
});

async function readBody(request) {
  let body = "";
  for await (const part of request.iterator({ destroyOnReturn: false })) {
    body += part;
    if (body.length > 4096) {
      request.resume();
      throw new ApiError(413, "请求内容过长。");
    }
  }
  try {
    const data = JSON.parse(body);
    if (!data || typeof data !== "object" || Array.isArray(data)) throw new Error("Invalid body");
    return data;
  } catch {
    throw new ApiError(400, "请求内容无效。");
  }
}

function writeJson(response, status, data) {
  response.writeHead(status, {
    "content-type": "application/json; charset=utf-8",
    "cache-control": "no-store",
  });
  response.end(JSON.stringify(data));
}

function createMiddleware() {
  const route = createChargingService({
    equipment,
    vendorRequest,
    ownerKey: (authorization) => createHash("sha256").update(authorization).digest("hex"),
    newQuoteId: randomUUID,
  });

  return async (request, response, next) => {
    const url = new URL(request.url, "http://localhost");
    if (!url.pathname.startsWith(apiPrefix + "/")) return next();
    const origin = request.headers.origin;
    if (request.headers["sec-fetch-site"] === "cross-site" ||
      (origin && origin !== "http://" + request.headers.host && origin !== "https://" + request.headers.host)) {
      return writeJson(response, 403, { message: "请从本地小源电页面访问。" });
    }
    try {
      const result = await route({
        method: request.method,
        path: url.pathname.slice(apiPrefix.length),
        equipmentCode: url.searchParams.get("equipmentCode"),
        authorization: request.headers.authorization,
        readBody: () => readBody(request),
      });
      writeJson(response, 200, result);
    } catch (error) {
      writeJson(response, error.status || 500, {
        message: error.status ? error.message : "本地小源电服务出错，请稍后检查。",
        code: error.code || (error.status ? "request_failed" : undefined),
      });
    }
  };
}

export function xiaoyuandianProxy() {
  function install(server) {
    server.middlewares.use(createMiddleware());
  }
  return {
    name: "xiaoyuandian-local-proxy",
    configureServer: install,
    configurePreviewServer: install,
  };
}
