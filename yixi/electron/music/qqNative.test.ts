import { describe, expect, it } from "vitest";
import { loadQqPlaylistPages, mapQqSearchTrack } from "./qqSearchAdapter";
import { normalizeQqLyricXml } from "./qqLyricXml";
import { parseQQStructured } from "../../src/utils/common/QQLyricParser";
import { parsePlaybackWordLyrics, type PlaybackLyricParser } from "../../src/utils/common/playbackLyricParser";
import { getAllowedPlaybackOptions, getVisibleQualityOptions } from "../../src/musicQuality/musicQualityPolicy";
const song = (mid: string) => ({ mid, name: mid, id: 12, type: 0, file: { media_mid: "MEDIA123" }, album: { mid: "ALBUM123" }, interval: 2 });

describe("QQ native protocol", () => {
  it("maps playback metadata and duration", () => {
    expect(mapQqSearchTrack(song("MID123"))).toMatchObject({ id: "MID123", durationMs: 2000, musicServiceExtra: { songmid: "MID123", song_id: "12", media_mid: "MEDIA123", song_type: "0", album_mid: "ALBUM123" } });
  });
  it("loads complete pages with a stable batch size", async () => {
    const calls: number[][] = [];
    const result = await loadQqPlaylistPages("123", async (page, size) => {
      calls.push([page,size]); return { info: {title:"歌单",songnum:101}, total:101, songs:page===1?Array.from({length:100},(_,i)=>song("MID"+i)):[song("MID100")], hasmore:page===1?1:0 };
    });
    expect(calls).toEqual([[1,100],[2,100]]);
    expect(result.songs).toHaveLength(101);
  });
  it("rejects repeated and incomplete pages", async () => {
    await expect(loadQqPlaylistPages("123",async()=>({songs:[song("MID123")],total:2,hasmore:1}))).rejects.toThrow("重复");
    await expect(loadQqPlaylistPages("123",async()=>({songs:[song("MID123")],total:2,hasmore:0}))).rejects.toThrow("未完整");
  });
  it("decodes XML attribute entities, rejects DTD, keeps separate tracks", async () => {
    const original = await normalizeQqLyricXml('<?xml version="1.0"?><QrcInfos><Lyric_1 LyricContent="[1000,400]A&amp;B(1000,400)&#10;[2000,200]C(2000,200)"/></QrcInfos>');
    expect(original).toContain("A&B");
    expect(parseQQStructured({format:"qrc",original,romanization:"",translation:"[00:01.000]translated"}).tlyric).toBe("[00:01.000]translated");
    expect(await normalizeQqLyricXml('<!DOCTYPE root [<!ENTITY x SYSTEM "file:///test">]><root/>')).toBe("");
  });
  it("reparses a mislabeled line payload with the selected word parser", () => {
    const cases: Array<[Exclude<PlaybackLyricParser, "default">, string]> = [
      ["kg", "[1000,600]<0,200,0>A<200,400,0>B"],
      ["wy", "[1000,600](1000,200,0)A(1200,400,0)B"],
      ["qq", "[1000,600]A(1000,200)B(1200,400)"],
    ];
    for (const [parser, text] of cases) {
      const [line] = parsePlaybackWordLyrics(parser, "", text, false);
      expect(line.words.map(word => [word.word, word.startTime])).toEqual([["A", 1000], ["B", 1200]]);
    }
    expect(parsePlaybackWordLyrics("qq", "", cases[0][1], false)).toEqual([]);
    expect(parsePlaybackWordLyrics("qq", "", "[00:01.000]Plain LRC", false)).toEqual([]);
  });
  it("keeps default standard and accepts the configured 17 QQ tiers without enabling absent tiers", () => {
    const keys = ["aac_48","aac_96","ogg_96","standard","aac_192","ogg_192","high","ogg_320","ultra","lossless","master","dts_x","atmos","atmos_51","atmos_71","dolby","nac"];
    const bootstrap = { musicSources: { qualities: { qq: keys.map((value,rank)=>({key:"qq:"+value,value,label:value,rank:rank<11?rank:-1,downloadable:true})) } } };
    expect(getAllowedPlaybackOptions("qq","vip")).toHaveLength(1);
    expect(getAllowedPlaybackOptions("qq","vip",bootstrap)).toHaveLength(17);
    expect(getVisibleQualityOptions("qq","account",bootstrap,false).filter(v=>v.enabled)).toHaveLength(1);
  });
});
