import { fetchWithAuth, parseJson } from "./client";

export type ProxyAuth = "none" | "device" | "optional" | "user";
export type ProxyEndpoint = {
  method: "GET" | "POST"; path: string; auth: ProxyAuth; enabled: boolean;
  description?: string; query?: Record<string, string[]>;
};
export type ProxyOrigin = { origin: string; enabled: boolean; description?: string; endpoints: ProxyEndpoint[] };
export type ProxyPolicy = { enabled: boolean; version: number; updatedAt: number; rules: ProxyOrigin[]; allowHttpOrigin?: boolean };
export type BusinessApiManifestItem = Pick<ProxyEndpoint, "method" | "path" | "auth" | "query"> & {
  name: string; description: string; kind: "business" | "legacy";
};

async function request(init?: RequestInit): Promise<ProxyPolicy> {
  const res = await fetchWithAuth("/api/admin/system/h5-api-proxy", init);
  const body = await parseJson<ProxyPolicy>(res);
  if (!res.ok || !body.success || !body.data) throw new Error(body.msg || "请求代理配置操作失败");
  return body.data;
}
export async function fetchBusinessApiManifest(): Promise<BusinessApiManifestItem[]> {
  const res = await fetchWithAuth("/api/admin/system/h5-api-proxy/manifest");
  const body = await parseJson<BusinessApiManifestItem[]>(res);
  if (!res.ok || !body.success || !Array.isArray(body.data)) throw new Error(body.msg || "业务接口清单读取失败");
  return body.data;
}
export const fetchH5ApiProxyPolicy = () => request();
export const saveH5ApiProxyPolicy = (policy: ProxyPolicy) => request({ method: "PUT", body: JSON.stringify(policy) });
