import type {
  ListeningBatchResult, ListeningFragment, ListeningSummary, ListeningTracksPage,
  ListeningTrackQuery, ListeningInsights,
} from "../../src/types/listening";
import { getAccountSession, requestSystem, requestSystemWithStatus, refreshAccountSession, unwrapResponse } from "../system/systemClient";
import { currentAuthAttempt } from "../account/accountIdentity";
import { isSupportedListeningSource } from "./listeningRules";

function captureAccount() {
  const owner = getAccountSession();
  const attempt = currentAuthAttempt();
  if (!owner.loggedIn) throw new Error("请先登录账号");
  return () => {
    const session = getAccountSession();
    if (!session.loggedIn || session.user.id !== owner.user.id || attempt !== currentAuthAttempt())
      throw new Error("账号状态已变更");
    return session.token;
  };
}

async function getPrivate<T>(path:string, optional = false): Promise<T | null> {
  const token = captureAccount();
  const send = () => requestSystemWithStatus<T>(path, {token:token(), recordFailure:false});
  let result = await send();
  token();
  if (result.httpStatus === 401 || result.body.code === 401) {
    await refreshAccountSession({forceNetwork:true});
    token();
    result = await send();
    token();
  }
  if (optional && result.httpStatus === 404) return null;
  return unwrapResponse(result.body);
}

export async function uploadListeningFragments(
  deviceId: string,
  fragments: ListeningFragment[]
): Promise<ListeningBatchResult> {
  const response = await requestSystem<ListeningBatchResult>("/api/listening/fragments/batch", {
    method: "POST",
    headers: { "x-pm-device-id": deviceId },
    body: { schemaVersion: 1, platform: "desktop", fragments },
  });
  return unwrapResponse(response);
}

export async function fetchListeningSummary(): Promise<ListeningSummary> {
  return (await getPrivate<ListeningSummary>("/api/listening/summary"))!;
}

export async function fetchListeningInsights(days:7|30 = 7):Promise<ListeningInsights|null> {
  return getPrivate<ListeningInsights>(`/api/listening/insights?days=${days===30?30:7}`,true);
}

export function listeningTracksQuery(params?:ListeningTrackQuery) {
  const offset = Number.isSafeInteger(params?.offset) ? Math.max(0,params!.offset!) : 0;
  const limit = Number.isSafeInteger(params?.limit) ? Math.min(50,Math.max(1,params!.limit!)) : 20;
  const query = new URLSearchParams({offset:String(offset),limit:String(limit)});
  if (params?.source && isSupportedListeningSource(params.source)) query.set("source",params.source);
  if (params?.sort && ["listenedMs","playCount","lastListenedAt"].includes(params.sort)) query.set("sort",params.sort);
  return {offset,limit,query};
}

export async function fetchListeningTracks(params?: ListeningTrackQuery): Promise<ListeningTracksPage> {
  const {offset,limit,query} = listeningTracksQuery(params);
  if (!getAccountSession().loggedIn) return {list:[],total:0,offset,limit,hasMore:false};
  return (await getPrivate<ListeningTracksPage>(`/api/listening/tracks?${query}`))!;
}
