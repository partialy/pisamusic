import type { StorageUploadTicket } from "../../src/types/storageUpload";
import { diagnosticFetch } from "../clientLogs/diagnosticFetch";

export function storageHttpsAddress(raw: string): string {
  const url = new URL(raw);
  if (url.protocol !== "https:" || url.username || url.password || url.hash) throw new Error("对象存储上传地址无效");
  return url.toString();
}

export async function uploadStorageObject(ticket: StorageUploadTicket, data: ArrayBuffer, fileName: string, mimeType: string) {
  const url = storageHttpsAddress(ticket.uploadUrl);
  const blob = new Blob([data], { type: ticket.headers?.["Content-Type"] ?? mimeType });
  const signal = AbortSignal.timeout(60_000);
  if (ticket.method === "PUT") {
    const response = await diagnosticFetch(url, { method: "PUT", headers: ticket.headers, body: blob, redirect: "error", signal },fetch,true);
    if (!response.ok && response.status !== 412) throw new Error("对象上传失败：HTTP " + response.status);
    return;
  }
  if (!ticket.uploadToken || (ticket.method && ticket.method !== "POST")) throw new Error("对象存储上传凭证无效");
  const form = new FormData();
  form.set("token", ticket.uploadToken);
  form.set("key", ticket.key);
  form.set("x:name", fileName);
  form.set("file", blob, fileName);
  const response = await diagnosticFetch(url, { method: "POST", body: form, redirect: "error", signal },fetch,true);
  if (!response.ok) throw new Error("对象上传失败：HTTP " + response.status);
  const receipt = await response.json() as { key?: string };
  if (receipt.key !== ticket.key) throw new Error("对象上传回执与凭证不匹配");
}
