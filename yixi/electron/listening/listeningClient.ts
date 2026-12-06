import type {
  ListeningBatchResult,
  ListeningFragment,
  ListeningSummary,
  ListeningTracksPage,
} from "../../src/types/listening";
import { getAccountSession, requestSystem, unwrapResponse } from "../system/systemClient";

export async function uploadListeningFragments(
  deviceId: string,
  fragments: ListeningFragment[]
): Promise<ListeningBatchResult> {
  const response = await requestSystem<ListeningBatchResult>("/api/listening/fragments/batch", {
    method: "POST",
    headers: { "x-pm-device-id": deviceId },
    body: {
      schemaVersion: 1,
      platform: "desktop",
      fragments,
    },
  });
  return unwrapResponse(response);
}

export async function fetchListeningSummary(): Promise<ListeningSummary> {
  const response = await requestSystem<ListeningSummary>("/api/listening/summary");
  return unwrapResponse(response);
}

export async function fetchListeningTracks(params?: { offset?: number; limit?: number }): Promise<ListeningTracksPage> {
  const offset = Math.max(0, Math.trunc(params?.offset ?? 0));
  const limit = Math.min(50, Math.max(1, Math.trunc(params?.limit ?? 12)));
  const session = getAccountSession();
  if (!session.loggedIn) {
    return { list: [], total: 0, offset, limit, hasMore: false };
  }
  const response = await requestSystem<ListeningTracksPage>(
    `/api/listening/tracks?offset=${offset}&limit=${limit}`,
    {
      token: session.token,
      recordFailure: false,
    },
  );
  return unwrapResponse(response);
}
