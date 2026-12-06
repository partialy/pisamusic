import { getUserErrorMessage } from "../utils/userErrorMessage";
/** Upstream totals are hints; successful short/empty pages end the traversal. */
export type PageResult<T> = { items: T[]; rawCount: number; fingerprint: string; totalHint?: number };
export type PageTraversal<T> = { items: T[]; warning?: string };
export async function traversePlaylistPages<T>(options: {
  pageSize: number;
  fetchPage: (offset: number, size: number) => Promise<PageResult<T>>;
  key: (item: T) => string | undefined;
  signal?: AbortSignal;
  onPage?: (items: T[], rawCount: number) => void;
  maxPages?: number;
}): Promise<PageTraversal<T>> {
  const { pageSize, fetchPage, key, signal, onPage, maxPages = 10000 } = options;
  if (!Number.isSafeInteger(pageSize) || pageSize <= 0) throw new Error("Invalid page size");
  const items: T[] = [];
  const keys = new Set<string>();
  const pages = new Set<string>();
  let offset = 0;
  let warning: string | undefined;
  function cancelled() { if (signal?.aborted) throw new DOMException("已取消加载", "AbortError"); }
  cancelled();
  for (let page = 0; page < maxPages; page++) {
    let result: PageResult<T>;
    try {
      result = await fetchPage(offset, pageSize);
      cancelled();
      if (!Number.isSafeInteger(result.rawCount) || result.rawCount < 0 || result.rawCount > pageSize) throw new Error("分页响应异常");
      if (result.rawCount > 0 && pages.has(result.fingerprint)) throw new Error("接口重复返回同一页");
    } catch (error) {
      cancelled();
      if (error instanceof Error && error.name === "AbortError") throw error;
      warning = getUserErrorMessage(error);
      break;
    }
    pages.add(result.fingerprint);
    const incoming: T[] = [];
    for (const item of result.items) {
      const id = key(item);
      if (!id || keys.has(id)) continue;
      keys.add(id); items.push(item); incoming.push(item);
    }
    offset += result.rawCount;
    onPage?.(incoming, offset);
    if (result.rawCount < pageSize) return { items };
    if (page === maxPages - 1) warning = "达到分页读取上限";
  }
  if (!items.length) throw new Error(warning || "曲目读取失败");
  return { items, warning };
}
