import { app } from "electron";
import { requestSystem, unwrapResponse } from "../system/systemClient";
import { parseProxyPolicy, authorizeProxyRequest, ProxyPolicyError, type Policy, type AuthorizedProxyRequest } from "./webHostApiRules";
export { documentOrigin, ProxyPolicyError, type ProxyAuth } from "./webHostApiRules";
const REFRESH_MS = 60_000;
const TTL_MS = 300_000;
let cached: { value: Policy; at: number } | undefined;
let inFlight: Promise<Policy> | undefined;
let lastAttempt = -Infinity;

export async function readProxyPolicy(force = false): Promise<Policy> {
  const now = performance.now();
  if (!force && cached && now - cached.at < REFRESH_MS) return cached.value;
  if (inFlight) return inFlight;
  if (now - lastAttempt < 5000) {
    if (cached && now - cached.at < TTL_MS) return cached.value;
    throw new ProxyPolicyError("POLICY_UNAVAILABLE", "请求权限配置暂不可用");
  }
  lastAttempt = now;
  const promise = (async () => {
    try {
      const raw = unwrapResponse(await requestSystem<unknown>("/api/config/h5-api-proxy", {
        token: null, recordFailure: false, signal: AbortSignal.timeout(5000), maxResponseBytes: 256 * 1024,
      }));
      const value = parseProxyPolicy(raw, !app.isPackaged);
      cached = { value, at: performance.now() };
      return value;
    } catch {
      if (cached && performance.now() - cached.at < TTL_MS) return cached.value;
      throw new ProxyPolicyError("POLICY_UNAVAILABLE", "请求权限配置暂不可用");
    }
  })();
  inFlight = promise;
  try { return await promise; } finally { if (inFlight === promise) inFlight = undefined; }
}
export function cachedProxyOriginAllowed(origin: string | null): boolean {
  return !!origin && !!cached && performance.now() - cached.at < TTL_MS && cached.value.enabled &&
    cached.value.rules.some(rule => rule.enabled && rule.origin === origin);
}
export async function authorizeDynamicProxy(origin: string, method: string, path: string): Promise<AuthorizedProxyRequest> {
  const policy = await readProxyPolicy();
  try { return authorizeProxyRequest(policy, origin, method, path); }
  catch (error) {
    if (!(error instanceof ProxyPolicyError) || error.code === "INVALID_PARAMS" || error.code === "METHOD_NOT_ALLOWED") throw error;
    return authorizeProxyRequest(await readProxyPolicy(true), origin, method, path);
  }
}
