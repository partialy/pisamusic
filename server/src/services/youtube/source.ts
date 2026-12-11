import { getAppDb } from "../../db/appDb";
import { MusicCredentialStore } from "../../db/musicCredentialStore";
import { buildPaginatedList, normalizePagination } from "../../utils/pagination";
import { MusicLinkError, type MusicLinkResponse } from "../musicLinks/types";
import { requestYoutubeLink, requestYoutubeSearch, YoutubeServiceError } from "./client";

export async function searchYoutubeSongs(keyword: unknown, rawOffset: unknown, rawLimit: unknown) {
  if (typeof keyword !== "string" || !keyword.trim() || keyword.length > 300) {
    throw new MusicLinkError(400, "搜索参数无效");
  }
  const { offset, limit } = normalizePagination(rawOffset, rawLimit, { maxLimit: 50 });
  if (offset > 500) throw new MusicLinkError(400, "搜索范围超出限制");
  const rows = await requestYoutubeSearch(keyword.trim(), offset, limit + 1);
  return buildPaginatedList(rows.slice(0, limit), offset + rows.length, offset, limit);
}

export async function resolveYoutubeLink(id: string): Promise<MusicLinkResponse> {
  const store = new MusicCredentialStore(getAppDb());
  const chosen = (await store.list("yt")).find(row => Boolean(row.enabled) && row.status === "healthy");
  if (!chosen) throw new MusicLinkError(503, "没有通过检测的 YouTube 凭据");
  const active = await store.readSecret(chosen.id).catch(() => {
    throw new MusicLinkError(503, "无法读取 YouTube 凭据");
  });
  if (!active?.row.enabled || active.row.status !== "healthy" || active.row.revision !== chosen.revision) {
    throw new MusicLinkError(503, "YouTube 凭据状态已变更，请重试");
  }

  let url: string;
  try {
    url = await requestYoutubeLink(id, active.cookie);
  } catch (error) {
    if (error instanceof YoutubeServiceError && error.code === "CREDENTIAL_INVALID") {
      await store.recordAttempt(active.row.id, active.row.revision, "invalid");
    }
    throw error;
  }
  const current = await store.read(active.row.id);
  if (!current?.enabled || current.revision !== active.row.revision || current.status !== "healthy") {
    throw new MusicLinkError(503, "YouTube 凭据状态已变更，请重试");
  }
  await store.recordAttempt(active.row.id, active.row.revision, "success");
  return { status: 200, body: { success: true, code: 200, data: url } };
}
