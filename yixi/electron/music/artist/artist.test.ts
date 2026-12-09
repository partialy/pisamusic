import { describe, expect, it, vi } from "vitest";
import {
  buildArtistPage,
  checkArtistEnvelope,
  extractKgHonours,
  extractQqDescBiography,
  extractQqWikiHonours,
  mapArtistAlbum,
  mapArtistAlbumDetail,
  mapArtistDetail,
  mapArtistSong,
  mapArtistSummary,
  parseCursor,
  parseQqWikiXmlSafe,
  qqAvatarUrl,
} from "./artistMappers";
import {
  filterExactHomonyms,
  resolveArtistsFromSong,
  resolveCrossSourceSwitch,
  splitArtistNamesForFallback,
  type ArtistResolutionDeps,
} from "./artistResolver";
import {
  createArtistRef,
  isArtistSource,
  isValidArtistId,
  normalizeArtistName,
  sanitizeArtistRefs,
  type ArtistDetail,
  type ArtistSummary,
} from "../../../src/types/artist";

const HTTP = "http" + "://";
const HTTPS = "https" + "://";
const HOST = "media.invalid";

describe("artist domain validation & normalization", () => {
  it("strictly restricts sources to KG / WY / QQ and rejects SODA or trial sources", () => {
    expect(isArtistSource("kg")).toBe(true);
    expect(isArtistSource("wy")).toBe(true);
    expect(isArtistSource("qq")).toBe(true);
    expect(isArtistSource("soda")).toBe(false);
    expect(isArtistSource("kw")).toBe(false);
    expect(isArtistSource("cloud")).toBe(false);
    expect(isArtistSource("local")).toBe(false);
  });

  it("validates per-source artist IDs properly", () => {
    expect(isValidArtistId("kg", "3520")).toBe(true);
    expect(isValidArtistId("kg", "0")).toBe(false);
    expect(isValidArtistId("wy", "6452")).toBe(true);
    expect(isValidArtistId("wy", "abc")).toBe(false);
    expect(isValidArtistId("qq", "0025NhlN2yWrP4")).toBe(true);
    expect(isValidArtistId("qq", "4558")).toBe(false);
    expect(createArtistRef("soda", "123", "Test")).toBeNull();
  });

  it("sanitizes song artists keeping only valid same-source unique refs", () => {
    const refs = sanitizeArtistRefs("wy", [
      { source: "wy", id: "6452", name: "周杰伦" },
      { source: "wy", id: "6452", name: "周杰伦重复" },
      { source: "kg", id: "3520", name: "跨源应过滤" },
      { source: "wy", id: "0", name: "非法ID" },
      { source: "wy", id: "5781", name: "薛之谦" },
    ]);
    expect(refs).toEqual([
      { source: "wy", id: "6452", name: "周杰伦" },
      { source: "wy", id: "5781", name: "薛之谦" },
    ]);
  });

  it("normalizes artist names with NFKC, whitespace collapse, and lowercase", () => {
    expect(normalizeArtistName("  Ｊａｙ   Chou  ")).toBe("jay chou");
  });
});

describe("KG / WY / QQ artist mappers", () => {
  it("checks platform envelopes and unwraps success wrapper", () => {
    expect(checkArtistEnvelope("kg", { status: 1, error_code: 0, data: {} })).toEqual({
      status: 1,
      error_code: 0,
      data: {},
    });
    expect(checkArtistEnvelope("wy", { code: 200, data: {} })).toEqual({
      code: 200,
      data: {},
    });
    expect(checkArtistEnvelope("qq", { code: 0, msg: "ok", data: {} })).toEqual({
      code: 0,
      msg: "ok",
      data: {},
    });
    expect(() => checkArtistEnvelope("kg", { status: 0, error_code: 20010 })).toThrow();
    expect(() => checkArtistEnvelope("wy", { code: 400 })).toThrow();
    expect(() => checkArtistEnvelope("qq", { code: -1, msg: "bad" })).toThrow();
  });

  it("maps KG / WY / QQ artist summaries and strips highlight tags", () => {
    const kg = mapArtistSummary("kg", {
      AuthorId: 3520,
      AuthorName: "<em>周杰伦</em>",
      Avatar: `${HTTP}${HOST}/kg-a.jpg`,
      FansNum: 26048946,
      AudioCount: 1905,
      AlbumCount: 49,
      Heat: 24329517,
    });
    expect(kg).toMatchObject({
      ref: {
        source: "kg",
        id: "3520",
        name: "周杰伦",
        avatarUrl: `${HTTPS}${HOST}/kg-a.jpg`,
      },
      stats: { fanCount: 26048946, songCount: 1905, albumCount: 49 },
      heat: 24329517,
    });

    const wy = mapArtistSummary("wy", {
      id: 6452,
      name: "周杰伦",
      picUrl: `${HTTP}${HOST}/wy-a.jpg`,
      alias: ["Jay Chou", "周董"],
      musicSize: 591,
      albumSize: 46,
    });
    expect(wy).toMatchObject({
      ref: { source: "wy", id: "6452", name: "周杰伦", avatarUrl: `${HTTPS}${HOST}/wy-a.jpg` },
      aliases: ["Jay Chou", "周董"],
      stats: { songCount: 591, albumCount: 46, fanCount: null },
    });

    const qq = mapArtistSummary("qq", {
      id: 4558,
      mid: "0025NhlN2yWrP4",
      name: "周杰伦",
      pic: "",
      song_num: 1012,
      album_num: 43,
    });
    expect(qq?.ref.avatarUrl).toBe(qqAvatarUrl("0025NhlN2yWrP4"));
    expect(qq?.stats).toEqual({ songCount: 1012, albumCount: 43, fanCount: null });
  });

  it("maps KG / WY / QQ artist details with accurate platform capabilities", () => {
    const kgDetail = mapArtistDetail("kg", "3520", {
      status: 1,
      error_code: 0,
      data: {
        author_id: "3520",
        author_name: "周杰伦",
        sizable_avatar: `${HTTP}${HOST}/{size}/a.jpg`,
        birthday: "1979-01-18",
        fansnums: 26048948,
        song_count: 1905,
        album_count: 49,
        intro: "简介",
        long_intro: [{ title: "演艺经历", content: "内容" }],
      },
    });
    expect(kgDetail.capabilities).toEqual({ roles: ["sing"], honours: true, similar: false });
    expect(kgDetail.sections).toEqual([{ title: "演艺经历", text: "内容" }]);

    const wyDetail = mapArtistDetail("wy", "6452", {
      code: 200,
      data: {
        artist: {
          id: 6452,
          name: "周杰伦",
          avatar: `${HTTP}${HOST}/wy-avatar.jpg`,
          cover: `${HTTP}${HOST}/wy-cover.jpg`,
          briefDesc: "网易简介",
          musicSize: 591,
          albumSize: 49,
        },
      },
    });
    expect(wyDetail.capabilities).toEqual({ roles: ["sing"], honours: false, similar: true });
    expect(wyDetail.intro).toBe("网易简介");

    const qqAvatar = `${HTTPS}${HOST}/qq-avatar.jpg`;
    const qqDetail = mapArtistDetail("qq", "0025NhlN2yWrP4", {
      code: 0,
      data: {
        singer: { id: 4558, mid: "0025NhlN2yWrP4", name: "周杰伦", singer_pic: "" },
        base_info: {
          avatar: qqAvatar,
          background_image: `${HTTP}${HOST}/qq-bg.jpg`,
        },
      },
    });
    expect(qqDetail.capabilities).toEqual({ roles: ["sing"], honours: true, similar: true });
    expect(qqDetail.summary.ref.avatarUrl).toBe(qqAvatar);
  });

  it("maps KG audios_new, WY songs, and QQ songs retaining same-source artist IDs", () => {
    const kgSong = mapArtistSong("kg", {
      audio_name: "发如雪",
      author_name: "周杰伦",
      album_audio_id: 32029513,
      authors: [{ base: { author_id: 3520, author_name: "周杰伦" } }],
      audio_info: {
        hash: "1F7E7659B9FFF4FB6F71562A61BBC25F",
        hash_flac: "ED63BDB17B06B6F31ACDD7A18A0C0503",
        timelength: 299284,
      },
      album_info: {
        album_name: "十一月的萧邦",
        cover: `${HTTP}${HOST}/stdmusic/{size}/cover.jpg`,
      },
    });
    expect(kgSong).toMatchObject({
      id: "1F7E7659B9FFF4FB6F71562A61BBC25F",
      source: "kg",
      name: "发如雪",
      singer: "周杰伦",
      album: "十一月的萧邦",
      kgMixSongId: "32029513",
      artists: [{ source: "kg", id: "3520", name: "周杰伦" }],
    });

    const wySong = mapArtistSong("wy", {
      id: 186016,
      name: "晴天",
      ar: [{ id: 6452, name: "周杰伦" }],
      al: { id: 18905, name: "叶惠美", picUrl: `${HTTP}${HOST}/p.jpg` },
      dt: 269000,
      fee: 1,
    });
    expect(wySong?.artists).toEqual([{ source: "wy", id: "6452", name: "周杰伦" }]);
    expect(wySong?.vip).toBe(true);

    const qqSong = mapArtistSong("qq", {
      id: 97773,
      mid: "0039MnYb0qxYhV",
      name: "晴天",
      interval: 269,
      singer: [{ id: 4558, mid: "0025NhlN2yWrP4", name: "周杰伦" }],
      album: { mid: "000MkMni19ClKG", name: "叶惠美" },
      file: { media_mid: "0039MnYb0qxYhV" },
    });
    expect(qqSong?.artists).toEqual([{ source: "qq", id: "0025NhlN2yWrP4", name: "周杰伦" }]);
    expect(qqSong?.musicServiceExtra?.album_mid).toBe("000MkMni19ClKG");
  });

  it("maps albums, album detail, honours, and pagination cursors", () => {
    const wyAlbum = mapArtistAlbum("wy", {
      id: 403900711,
      name: "太阳之子",
      picUrl: `${HTTPS}${HOST}/a.jpg`,
      publishTime: 1774409488576,
      size: 13,
      artists: [{ id: 6452, name: "周杰伦" }],
    });
    expect(wyAlbum).toMatchObject({
      source: "wy",
      id: "403900711",
      title: "太阳之子",
      trackCount: 13,
      releaseDate: "2026-03-25",
    });

    const qqAlbumDetail = mapArtistAlbumDetail("qq", "0041WVfh2vtlJE", {
      code: 0,
      data: {
        album: {
          mid: "0041WVfh2vtlJE",
          name: "太阳之子",
          time_public: "2026-03-25",
          desc: "专辑简介",
        },
        singers: [{ mid: "0025NhlN2yWrP4", name: "周杰伦" }],
      },
    });
    expect(qqAlbumDetail.album.artists).toEqual([
      {
        source: "qq",
        id: "0025NhlN2yWrP4",
        name: "周杰伦",
        avatarUrl: qqAvatarUrl("0025NhlN2yWrP4"),
      },
    ]);
    expect(qqAlbumDetail.description).toBe("专辑简介");

    expect(
      extractKgHonours({
        data: { info_list: [{ media_name: "太阳之子" }, { media_name: "太阳之子" }] },
      }),
    ).toEqual(["太阳之子"]);
    expect(
      extractQqWikiHonours({
        data: {
          introduction_tab: [
            { ArtistAchievementList: [{ Awards: [{ Title: "第34届金曲奖" }] }] },
          ],
        },
      }),
    ).toEqual(["第34届金曲奖"]);

    expect(parseCursor("wy", null)).toBe(0);
    expect(parseCursor("kg", null)).toBe(1);
    const wyPage = buildArtistPage("wy", 0, 30, 30, 100, ["a", "b"], true);
    expect(wyPage.nextKey).toBe("30");
  });

  it("safely parses QQ XML biography and strictly rejects DTD / ENTITY", () => {
    const validXml = "<info><id>4558</id><desc><![CDATA[周杰伦简介正文]]></desc></info>";
    expect(parseQqWikiXmlSafe(validXml)).toBe("周杰伦简介正文");

    const dtdPayload =
      '<!DOCTYPE foo [<!ENTITY xxe SYSTEM "file:///etc/passwd">]><info><desc>&xxe;</desc></info>';
    expect(() => parseQqWikiXmlSafe(dtdPayload)).toThrow(/DTD\/ENTITY/);

    const entityPayload = "<!ENTITY bomb 'lol'><info><desc>test</desc></info>";
    expect(() => parseQqWikiXmlSafe(entityPayload)).toThrow(/DTD\/ENTITY/);

    const bio = extractQqDescBiography(
      {
        data: {
          singer_list: [
            {
              basic_info: { mid: "0025NhlN2yWrP4" },
              ex_info: { foreign_name: "Jay Chou", birthday: "1979-01-18", desc: "回退简介" },
              wiki: dtdPayload,
            },
          ],
        },
      },
      "0025NhlN2yWrP4",
    );
    expect(bio.summary).toBe("回退简介");
    expect(bio.attributes).toEqual([
      { label: "外文名", value: "Jay Chou" },
      { label: "生日", value: "1979-01-18" },
    ]);
  });
});

describe("homonym disambiguation & song artist resolution", () => {
  const makeSummary = (
    source: "kg" | "wy" | "qq",
    id: string,
    name: string,
    opts?: { heat?: number; fanCount?: number },
  ): ArtistSummary => ({
    ref: { source, id, name },
    aliases: [],
    stats: { fanCount: opts?.fanCount ?? null },
    heat: opts?.heat ?? null,
  });

  const makeDetail = (summary: ArtistSummary): ArtistDetail => ({
    summary,
    sections: [],
    capabilities: { roles: ["sing"], honours: false, similar: false },
  });

  it("filters exact homonyms only and sorts by same-source heat / fanCount stably", () => {
    const list = [
      makeSummary("wy", "101", "林俊杰翻唱", { fanCount: 999999 }),
      makeSummary("wy", "102", "林俊杰", { fanCount: 500 }),
      makeSummary("wy", "103", "  林俊杰 ", { fanCount: 8000000 }),
      makeSummary("wy", "104", "林俊杰", { fanCount: 500 }),
    ];
    const filtered = filterExactHomonyms("wy", "林俊杰", list);
    expect(filtered.map((item) => item.ref.id)).toEqual(["103", "102", "104"]);
  });

  it("returns no_exact_match without jumping to approximate results when cross-source switching", async () => {
    const getArtistDetail = vi.fn();
    const deps: ArtistResolutionDeps = {
      isSourceAvailable: () => true,
      searchExactSource: async () => [makeSummary("wy", "999", "周杰伦(Live)", { fanCount: 1000 })],
      getArtistDetail,
    };
    const result = await resolveCrossSourceSwitch("wy", "周杰伦", deps);
    expect(result).toEqual({
      matched: false,
      candidates: [],
      reason: "no_exact_match",
    });
    expect(getArtistDetail).not.toHaveBeenCalled();
  });

  it("opens highest-heat homonym and returns all exact candidates when switching source", async () => {
    const top = makeSummary("wy", "6452", "周杰伦", { fanCount: 19000000 });
    const dup = makeSummary("wy", "9999", "周杰伦", { fanCount: 120 });
    const deps: ArtistResolutionDeps = {
      isSourceAvailable: () => true,
      searchExactSource: async () => [dup, top],
      getArtistDetail: async (_source, id) => makeDetail(id === "6452" ? top : dup),
    };
    const result = await resolveCrossSourceSwitch("wy", "周杰伦", deps);
    expect(result.matched).toBe(true);
    expect(result.detail?.summary.ref.id).toBe("6452");
    expect(result.candidates.map((c) => c.ref.id)).toEqual(["6452", "9999"]);
  });

  it("preserves band/group names before splitting and skips network if song already has valid artists", async () => {
    expect(splitArtistNamesForFallback("周杰伦 / 费玉清、周杰伦")).toEqual(["周杰伦", "费玉清"]);

    const searchExactSource = vi.fn(async (_source, kw: string) => {
      if (kw === "A / B") return [makeSummary("kg", "888", "A / B")];
      return [];
    });
    const deps: ArtistResolutionDeps = {
      isSourceAvailable: () => true,
      searchExactSource,
      getArtistDetail: async () => {
        throw new Error("should not call");
      },
    };

    const direct = await resolveArtistsFromSong(
      {
        source: "kg",
        id: "hash1",
        singer: "周杰伦",
        artists: [{ source: "kg", id: "3520", name: "周杰伦" }],
      },
      deps,
    );
    expect(direct).toEqual([{ source: "kg", id: "3520", name: "周杰伦" }]);
    expect(searchExactSource).not.toHaveBeenCalled();

    const band = await resolveArtistsFromSong(
      { source: "kg", id: "hash2", singer: "A / B" },
      deps,
    );
    expect(band).toEqual([{ source: "kg", id: "888", name: "A / B" }]);
    expect(searchExactSource).toHaveBeenCalledTimes(1);

    expect(
      await resolveArtistsFromSong({ source: "soda", id: "s1", singer: "周杰伦" }, deps),
    ).toEqual([]);
    expect(
      await resolveArtistsFromSong({ source: "kg", id: "pc:kg:123", singer: "周杰伦" }, deps),
    ).toEqual([]);
  });
});
