type Method = "GET" | "POST" | "PUT";

type VendorTransport = (request: {
  url: string;
  method: Method;
  headers: Record<string, string>;
  body?: object;
}) => Promise<{ status: number; data: unknown }>;

type VendorRequest = (path: string, authorization?: string, method?: Method, body?: object) => Promise<unknown>;

export class ApiError extends Error {
  constructor(status: number, message: string, code?: string);
  status: number;
  code?: string;
}

export function createVendorRequest(send: VendorTransport): VendorRequest;

export function createChargingService(options: {
  equipment: { code: string }[];
  vendorRequest: VendorRequest;
  ownerKey: (authorization: string) => string;
  newQuoteId: () => string;
}): (request: {
  path: string;
  method: Method;
  equipmentCode: string | null;
  authorization?: string;
  readBody: () => object | Promise<object>;
}) => Promise<unknown>;
