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
vi.mock("../system/systemClient", () => ({
  getRuntimeEndpointsCached: vi.fn(),
  requestSignedGateway: vi.fn(),
}));
vi.mock("./musicServiceClient", () => ({
  resolveMusicServiceBaseUrl: vi.fn(),
}));

import { publicCacheTtl, PublicRequestCache } from "../requestCache/cacheManager";
import {
  cleanQqIntro,
  createRankingService,
  mapWyNewAlbumsCatalog,
  normalizeKgCoverUrl,
  resolveRankingDetailCacheOperation,
  type RankingGatewayTransport,
} from "./rankingService";

const HTTP = "http:" + "//";
const HTTPS = "https:" + "//";

function createMockTransport(overrides: Partial<RankingGatewayTransport> = {}): RankingGatewayTransport {
  const currentNow = 1_700_000_000_000;
  const nowFn = overrides.now ?? (() => currentNow);
  return {
    getKgBaseUrl: async () => `${HTTPS}kg.local`,
    getWyBaseUrl: async () => `${HTTPS}wy.local`,
    getQqBaseUrl: async () => `${HTTPS}ms.local`,
    requestKg: async <T>() => ({} as T),
    requestWy: async <T>() => ({} as T),
    requestQq: async <T>() => ({} as T),
    now: nowFn,
    cache: new PublicRequestCache(() => ":memory:", nowFn),
    ...overrides,
  };
}

describe("rankingService", () => {
  it("normalizes KG cover URL by replacing {size} and upgrading http to https", () => {
    expect(
      normalizeKgCoverUrl(`${HTTP}imge.kugou.com/stdmusic/{size}/20261212/a.jpg`, 400),
    ).toBe(`${HTTPS}imge.kugou.com/stdmusic/400/20261212/a.jpg`);
    expect(normalizeKgCoverUrl(`//imge.kugou.com/a/{SIZE}/b.jpg`, 300)).toBe(
      `${HTTPS}imge.kugou.com/a/300/b.jpg`,
    );
  });

  it("cleans QQ intro <br> tags and extra html", () => {
    expect(
      cleanQqIntro("1.榜单定义：热度前300首。<br>2.更新频率：每日更新。<br/>3.<b>说明</b>"),
    ).toBe("1.榜单定义：热度前300首。\n2.更新频率：每日更新。\n3.说明");
  });

  it("groups KG rank list with all 15 classify=1 wide cards and classify 2/5/3/4 grid sections", async () => {
    const info = [
      ...Array.from({ length: 15 }, (_, i) => ({
        rankid: 1000 + i,
        rank_cid: 2000 + i,
        rankname: `官方榜-${i + 1}`,
        classify: 1,
        update_frequency: "每天",
        play_times: 120000,
        isvol: 1,
        album_img_9: `${HTTP}imge.kugou.com/stdmusic/{size}/official_${i}.jpg`,
        banner_9: `${HTTP}imge.kugou.com/mcommon/{size}/banner_${i}.png`,
        album_cover_color: "#64613d",
        extra: { resp: { all_total: 500 } },
        songinfo: [
          { songname: "陈奕迅 - 葡萄成熟时", author: "陈奕迅", name: "葡萄成熟时" },
        ],
      })),
      { rankid: 21, rankname: "欧美榜", classify: 2, album_img_9: `${HTTP}imge.kugou.com/{size}/eu.jpg`, songinfo: [] },
      { rankid: 51, rankname: "民谣榜", classify: 5, album_img_9: `${HTTP}imge.kugou.com/{size}/folk.jpg`, songinfo: [] },
      { rankid: 31, rankname: "90后热歌榜", classify: 3, album_img_9: `${HTTP}imge.kugou.com/{size}/90s.jpg`, songinfo: [] },
      { rankid: 41, rankname: "Billboard榜", classify: 4, album_img_9: `${HTTP}imge.kugou.com/{size}/bb.jpg`, songinfo: [] },
    ];

    const service = createRankingService(
      createMockTransport({
        requestKg: async <T>() => ({ status: 1, errcode: 0, data: { info } } as T),
      }),
    );

    const hub = await service.getRankingHub("kg");
    expect(hub.source).toBe("kg");
    expect(hub.sections.map((s) => [s.key, s.displayMode, s.items.length])).toEqual([
      ["kg_official", "wide", 15],
      ["kg_region", "grid", 1],
      ["kg_genre", "grid", 1],
      ["kg_feature", "grid", 1],
      ["kg_global", "grid", 1],
    ]);
    expect(hub.sections[0].items[0].coverUrl).toBe(
      `${HTTPS}imge.kugou.com/stdmusic/240/official_0.jpg`,
    );
    expect(hub.sections[0].items[0].cardCoverUrl).toBe(
      `${HTTPS}imge.kugou.com/mcommon/400/banner_0.png`,
    );
    expect(hub.sections[0].items[0].supportsVol).toBe(true);
    expect(hub.sections[0].items[0].secondaryId).toBe(2000);
    expect(hub.sections[0].items[0].previewTracks[0]).toEqual({
      rank: 1,
      title: "葡萄成熟时",
      artist: "陈奕迅",
    });
  });

  it("uses KG business.sort strictly even when rank numbers skip", async () => {
    const service = createRankingService(
      createMockTransport({
        requestKg: async <T>() =>
          ({
            status: 1,
            error_code: 0,
            data: {
              total: 500,
              songlist: [
                {
                  songname: "Song A",
                  author_name: "Artist A",
                  album_audio_id: 101,
                  album_info: {
                    album_name: "Album A",
                    sizable_cover: `${HTTP}imge.kugou.com/{size}/a.jpg`,
                  },
                  audio_info: { duration_128: 200000, hash_128: "aaa111" },
                  deprecated: { hash: "aaa111" },
                  business: { sort: 1, issue: "359", rank_id_publish_date: "2026-12-25 08:30:00" },
                },
                {
                  songname: "Song B",
                  author_name: "Artist B",
                  album_audio_id: 102,
                  album_info: {
                    album_name: "Album B",
                    sizable_cover: `${HTTP}imge.kugou.com/{size}/b.jpg`,
                  },
                  audio_info: { duration_128: 185000, hash_128: "bbb222" },
                  deprecated: { hash: "bbb222" },
                  // 跳号：下标为 1，但权威排名为 3
                  business: { sort: 3, issue: "359", rank_id_publish_date: "2026-12-25 08:30:00" },
                },
              ],
            },
          } as T),
      }),
    );

    const page = await service.getRankingDetail({
      source: "kg",
      id: "8888",
      secondaryId: 241089,
      page: 1,
      pageSize: 30,
    });
    expect(page.tracks.map((t) => t.rank)).toEqual([1, 3]);
    expect(page.tracks[0].song.cover).toBe(`${HTTPS}imge.kugou.com/400/a.jpg`);
    expect(page.tracks[0].song.id).toBe("AAA111");
    expect(page.tracks[0].song.kgMixSongId).toBe("101");
    expect(page.issueText).toBe("第359期");
    expect(page.updateText).toBe("2026-12-25");
  });

  it("returns empty array when KG /top/song returns {} for out-of-range page", async () => {
    const service = createRankingService(
      createMockTransport({
        requestKg: async <T>() => ({ status: 1, error_code: 0, total: 100, data: {} } as T),
      }),
    );

    const songs = await service.getKgNewSongs({ tab: "all", page: 99, pageSize: 30 });
    expect(songs).toEqual([]);
  });

  it("filters WY OFFICIAL group from v2 and drops H5 / id<=0 items", async () => {
    const service = createRankingService(
      createMockTransport({
        requestWy: async <T>(url: string) => {
          if (url.includes("/toplist/detail/v2")) {
            return {
              code: 200,
              data: [
                {
                  categoryCode: "OFFICIAL",
                  name: "官方榜",
                  list: [{ id: 19723756, name: "飙升榜", targetType: "PLAYLIST" }],
                },
                {
                  categoryCode: "FEATURE",
                  name: "精选榜",
                  list: [
                    { id: 0, name: "畅销榜", targetType: "H5", coverUrl: `${HTTP}p1/h5.jpg` },
                    { id: -1, name: "异常榜", targetType: "PLAYLIST", coverUrl: `${HTTP}p1/bad.jpg` },
                    {
                      id: 6723173524,
                      name: "网络热歌榜",
                      targetType: "PLAYLIST",
                      coverUrl: `${HTTP}p1/hot.jpg`,
                      updateFrequency: "每日更新",
                    },
                  ],
                },
              ],
            } as T;
          }
          if (url.includes("/toplist/detail")) {
            return {
              code: 200,
              list: [1, 2, 3, 4, 5].map((n) => ({
                id: 100 + n,
                name: `官方${n}`,
                updateFrequency: "每日更新",
                playCount: 500000,
                trackCount: 100,
                coverImgUrl: `${HTTP}p1/${n}.jpg`,
                tracks: [{ first: `Track ${n}`, second: `Singer ${n}` }],
              })),
              artistToplist: { updateFrequency: "每天更新" },
            } as T;
          }
          if (url.includes("/toplist/artist")) {
            return {
              code: 200,
              list: {
                artists: [{ id: 3684, name: "林俊杰", picUrl: `${HTTP}p1/jj.jpg`, score: 63722982 }],
              },
            } as T;
          }
          if (url.includes("/top/album")) {
            return {
              code: 200,
              weekData: [{ id: 99, name: "New Album", artist: { name: "Doggie" }, picUrl: `${HTTP}p1/al.jpg` }],
            } as T;
          }
          return { code: 200 } as T;
        },
      }),
    );

    const hub = await service.getRankingHub("wy");
    expect(hub.sections.map((s) => s.key)).toEqual(["wy_official", "wy_feature", "wy_more_all"]);
    expect(hub.sections[0].items).toHaveLength(4);
    expect(hub.sections[1].items.map((i) => i.id)).toEqual(["6723173524"]);
    expect(hub.sections[2].items.map((i) => i.id)).toEqual(["105"]);
    const artists = await service.getWyRankingArtists();
    expect(artists[0].name).toBe("林俊杰");
    const albums = await service.getWyNewAlbums();
    expect(albums[0].name).toBe("New Album");
  });

  it("returns WY /top/list all tracks at once with hasMore: false", async () => {
    const service = createRankingService(
      createMockTransport({
        requestWy: async <T>() =>
          ({
            code: 200,
            playlist: {
              id: 19723756,
              name: "飙升榜",
              updateTime: 1798179595391,
              playCount: 6546454528,
              coverImgUrl: `${HTTPS}p1/soar.jpg`,
              description: "说明文本",
              tracks: [
                {
                  id: 1001,
                  name: "Song 1",
                  ar: [{ id: 1, name: "Artist 1" }],
                  al: { id: 10, name: "Album 1", picUrl: `${HTTP}p1/al1.jpg` },
                  dt: 241562,
                },
                {
                  id: 1002,
                  name: "Song 2",
                  ar: [{ id: 2, name: "Artist 2" }],
                  al: { id: 20, name: "Album 2", picUrl: `${HTTP}p1/al2.jpg` },
                  dt: 198000,
                },
              ],
            },
          } as T),
      }),
    );

    const detail = await service.getRankingDetail({ source: "wy", id: "19723756" });
    expect(detail.total).toBe(2);
    expect(detail.hasMore).toBe(false);
    expect(detail.tracks.map((t) => [t.rank, t.song.id, t.song.duration])).toEqual([
      [1, "1001", 241562],
      [2, "1002", 198000],
    ]);
  });

  it("filters QQ charts with all id===0 preview songs and MV charts, and maps detail correctly", async () => {
    const requestedUrls: string[] = [];
    const service = createRankingService(
      createMockTransport({
        getQqBaseUrl: async () => `${HTTPS}ms.local/qq`,
        requestQq: async <T>(url: string) => {
          requestedUrls.push(url);
          if (url.includes("/top/get_category")) {
            return {
              code: 0,
              data: {
                group: [
                  {
                    id: 0,
                    name: "巅峰榜",
                    toplist: [
                      {
                        id: 26,
                        name: "热歌榜",
                        period: "2026-12-25",
                        listen_num: 19200000,
                        total_num: 300,
                        front_pic_url: `${HTTP}y.gtimg.cn/front.jpg`,
                        head_pic_url: `${HTTP}y.gtimg.cn/head.jpg`,
                        intro: "第一行<br>第二行",
                        songs: [{ rank: 1, id: 1251167, name: "葡萄成熟时", singer_name: "陈奕迅" }],
                      },
                      {
                        id: 506,
                        name: "Global-K Chart",
                        songs: [{ rank: 1, id: 0, name: "Invalid Song", singer_name: "Nobody" }],
                      },
                      {
                        id: 201,
                        name: "MV榜",
                        songs: [{ rank: 1, id: 999, name: "Some MV", singer_name: "Singer" }],
                      },
                    ],
                  },
                  {
                    id: 2,
                    name: "特色榜",
                    toplist: [
                      {
                        id: 100,
                        name: "特色榜A",
                        songs: [{ rank: 1, id: 555, name: "Good Song", singer_name: "Good" }],
                      },
                    ],
                  },
                ],
              },
            } as T;
          }
          return {
            code: 0,
            data: {
              info: {
                title_detail: "热歌榜 第359天",
                period: "2026-12-25",
                total_num: 300,
                listen_num: 19200000,
                intro: "定义<br>更新频率",
              },
              songs: [
                {
                  id: 1251167,
                  mid: "0029Zemv0kR1ur",
                  name: "葡萄成熟时",
                  singer: [{ id: 143, mid: "003Nz2So3XXYek", name: "陈奕迅" }],
                  album: { mid: "003J6fvc0bVJon", pmid: "003J6fvc0bVJon_5", name: "U 87" },
                  file: { media_mid: "000mVAmc4SRnnN" },
                  interval: 277,
                  type: 1,
                },
              ],
            },
          } as T;
        },
      }),
    );

    const hub = await service.getRankingHub("qq");
    // 不得出现 /qq/qq/ 重复前缀
    expect(requestedUrls[0]).toBe(`${HTTPS}ms.local/qq/top/get_category`);
    expect(hub.sections[0].displayMode).toBe("wide");
    expect(hub.sections[0].items.map((i) => i.id)).toEqual(["26"]);
    expect(hub.sections[0].items[0].intro).toBe("第一行\n第二行");
    expect(hub.sections[1].displayMode).toBe("grid");

    const detail = await service.getRankingDetail({
      source: "qq",
      id: "26",
      page: 2,
      pageSize: 30,
    });
    expect(requestedUrls[1]).toContain("/qq/top/26/detail?num=30&page=2");
    expect(detail.tracks[0].rank).toBe(31); // offset (30) + index (0) + 1
    expect(detail.tracks[0].song.duration).toBe(277000); // 277s -> 277000ms
    expect(detail.tracks[0].song.cover).toBe(
      `${HTTPS}y.gtimg.cn/music/photo_new/T002R300x300M000003J6fvc0bVJon_5.jpg`,
    );
    expect(detail.intro).toBe("定义\n更新频率");
    expect(detail.hasMore).toBe(true);
  });

  it("maps WY new albums catalog with week/month dedup and fallback to albums", async () => {
    const mapped = mapWyNewAlbumsCatalog({
      weekData: [
        {
          id: 10,
          name: "Week Album A",
          artist: { name: "Singer A" },
          picUrl: `${HTTP}p1/a.jpg`,
          areaId: 7,
          publishTime: 1700000000000,
          type: "专辑",
        },
        {
          id: 10,
          name: "Week Album A Dup",
          artist: { name: "Singer A" },
          picUrl: `${HTTP}p1/a2.jpg`,
        },
      ],
      monthData: [
        {
          id: 10,
          name: "Month Dup With Week",
          artist: { name: "Singer A" },
          picUrl: `${HTTP}p1/a3.jpg`,
        },
        {
          id: 20,
          name: "Month Album B",
          artists: [{ name: "Singer B1" }, { name: "Singer B2" }],
          blurPicUrl: `${HTTP}p1/b.jpg`,
          areaId: 96,
          publishTime: 1699900000000,
          type: "Single",
        },
        {
          id: 20,
          name: "Month Album B Dup",
          artist: { name: "Singer B" },
          picUrl: `${HTTP}p1/b2.jpg`,
        },
      ],
    });
    expect(mapped.weekAlbums).toEqual([
      {
        id: "10",
        name: "Week Album A",
        artist: "Singer A",
        coverUrl: `${HTTPS}p1/a.jpg`,
        areaId: 7,
        publishTime: 1700000000000,
        albumType: "专辑",
      },
    ]);
    expect(mapped.monthAlbums).toEqual([
      {
        id: "20",
        name: "Month Album B",
        artist: "Singer B1 / Singer B2",
        coverUrl: `${HTTPS}p1/b.jpg`,
        areaId: 96,
        publishTime: 1699900000000,
        albumType: "Single",
      },
    ]);

    const fallbackMapped = mapWyNewAlbumsCatalog({
      albums: [
        { id: 30, name: "Fallback Album", artist: { name: "Singer C" }, picUrl: `${HTTP}p1/c.jpg`, areaId: 8 },
      ],
    });
    expect(fallbackMapped.weekAlbums.map((a) => a.id)).toEqual(["30"]);
    expect(fallbackMapped.monthAlbums).toEqual([]);

    const service = createRankingService(
      createMockTransport({
        requestWy: async <T>() =>
          ({
            code: 200,
            weekData: [{ id: 10, name: "W1", artist: { name: "A" }, picUrl: `${HTTP}p1/w1.jpg`, areaId: 7 }],
            monthData: [{ id: 20, name: "M1", artist: { name: "B" }, picUrl: `${HTTP}p1/m1.jpg`, areaId: 16 }],
          } as T),
      }),
    );
    const catalog = await service.getWyNewAlbumsCatalog();
    expect(catalog.weekAlbums.map((a) => a.id)).toEqual(["10"]);
    expect(catalog.monthAlbums.map((a) => a.id)).toEqual(["20"]);
  });

  it("resolves ranking detail cache tier consistently across sources", () => {
    expect(resolveRankingDetailCacheOperation("kg", "实时更新", 60, true)).toBe("rankingSlow");
    expect(resolveRankingDetailCacheOperation("kg", "每日更新", 600, false)).toBe("rankingFast");
    expect(resolveRankingDetailCacheOperation("kg", "实时更新", 1800, false)).toBe("rankingMedium");
    expect(resolveRankingDetailCacheOperation("wy", "刚刚更新")).toBe("rankingFast");
    expect(resolveRankingDetailCacheOperation("kg", "每小时更新")).toBe("rankingMedium");
    expect(resolveRankingDetailCacheOperation("kg", "更新50首")).toBe("rankingFast");
    expect(resolveRankingDetailCacheOperation("wy", "12:00更新")).toBe("rankingMedium");
    expect(resolveRankingDetailCacheOperation("qq", "2026-12-25")).toBe("rankingSlow");
    expect(resolveRankingDetailCacheOperation("wy", "每周五更新")).toBe("rankingSlow");
    expect(resolveRankingDetailCacheOperation("wy", "")).toBe("rankingFast");
    expect(resolveRankingDetailCacheOperation("qq", "")).toBe("rankingMedium");
  });

  it("caches ranking endpoints with 5m/20m/60m tiers, expires properly, and bypasses on forceRefresh", async () => {
    let nowMs = 1_700_000_000_000;
    const cache = new PublicRequestCache(() => ":memory:", () => nowMs);
    let hubCalls = 0;
    let fastCalls = 0;
    let slowCalls = 0;

    const service = createRankingService(
      createMockTransport({
        now: () => nowMs,
        cache,
        requestKg: async <T>(url: string) => {
          if (url.includes("/rank/list")) {
            hubCalls += 1;
            return {
              status: 1,
              errcode: 0,
              data: {
                info: [{ rankid: 1, rankname: "热歌榜", classify: 1, new_cycle: 3600 }],
              },
            } as T;
          }
          if (url.includes("/top/song")) {
            fastCalls += 1;
            return {
              status: 1,
              error_code: 0,
              data: [
                {
                  songname: "Fast Song",
                  author_name: "Artist",
                  deprecated: { hash: "FAST1" },
                },
              ],
            } as T;
          }
          if (url.includes("/rank/vol")) {
            slowCalls += 1;
            return {
              status: 1,
              error_code: 0,
              data: {
                info: [{ year: 2026, vols: [{ volid: 100, volname: "第100期", voltime: "2026-12-20" }] }],
              },
            } as T;
          }
          return { status: 1, error_code: 0, data: {} } as T;
        },
      }),
    );

    // 初始加载：3 个档位各请求 1 次
    const hub = await service.getRankingHub("kg");
    expect(hub.sections[0].items[0].updateCycleSec).toBe(3600);
    await service.getKgNewSongs({ tab: "all", page: 1, pageSize: 12 });
    await service.getKgRankingVols({ rankId: "1" });
    expect([hubCalls, fastCalls, slowCalls]).toEqual([1, 1, 1]);

    // 5 分钟以内：全部命中缓存
    nowMs += publicCacheTtl.rankingFast - 1;
    await service.getRankingHub("kg");
    await service.getKgNewSongs({ tab: "all", page: 1, pageSize: 12 });
    await service.getKgRankingVols({ rankId: "1" });
    expect([hubCalls, fastCalls, slowCalls]).toEqual([1, 1, 1]);

    // 超过 5 分钟：仅 fast 失效重拉
    nowMs += 2;
    await service.getRankingHub("kg");
    await service.getKgNewSongs({ tab: "all", page: 1, pageSize: 12 });
    await service.getKgRankingVols({ rankId: "1" });
    expect([hubCalls, fastCalls, slowCalls]).toEqual([1, 2, 1]);

    // 超过 20 分钟：medium 失效重拉，slow 仍命中
    nowMs += publicCacheTtl.rankingMedium - publicCacheTtl.rankingFast;
    await service.getRankingHub("kg");
    await service.getKgRankingVols({ rankId: "1" });
    expect([hubCalls, fastCalls, slowCalls]).toEqual([2, 2, 1]);

    // 超过 60 分钟：slow 失效重拉
    nowMs += publicCacheTtl.rankingSlow - publicCacheTtl.rankingMedium;
    await service.getKgRankingVols({ rankId: "1" });
    expect([hubCalls, fastCalls, slowCalls]).toEqual([2, 2, 2]);

    // forceRefresh 穿透缓存
    await service.getRankingHub("kg", true);
    await service.getKgNewSongs({ tab: "all", page: 1, pageSize: 12, forceRefresh: true });
    await service.getKgRankingVols({ rankId: "1", forceRefresh: true });
    expect([hubCalls, fastCalls, slowCalls]).toEqual([3, 3, 3]);
  });
});
