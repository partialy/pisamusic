import { describe, expect, it } from "vitest";
import { sortLibraryTracks, type LibrarySortMode } from "../../src/utils/librarySort";
import { pushWithSortParts } from "./librarySortUpload";
import type { SyncChangeInput } from "../system/systemClient";

describe("歌曲列表排序", () => {
  it("支持歌名、歌手拼音升降序，同名按第二字段升序，保留手动位置和原始顺序", () => {
    const items = [
      { source: "kg", id: "1", name: "北京", singer: "周" },
      { source: "kg", id: "2", name: "北京", singer: "陈" },
      { source: "kg", id: "3", name: "安徽", singer: "周" },
      { source: "kg", id: "4", name: "浙江", singer: "林" },
    ];
    const sort = (mode: LibrarySortMode) => sortLibraryTracks(items, {
      mode, revision: "", orderedKeys: ["kg:2", "kg:gone", "kg:3"],
    }, item => item).map(item => item.id).join("");
    expect(sort("title_asc")).toBe("3214");
    expect(sort("title_desc")).toBe("4213");
    expect(sort("artist_asc")).toBe("2431");
    expect(sort("artist_desc")).toBe("3142");
    expect(sort("manual")).toBe("2314");
    expect(sort("default")).toBe("1234");
  });

  it("大列表暂存后统一提交，分块失败不得提前确认", async () => {
    const keys = Array.from({ length: 2001 }, (_, i) => "kg:" + i);
    const change: SyncChangeInput = {
      itemType: "library_sort", itemKey: "favorites", action: "upsert", opId: "op", clientUpdatedAt: "1",
      payload: { mode: "manual", orderedKeys: keys },
    };
    const sent: SyncChangeInput[] = [];
    const result = await pushWithSortParts([change], async rows => {
      sent.push(...rows);
      return sent.length;
    });
    expect(result).toBe(4);
    expect(sent.slice(0, 3).flatMap(row => (row.payload as {orderedKeys: string[]}).orderedKeys)).toEqual(keys);
    expect(sent[3]).toEqual({ ...change, payload: { mode: "manual", partCount: 3 } });
    const failed: SyncChangeInput[] = [];
    await expect(pushWithSortParts([change], async rows => {
      failed.push(...rows);
      if (failed.length === 2) throw new Error("掉线");
    })).rejects.toThrow("掉线");
    expect(failed.every(row => row.itemType === "library_sort_part")).toBe(true);
  });
});
