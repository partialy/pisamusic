import { describe, expect, it, vi } from "vitest";

const { recordDiagnosticMock } = vi.hoisted(() => ({
  recordDiagnosticMock: vi.fn(),
}));

vi.mock("../clientLogs/capture", () => ({
  recordDiagnostic: recordDiagnosticMock,
}));
vi.mock("../cookie/cookieService", () => ({
  getUserCookie: vi.fn(() => undefined),
}));
vi.mock("../cookie/cookieRequest", () => ({
  requestSignedGatewayWithCookie: vi.fn(),
}));
vi.mock("../cookie/qqWebLogin", () => ({
  readQqMusicSession: vi.fn(() => null),
}));
vi.mock("../cookie/qqWebLoginPolicy", () => ({
  qqPythonCredential: vi.fn(() => ""),
}));
vi.mock("../requestCache/cacheManager", () => ({
  publicRequestCache: {
    load: vi.fn((_op, _ns, _params, _valid, loader) => loader()),
  },
}));
vi.mock("../system/systemClient", () => ({
  getRuntimeEndpointsCached: vi.fn(),
  requestSignedGateway: vi.fn(),
}));
vi.mock("./musicServiceClient", () => ({
  resolveMusicServiceBaseUrl: vi.fn(),
}));

import {
  createFmService,
  FM_DAILY_STYLE_MISMATCH_MESSAGE,
  FM_REQUEST_FAILED_MESSAGE,
} from "./fmService";
import type { Song } from "../../src/types/song";

const HTTP = "http:" + "//";
const HTTPS = "https:" + "//";

describe("fmService", () => {
  it("routes negative KG tagId (-1/-2) to /personal/fm with normal/small mode", async () => {
    const kgRequests: string[] = [];
    const service = createFmService({
      getKgBaseUrl: async () => `${HTTPS}kg.local`,
      getWyBaseUrl: async () => `${HTTPS}wy.local`,
      getQqBaseUrl: async () => `${HTTPS}ms.local`,
      requestKg: async <T>(url: string) => {
        kgRequests.push(url);
        return {
          data: {
            song_list: [
              {
                hash: "abc123",
                songname: "Sweatshirt",
                author_name: "Patrick",
                album_audio_id: "507391388",
                sizable_cover: `${HTTP}cdn.local/stdmusic/{size}/cover.jpg`,
                time_length: 165,
              },
            ],
          },
        } as T;
      },
      requestWy: async <T>() => ({}) as T,
      requestQq: async <T>() => ({}) as T,
      now: () => 1700000000000,
    });

    const normalSongs = await service.getKgSceneSongs(-1);
    const smallSongs = await service.getKgSceneSongs(-2);

    expect(kgRequests[0]).toContain("/personal/fm?");
    expect(kgRequests[0]).toContain("mode=normal");
    expect(kgRequests[1]).toContain("/personal/fm?");
    expect(kgRequests[1]).toContain("mode=small");
    expect(normalSongs[0].id).toBe("ABC123");
    expect(normalSongs[0].kgMixSongId).toBe("507391388");
    expect(normalSongs[0].cover).toBe(`${HTTPS}cdn.local/stdmusic/400/cover.jpg`);
    expect(smallSongs).toHaveLength(1);
  });

  it("batch-enriches KG /fm/songs via /krm/audio and preserves kgMixSongId", async () => {
    const kgRequests: string[] = [];
    const service = createFmService({
      getKgBaseUrl: async () => `${HTTPS}kg.local`,
      getWyBaseUrl: async () => `${HTTPS}wy.local`,
      getQqBaseUrl: async () => `${HTTPS}ms.local`,
      requestKg: async <T>(url: string) => {
        kgRequests.push(url);
        if (url.includes("/fm/songs")) {
          return {
            data: [
              {
                fmid: 430,
                offset: 20,
                songs: [
                  {
                    hash: "18b5ee",
                    name: "Idealism - ikigai",
                    album_audio_id: 55139190,
                    time: 149655,
                  },
                ],
              },
            ],
          } as T;
        }
        return {
          data: [
            {
              base: {
                album_audio_id: 55139190,
                songname: "ikigai",
                author_name: "Idealism、Lassi",
                album_name: "hiraeth",
              },
              album_info: {
                sizable_cover: `${HTTP}cdn.local/stdmusic/{size}/krm.jpg`,
              },
              audio_info: {
                timelength: 149655,
              },
            },
          ],
        } as T;
      },
      requestWy: async <T>() => ({}) as T,
      requestQq: async <T>() => ({}) as T,
      now: () => 1700000000000,
    });

    const page = await service.getKgStationSongs("430", 2, 0, 20);
    expect(kgRequests[0]).toContain("/fm/songs?");
    expect(kgRequests[1]).toContain("/krm/audio?");
    expect(kgRequests[1]).toContain("album_audio_id=55139190");
    expect(page.nextOffset).toBe(20);
    expect(page.songs[0]).toMatchObject({
      id: "18B5EE",
      name: "ikigai",
      singer: "Idealism、Lassi",
      album: "hiraeth",
      kgMixSongId: "55139190",
      cover: `${HTTPS}cdn.local/stdmusic/400/krm.jpg`,
    });
  });

  it("passes dynamic timestamp on WY personal FM and sport BPM requests", async () => {
    const wyRequests: string[] = [];
    const nowMock = vi.fn(() => 1766666666000);
    const service = createFmService({
      getKgBaseUrl: async () => `${HTTPS}kg.local`,
      getWyBaseUrl: async () => `${HTTPS}wy.local`,
      getQqBaseUrl: async () => `${HTTPS}ms.local`,
      requestKg: async <T>() => ({}) as T,
      requestWy: async <T>(url: string) => {
        wyRequests.push(url);
        return {
          data: [
            {
              id: 1398283848,
              name: "你能感受到我的心吗",
              artists: [{ id: 827615, name: "王博文" }],
              album: {
                name: "初恋那件小事",
                picUrl: `${HTTP}img.local/test.jpg`,
              },
              duration: 210000,
            },
          ],
        } as T;
      },
      requestQq: async <T>() => ({}) as T,
      now: nowMock,
    });

    const fmSongs = await service.getWyPersonalFm("DEFAULT");
    await service.getWySportBpm(140);

    expect(wyRequests[0]).toContain("/personal/fm/mode?");
    expect(wyRequests[0]).toContain("timestamp=1766666666000");
    expect(wyRequests[1]).toContain("/radio/sport/get?");
    expect(wyRequests[1]).toContain("bpm=140");
    expect(wyRequests[1]).toContain("timestamp=1766666666000");
    expect(fmSongs[0].cover).toBe(`${HTTPS}img.local/test.jpg`);
  });

  it("synthesizes QQ reason title, sanitizes tags, and falls back to singer cover when album mid is missing", async () => {
    const service = createFmService({
      getKgBaseUrl: async () => `${HTTPS}kg.local`,
      getWyBaseUrl: async () => `${HTTPS}wy.local`,
      getQqBaseUrl: async () => `${HTTPS}ms.local`,
      requestKg: async <T>() => ({}) as T,
      requestWy: async <T>() => ({}) as T,
      requestQq: async <T>() =>
        ({
          code: 0,
          data: {
            tag: [{ tag: "QQ音乐巅峰榜获奖" }, { tag: "收藏200w+" }],
            song: [
              {
                title_template: "听「{String}」的也在听",
                title_content: "周深",
                song: [
                  {
                    id: 468749280,
                    mid: "002QvWwX1BG9mr",
                    name: "小美满",
                    interval: 215,
                    singer: [{ mid: "003fA5G40k6hKc", name: "周深" }],
                    album: { mid: "", pmid: "", name: "小美满" },
                    file: { media_mid: "002QvWwX1BG9mr" },
                  },
                ],
              },
            ],
          },
        }) as T,
      now: () => 1700000000000,
    });

    const seed: Song = {
      id: "003gNvKX1F8VOl",
      urlParam: "003gNvKX1F8VOl",
      name: "种子歌",
      singer: "梁龙",
      album: "",
      cover: "",
      duration: 200000,
      source: "qq",
      musicServiceExtra: { song_id: "756966460" },
    };

    const bundle = await service.getQqSimilarSongs(seed);
    expect(bundle.reasonTitle).toBe("听「周深」的也在听");
    expect(bundle.tags).toEqual(["巅峰榜获奖", "收藏200w+"]);
    expect(bundle.songs[0].cover).toContain("T001R300x300M000003fA5G40k6hKc.jpg");
    expect(bundle.songs[0].musicServiceExtra?.song_id).toBe("468749280");
  });

  it("calls QQ get_guess_recommend without extra query params and falls back to radar on CGI 700000", async () => {
    const qqRequests: string[] = [];
    const service = createFmService({
      getKgBaseUrl: async () => `${HTTPS}kg.local`,
      getWyBaseUrl: async () => `${HTTPS}wy.local`,
      getQqBaseUrl: async () => `${HTTPS}ms.local`,
      requestKg: async <T>() => ({}) as T,
      requestWy: async <T>() => ({}) as T,
      requestQq: async <T>(url: string) => {
        qqRequests.push(url);
        if (url.includes("get_guess_recommend")) {
          throw Object.assign(new Error("CGI 请求错误 (code=700000)"), { status: 400 });
        }
        return {
          code: 0,
          data: {
            songs: [
              {
                id: 255825069,
                mid: "0031jb703zyf95",
                name: "送亲",
                interval: 210,
                singer: [{ mid: "004Opxcw0bHzmu", name: "潘倩倩" }],
                album: { mid: "0026hcna4ZqUl7", name: "潘倩倩的潘歌坊" },
                file: { media_mid: "0031jb703zyf95" },
              },
            ],
          },
        } as T;
      },
      now: () => 1700000000000,
    });

    const songs = await service.getQqGuessRecommend();
    expect(qqRequests[0]).toBe(`${HTTPS}ms.local/qq/recommend/get_guess_recommend`);
    expect(qqRequests[0]).not.toContain("timestamp=");
    expect(qqRequests[1]).toContain("/qq/recommend/get_radar_recommend?page=");
    expect(songs).toHaveLength(1);
    expect(songs[0].name).toBe("送亲");
  });

  it("caches KG scenes and FM catalog for 24 hours and refreshes after expiry", async () => {
    let clock = 1700000000000;
    const kgRequests: string[] = [];
    const service = createFmService({
      getKgBaseUrl: async () => `${HTTPS}kg.local`,
      getWyBaseUrl: async () => `${HTTPS}wy.local`,
      getQqBaseUrl: async () => `${HTTPS}ms.local`,
      requestKg: async <T>(url: string) => {
        kgRequests.push(url);
        if (url.includes("/ai/free/scene")) {
          return {
            data: {
              scenes: [{ scene_id: "focus", scene_name: "专注", tagid: 112807 }],
            },
          } as T;
        }
        if (url.includes("/fm/class")) {
          return {
            data: {
              class_list: [
                {
                  classname: "热门",
                  fmlist: [{ fmid: "430", fmtype: 2, fmname: "慢摇舞曲" }],
                },
              ],
            },
          } as T;
        }
        return { data: [] } as T;
      },
      requestWy: async <T>() => ({}) as T,
      requestQq: async <T>() => ({}) as T,
      now: () => clock,
    });

    await service.getKgConceptScenes();
    await service.getKgFmCatalog();
    expect(kgRequests).toHaveLength(3);

    // Within 24h: should hit cache with 0 new upstream requests
    clock += 23 * 60 * 60 * 1000;
    await service.getKgConceptScenes();
    await service.getKgFmCatalog();
    expect(kgRequests).toHaveLength(3);

    // Past 24h: should re-fetch
    clock += 2 * 60 * 60 * 1000;
    await service.getKgConceptScenes();
    await service.getKgFmCatalog();
    expect(kgRequests).toHaveLength(6);
  });

  it("logs error and throws unified login prompt on WY 301, KG error_code, and QQ non-zero code", async () => {
    recordDiagnosticMock.mockClear();
    const service = createFmService({
      getKgBaseUrl: async () => `${HTTPS}kg.local`,
      getWyBaseUrl: async () => `${HTTPS}wy.local`,
      getQqBaseUrl: async () => `${HTTPS}ms.local`,
      requestKg: async <T>() => ({ status: 0, error_code: 200103 }) as T,
      requestWy: async <T>() => ({ code: 301, msg: "需要登录" }) as T,
      requestQq: async <T>() => ({ code: 1000, message: "not login" }) as T,
      now: () => 1700000000000,
    });

    await expect(service.getWyPersonalFm("DEFAULT")).rejects.toThrow(FM_REQUEST_FAILED_MESSAGE);
    await expect(service.getKgSceneSongs(-1)).rejects.toThrow(FM_REQUEST_FAILED_MESSAGE);
    await expect(
      service.getQqSimilarSongs({
        id: "001",
        urlParam: "001",
        name: "Seed",
        singer: "Singer",
        album: "",
        cover: "",
        duration: 200000,
        source: "qq",
      }),
    ).rejects.toThrow(FM_REQUEST_FAILED_MESSAGE);

    expect(recordDiagnosticMock).toHaveBeenCalledTimes(3);
    expect(recordDiagnosticMock).toHaveBeenCalledWith(
      "network_gateway",
      "failed",
      expect.objectContaining({ source: "wy", businessCode: 301 }),
    );
    expect(recordDiagnosticMock).toHaveBeenCalledWith(
      "network_gateway",
      "failed",
      expect.objectContaining({ source: "kg", businessCode: 200103 }),
    );
    expect(recordDiagnosticMock).toHaveBeenCalledWith(
      "network_gateway",
      "failed",
      expect.objectContaining({ source: "qq", businessCode: 1000 }),
    );
  });

  it("sets WY daily style before fetching songs, verifies returned tag, and requires WY login", async () => {
    recordDiagnosticMock.mockClear();
    const wyRequests: string[] = [];
    let returnedTagId = 10009;
    let loggedIn = true;

    const service = createFmService({
      getKgBaseUrl: async () => `${HTTPS}kg.local`,
      getWyBaseUrl: async () => `${HTTPS}wy.local`,
      getQqBaseUrl: async () => `${HTTPS}ms.local`,
      requestKg: async <T>() => ({}) as T,
      requestWy: async <T>(url: string) => {
        wyRequests.push(url);
        if (url.includes("/recommend/category/set")) {
          return { code: 200 } as T;
        }
        return {
          code: 200,
          data: {
            tags: {
              categoryId: 1000,
              tagVOList: [{ tagId: returnedTagId }],
            },
            dailySongs: [
              {
                id: 101,
                name: "古典曲目一",
                dt: 210000,
                ar: [{ id: 1, name: "演奏家" }],
                al: { id: 2, name: "古典专辑", picUrl: `${HTTP}cdn.local/c.jpg` },
              },
            ],
          },
        } as T;
      },
      requestQq: async <T>() => ({}) as T,
      hasWyCookie: () => loggedIn,
      now: () => 1700000000000,
    });

    const songs = await service.getWyDailyStyleSongs(1000, 10009);
    expect(wyRequests).toHaveLength(2);
    expect(wyRequests[0]).toContain("/recommend/category/set?");
    expect(wyRequests[0]).toContain("category=1000");
    expect(wyRequests[0]).toContain("tags=10009");
    expect(wyRequests[1]).toContain("/recommend/category/songs?");
    expect(wyRequests[1]).not.toContain("tagId=");
    expect(songs).toHaveLength(1);
    expect(songs[0].name).toBe("古典曲目一");

    // Mismatched returned tag rejects with retry prompt
    returnedTagId = 10004;
    await expect(service.getWyDailyStyleSongs(1000, 10009)).rejects.toThrow(
      FM_DAILY_STYLE_MISMATCH_MESSAGE,
    );

    // Missing WY cookie rejects with login prompt without calling upstream
    loggedIn = false;
    const countBefore = wyRequests.length;
    await expect(service.getWyDailyStyleSongs(1000, 10009)).rejects.toThrow(
      FM_REQUEST_FAILED_MESSAGE,
    );
    expect(wyRequests).toHaveLength(countBefore);
  });

  it("maps and normalizes KG scene artwork URLs to https", async () => {
    const service = createFmService({
      getKgBaseUrl: async () => `${HTTPS}kg.local`,
      getWyBaseUrl: async () => `${HTTPS}wy.local`,
      getQqBaseUrl: async () => `${HTTPS}ms.local`,
      requestKg: async <T>() =>
        ({
          data: {
            scenes: [
              {
                scene_id: "focus",
                scene_name: "专注",
                tagid: 112807,
                icon_url: `${HTTP}cdn.local/scene-icon.png`,
                home_icon_url: "//cdn.local/scene-home-light.png",
                home_icon_dark_url: `${HTTP}cdn.local/scene-home-dark.png`,
              },
            ],
          },
        }) as T,
      requestWy: async <T>() => ({}) as T,
      requestQq: async <T>() => ({}) as T,
      now: () => 1700000000000,
    });

    const scenes = await service.getKgConceptScenes(true);
    expect(scenes).toHaveLength(1);
    expect(scenes[0]).toMatchObject({
      sceneId: "focus",
      name: "专注",
      tagId: 112807,
      iconUrl: `${HTTPS}cdn.local/scene-icon.png`,
      homeIconUrl: `${HTTPS}cdn.local/scene-home-light.png`,
      homeIconDarkUrl: `${HTTPS}cdn.local/scene-home-dark.png`,
    });
  });
});
