export async function fetchDynamicConfig(
  id: string,
  type: "html" | "object_array",
  signal: AbortSignal,
): Promise<string | null> {
  const query = new URLSearchParams({ id });
  const response = await fetch(`/api/config/get?${query}`, {
    headers: { Accept: "application/json" },
    credentials: "omit",
    cache: "no-store",
    signal,
  });
  if (!response.ok) return null;

  const body = (await response.json()) as {
    success?: boolean;
    data?: { id?: string; type?: string; content?: unknown };
  } | null;
  const item = body?.data;
  if (body?.success !== true || item?.id !== id || item.type !== type || typeof item.content !== "string") {
    return null;
  }
  return item.content.trim() || null;
}
