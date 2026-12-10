import { describe, expect, it, vi } from "vitest";
import {
  fetchContributionLeaderboard,
  resolveLeaderboardAvatarUrl,
  type LeaderboardHttpResult,
} from "./leaderboardHelper";

describe("contribution leaderboard V2/V1 fallback & normalization", () => {
  const API_ORIGIN = "https://api.example.test";

  const baseDeps = (
    requestWithStatus: (path: string, token: string) => Promise<LeaderboardHttpResult>,
    overrides?: {
      session?: { loggedIn: boolean; token: string; user: { id: string } };
      getSession?: () => { loggedIn: boolean; token: string; user: { id: string } };
      getAuthAttempt?: () => number;
      apiBaseUrl?: string;
    },
  ) => ({
    getSession:
      overrides?.getSession ??
      (() => overrides?.session ?? { loggedIn: true, token: "jwt-1", user: { id: "u-1" } }),
    getAuthAttempt: overrides?.getAuthAttempt ?? (() => 1),
    getApiBaseUrl: () => overrides?.apiBaseUrl ?? API_ORIGIN,
    requestWithStatus,
  });

  it("uses V2 endpoint first and resolves relative avatarUrl while preserving null masked avatars", async () => {
    const requestWithStatus = vi.fn(async (path: string) => {
      expect(path).toBe("/api/music-credentials/v2/leaderboard");
      return {
        httpStatus: 200,
        body: {
          success: true,
          data: {
            limit: 15,
            updatedAt: 1796549718870,
            enabled: true,
            revision: 3,
            rankGap: 12,
            list: [
              {
                rank: 1,
                displayName: "张***三",
                avatarUrl: "/static/account-avatars/default.jpg?v=2",
                isContributor: true,
                level: 4,
                levelName: "星辉",
                totalDownloadsEarned: null,
                rewardDisplay: "****",
                isSelf: false,
              },
              {
                rank: 2,
                displayName: "我***名",
                avatarUrl: null,
                isContributor: false,
                level: 2,
                levelName: "微光",
                totalDownloadsEarned: 88,
                rewardDisplay: "88",
                isSelf: true,
              },
            ],
          },
        },
      };
    });

    const result = await fetchContributionLeaderboard(baseDeps(requestWithStatus));
    expect(requestWithStatus).toHaveBeenCalledTimes(1);
    expect(result).not.toBeNull();
    expect(result!.limit).toBe(15);
    expect(result!.enabled).toBe(true);
    expect(result!.revision).toBe(3);
    expect(result!.rankGap).toBe(12);
    expect(result!.list).toEqual([
      {
        rank: 1,
        displayName: "张***三",
        avatarUrl: `${API_ORIGIN}/static/account-avatars/default.jpg?v=2`,
        isContributor: true,
        level: 4,
        levelName: "星辉",
        totalDownloadsEarned: null,
        rewardDisplay: "****",
        isSelf: false,
      },
      {
        rank: 2,
        displayName: "我***名",
        avatarUrl: null,
        isContributor: false,
        level: null,
        levelName: null,
        totalDownloadsEarned: 88,
        rewardDisplay: "88",
        isSelf: true,
      },
    ]);
  });

  it("falls back to V1 only when V2 returns HTTP 404", async () => {
    const calls: string[] = [];
    const requestWithStatus = vi.fn(async (path: string) => {
      calls.push(path);
      if (path.includes("/v2/")) {
        return { httpStatus: 404, body: { success: false, msg: "Not Found" } };
      }
      return {
        httpStatus: 200,
        body: {
          success: true,
          data: {
            limit: 10,
            updatedAt: 1796549718870,
            list: [
              {
                rank: 1,
                displayName: "A***B",
                avatarUrl: "https://cdn.example.test/a.webp",
                isContributor: true,
                level: 1,
                levelName: "萤火",
                totalDownloadsEarned: 35,
                isSelf: true,
              },
            ],
          },
        },
      };
    });

    const result = await fetchContributionLeaderboard(baseDeps(requestWithStatus));
    expect(calls).toEqual([
      "/api/music-credentials/v2/leaderboard",
      "/api/music-credentials/leaderboard",
    ]);
    expect(result).not.toBeNull();
    expect(result!.enabled).toBe(true);
    expect(result!.rankGap).toBeNull();
    expect(result!.list[0].rewardDisplay).toBe("35");
    expect(result!.list[0].avatarUrl).toBe("https://cdn.example.test/a.webp");
  });

  it("returns null when both V2 and V1 return HTTP 404", async () => {
    const requestWithStatus = vi.fn(async () => ({
      httpStatus: 404,
      body: { success: false, msg: "Not Found" },
    }));

    const result = await fetchContributionLeaderboard(baseDeps(requestWithStatus));
    expect(result).toBeNull();
    expect(requestWithStatus).toHaveBeenCalledTimes(2);
  });

  it("does NOT fall back to V1 when V2 fails with non-404 status", async () => {
    const requestWithStatus = vi.fn(async () => ({
      httpStatus: 500,
      body: { success: false, msg: "服务端繁忙" },
    }));

    await expect(fetchContributionLeaderboard(baseDeps(requestWithStatus))).rejects.toThrow(
      "服务端繁忙",
    );
    expect(requestWithStatus).toHaveBeenCalledTimes(1);
  });

  it("rejects stale responses if account switches mid-request", async () => {
    let attempt = 1;
    let currentUserId = "u-1";
    const requestWithStatus = vi.fn(async () => {
      attempt = 2;
      currentUserId = "u-2";
      return {
        httpStatus: 200,
        body: { success: true, data: { list: [], limit: 10, updatedAt: 1, enabled: true } },
      };
    });

    await expect(
      fetchContributionLeaderboard(
        baseDeps(requestWithStatus, {
          getSession: () => ({ loggedIn: true, token: "jwt", user: { id: currentUserId } }),
          getAuthAttempt: () => attempt,
        }),
      ),
    ).rejects.toThrow("当前账号已变更");
  });

  it("resolveLeaderboardAvatarUrl keeps null/empty/unsafe URLs as null", () => {
    expect(resolveLeaderboardAvatarUrl(null, API_ORIGIN)).toBeNull();
    expect(resolveLeaderboardAvatarUrl("", API_ORIGIN)).toBeNull();
    expect(resolveLeaderboardAvatarUrl("   ", API_ORIGIN)).toBeNull();
    expect(resolveLeaderboardAvatarUrl("javascript:alert(1)", API_ORIGIN)).toBeNull();
    expect(resolveLeaderboardAvatarUrl("data:image/png;base64,AA==", API_ORIGIN)).toBeNull();
    expect(
      resolveLeaderboardAvatarUrl("/static/account-avatars/a.jpg", API_ORIGIN),
    ).toBe(`${API_ORIGIN}/static/account-avatars/a.jpg`);
    expect(
      resolveLeaderboardAvatarUrl("https://cdn.example.test/u/1.webp", API_ORIGIN),
    ).toBe("https://cdn.example.test/u/1.webp");
  });
});

describe("discover public leaderboard", () => {
  const guest = {loggedIn:false, token:"", user:{id:""}};
  const deps = (requestWithStatus: (path:string,token:string)=>Promise<LeaderboardHttpResult>) => ({
    getSession:()=>guest, getAuthAttempt:()=>1, getApiBaseUrl:()=>"https://api.example.test", requestWithStatus
  });
  it("queries public V2 without token and strips private fields", async()=>{
    const request = vi.fn(async (_path:string, token:string) => {
      expect(token).toBe("");
      return {httpStatus:200,body:{success:true,data:{list:[{rank:1,displayName:"***",rewardDisplay:"****",isSelf:true}],rankGap:5,selfSummary:{totalDownloadsEarned:3}}}};
    });
    const result = await fetchContributionLeaderboard(deps(request),true);
    expect(result?.list[0]?.isSelf).toBe(false);
    expect(result?.list[0]?.rewardDisplay).toBe("****");
    expect(result?.selfSummary).toBeNull();
    expect(result?.rankGap).toBeNull();
    expect(request).toHaveBeenCalledTimes(1);
  });
  it("does not call protected legacy endpoint for guests", async()=>{
    const request=vi.fn(async()=>({httpStatus:404,body:{success:false}}));
    expect(await fetchContributionLeaderboard(deps(request),true)).toBeNull();
    expect(request).toHaveBeenCalledTimes(1);
    await expect(fetchContributionLeaderboard(deps(request))).rejects.toThrow("请先登录");
  });
});
