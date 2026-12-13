export const INTERFACE_MANAGEMENT_URL_KEY = "interfaceManagement.url";

export function normalizeInterfaceManagementUrl(raw: unknown): string {
  if (typeof raw !== "string") throw new Error("面板地址必须为字符串");
  const value = raw.trim();
  if (!value) return "";
  if (value.length > 2048 || !/^https?:\/\//i.test(value) || /[\s\\]/.test(value)) throw new Error("请输入完整 HTTP/HTTPS 地址");
  const url = new URL(value);
  if (!["http:", "https:"].includes(url.protocol) || !url.hostname || url.username || url.password || url.search || url.hash) throw new Error("地址不能包含账号密码、查询参数或锚点");
  return url.href;
}
