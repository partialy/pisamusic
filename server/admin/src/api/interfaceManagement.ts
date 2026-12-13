import { fetchWithAuth, parseJson } from "./client";

async function request(init?: RequestInit): Promise<{ url: string }> {
  const res = await fetchWithAuth("/api/admin/interface-management/config", init);
  const body = await parseJson<{ url: string }>(res);
  if (!res.ok || !body.success || typeof body.data?.url !== "string") throw new Error(body.msg || "接口管理配置请求失败");
  return body.data;
}
export const fetchInterfaceManagementConfig = (signal?: AbortSignal) => request({ signal });
export const saveInterfaceManagementConfig = (url: string) => request({ method: "PUT", body: JSON.stringify({ url }) });
