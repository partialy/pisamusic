import { describe, expect, it, vi } from "vitest";

vi.mock("../cookie/cookieService", () => ({
  getUserCookie: vi.fn(() => undefined),
}));
vi.mock("../cookie/cookieRequest", () => ({
  requestSignedGatewayWithCookie: vi.fn(),
}));
vi.mock("../system/systemClient", () => ({
  getRuntimeEndpointsCached: vi.fn(),
  requestSignedGateway: vi.fn(),
}));
vi.mock("./musicServiceClient", () => ({
  resolveMusicServiceBaseUrl: vi.fn(),
}));

import { createFmService } from "./fmService";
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
});
