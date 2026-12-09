import type { CloudMusicSearchResult, CloudMusicTrackDto } from "../../src/types/cloudMusic";

export function parseCloudMusicPage(value: unknown, normalize: (track: CloudMusicTrackDto) => CloudMusicTrackDto): CloudMusicSearchResult {
  if (!value || typeof value !== "object") throw new Error("无效的云盘分页响应");
  const page = value as CloudMusicSearchResult;
  if (!Array.isArray(page.list) || !Number.isSafeInteger(page.total) || page.total < 0 ||
      !Number.isSafeInteger(page.offset) || page.offset < 0 || !Number.isSafeInteger(page.limit) || page.limit < 1 ||
      typeof page.hasMore !== "boolean" || (page.hasMore && !page.list.length)) throw new Error("无效的云盘分页响应");
  return { list: page.list.map(normalize), total: page.total, offset: page.offset, limit: page.limit, hasMore: page.hasMore };
}
