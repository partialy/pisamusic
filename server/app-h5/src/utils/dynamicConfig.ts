import { requestHostPublicApi } from "./hostBridge";

export async function fetchDynamicConfig(
  id: string,
  type: "html" | "object_array",
  signal?: AbortSignal,
): Promise<string | null> {
  const query = new URLSearchParams({ id });
  const item = await requestHostPublicApi<{ id?: string; type?: string; content?: unknown }>(`/api/config/get?${query}`, signal);
  if (item?.id !== id || item.type !== type || typeof item.content !== "string") return null;
  return item.content.trim() || null;
}
