import { randomUUID } from "node:crypto";
import type { NextFunction, Request, Response } from "express";

const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const TRACE_ID_RE = /^[A-Za-z0-9_.:-]{6,64}$/;

export const REQUEST_ID_HEADER = "X-Request-Id";
export const CLIENT_TRACE_ID_HEADER = "x-pm-trace-id";

export function getRequestId(req: Request, res?: Response): string {
  const fromLocals = res?.locals?.requestId;
  if (typeof fromLocals === "string" && fromLocals) return fromLocals;
  const fromReq = (req as Request & { requestId?: string }).requestId;
  if (typeof fromReq === "string" && fromReq) return fromReq;
  const generated = randomUUID();
  (req as Request & { requestId?: string }).requestId = generated;
  if (res) {
    res.locals.requestId = generated;
    if (!res.headersSent) res.setHeader(REQUEST_ID_HEADER, generated);
  }
  return generated;
}

export function getClientTraceId(req: Request): string | null {
  const raw = req.header(CLIENT_TRACE_ID_HEADER)?.trim();
  if (!raw || !TRACE_ID_RE.test(raw)) return null;
  return raw;
}

/**
 * 全局请求追踪中间件：
 * - 若客户端传入合法 UUID 格式的 X-Request-Id 则复用，否则生成新 UUID；
 * - 统一写入响应头 X-Request-Id（不受响应体 AES 加密影响，4xx/5xx 同样返回）；
 * - 挂载至 req.requestId 与 res.locals.requestId，供取链日志等下游直接复用。
 */
export function requestIdMiddleware(req: Request, res: Response, next: NextFunction): void {
  const incoming = req.header(REQUEST_ID_HEADER)?.trim();
  const requestId = incoming && UUID_RE.test(incoming) ? incoming : randomUUID();
  (req as Request & { requestId?: string }).requestId = requestId;
  res.locals.requestId = requestId;
  res.setHeader(REQUEST_ID_HEADER, requestId);
  next();
}
