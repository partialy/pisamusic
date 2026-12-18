import type { SyncChangeInput } from "../system/systemClient";

const partSize = 1000;

/** 分块可重复暂存，只有最后一次请求的响应能够确认 outbox。 */
export async function pushWithSortParts<T>(
  changes: SyncChangeInput[],
  send: (batch: SyncChangeInput[]) => Promise<T>,
): Promise<T> {
  const final: SyncChangeInput[] = [];
  for (const change of changes) {
    const payload = change.payload as { mode?: string; orderedKeys?: string[] } | undefined;
    const keys = payload?.orderedKeys;
    if (change.itemType !== "library_sort" || change.action !== "upsert" || !keys || keys.length <= partSize) {
      final.push(change);
      continue;
    }
    let index = 0;
    for (let offset = 0; offset < keys.length; offset += partSize) {
      await send([{ ...change, itemType: "library_sort_part",
        payload: { index, orderedKeys: keys.slice(offset, offset + partSize) } }]);
      index++;
    }
    final.push({ ...change, payload: { mode: payload.mode, partCount: index } });
  }
  return send(final);
}
