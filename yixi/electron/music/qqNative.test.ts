import { describe, expect, it } from "vitest";
import { loadQqPlaylistPages, mapQqSearchTrack } from "./qqSearchAdapter";
import { normalizeQqLyricXml } from "./qqLyricXml";
import { parseQQStructured } from "../../src/utils/common/QQLyricParser";
import { parsePlaybackWordLyrics, type PlaybackLyricParser } from "../../src/utils/common/playbackLyricParser";
import { getAllowedPlaybackOptions, getVisibleQualityOptions } from "../../src/musicQuality/musicQualityPolicy";
import { mapComments, mapQqCommentPage, mapQqNativeCommentPage } from "./songCommentMappers";
import { isByThreadOwner, isReplyToThreadOwner, parseReplyContent, resolveReplyNames, sortRepliesByLikes } from "../../src/utils/commentFormatter";
const song = (mid: string) => ({ mid, name: mid, id: 12, type: 0, file: { media_mid: "MEDIA123" }, album: { mid: "ALBUM123" }, interval: 2 });

describe("song comments", () => {
  it("ranks replies across pages by likes and keeps loading order for ties", () => {
    const loaded = mapComments([
      { commentId: 100, likedCount: 8 }, { commentId: 101, likedCount: 2 },
      { commentId: 102, likedCount: 8 }, { commentId: 103, likedCount: 15 },
    ], false, false);
    expect(sortRepliesByLikes(loaded).map(({ id }) => id)).toEqual(["103", "100", "102", "101"]);
    expect(loaded.map(({ id }) => id)).toEqual(["100", "101", "102", "103"]);
  });

  it("matches a WY thread owner by IDs when names change or collide", () => {
    const [parent] = mapComments([{ commentId: 100, user: { userId: 101, nickname: "新昵称" } }], false, true);
    const [reply] = mapComments([{ commentId: 102, user: { userId: 103, nickname: "新昵称" }, content: "同意",
      beReplied: [{ beRepliedCommentId: 100, user: { userId: 101, nickname: "旧昵称" } }] }], false, false);
    expect(isByThreadOwner(reply, parent)).toBe(false);
    expect(isReplyToThreadOwner(reply, parent)).toBe(true);
    expect(parseReplyContent(reply.content, isReplyToThreadOwner(reply, parent), reply.replyTo)).toEqual({ body: "同意", replyTo: null });
    expect(isByThreadOwner({ ...reply, authorId: "101", author: "旧昵称" }, parent)).toBe(true);
    const other = { ...reply, id: "105", authorId: "106", replyToCommentId: "104", replyToAuthorId: "103", replyTo: "旧昵称" };
    expect(isReplyToThreadOwner(other, parent)).toBe(false);
    expect(resolveReplyNames([reply, other]).get(other.id)).toBe("新昵称");
    expect(resolveReplyNames([other]).get(other.id)).toBe("旧昵称");
  });

  it("distinguishes KG direct and nested replies using pid, tid and puser_id", () => {
    const [parent] = mapComments([{ id: 100, user_id: 101, user_name: "新昵称" }], true, true);
    const [direct, nested] = mapComments([
      { id: 102, tid: 100, pid: 0, puser_id: "101", user_id: 103, user_name: "新昵称", content: "同意//@旧楼主:原评论" },
      { id: 104, tid: 100, pid: 102, puser_id: "103", user_id: 101, content: "谢谢//@旧昵称:其他人的评论" },
    ], true, false);
    expect(isReplyToThreadOwner({ ...direct, replyToAuthorId: null }, parent)).toBe(true);
    expect(parseReplyContent(direct.content, isReplyToThreadOwner(direct, parent))).toEqual({ body: "同意", replyTo: null });
    expect(isByThreadOwner(nested, parent)).toBe(true);
    const names = resolveReplyNames([nested, direct]);
    expect(parseReplyContent(nested.content, isReplyToThreadOwner(nested, parent), names.get(nested.id)))
      .toEqual({ body: "谢谢", replyTo: "新昵称" });
    expect(parseReplyContent(nested.content, false)).toEqual({ body: "谢谢", replyTo: "该用户" });
    expect(parseReplyContent("谢谢", false, null, true)).toEqual({ body: "谢谢", replyTo: "该用户" });
    expect(resolveReplyNames([direct, { ...nested, replyToAuthorId: null }]).get(nested.id)).toBe("新昵称");
    expect(resolveReplyNames([direct, { ...nested, replyToAuthorId: "105" }]).get(nested.id)).toBeUndefined();
  });

  it("uses QQ ParentComment identity when RepliedComments is missing", () => {
    const { items } = mapQqNativeCommentPage({ CommentList: { Comments: [
      { CmId: "1!target*", EncryptUin: "target-key", Nick: "新昵称" },
      { CmId: "1!reply*", Content: "收到", ParentComment: { CmId: "1!target*", EncryptUin: "target-key", Nick: "旧昵称" } },
    ] } }, undefined, true);
    expect(items[1]).toMatchObject({ replyToAuthorId: "target-key", replyToCommentId: "1!target*" });
    expect(resolveReplyNames(items).get(items[1].id)).toBe("新昵称");
  });

  it("keeps QQ's exact cursor and full total without mapping embedded replies", () => {
    const cursor = "1704087653449784065";
    const data = { has_more: 1, total: 5, total_cm_num: 40, comments: [{
      cmid: "1!root*", encrypt_uin: "owner-key", seq_no: cursor, pub_time: 1704087653, reply_cnt: 23,
      sub_comments: [{ CmId: "1!reply*", EncryptUin: "reply-key", Content: "回复正文", PubTime: 0,
        ParentComment: { CmId: "1!root*", Nick: "旧昵称" } }, { CmId: "1!other*" }],
    }] };
    const page = mapQqCommentPage(data);
    expect(page).toMatchObject({ total: 40, hasMore: true, cursor });
    expect(mapQqCommentPage(data, cursor)).toMatchObject({ hasMore: false, cursor: undefined });
    const [parent] = page.items;
    expect(parent).toMatchObject({ id: "1!root*", time: "1704087653000", replyCount: 23 });
    expect(parent).not.toHaveProperty("inlineReplies");
  });

  it("uses QQ thread targets, retains the full cursor and ends on HasMore even when totals differ", () => {
    const cursor = "1704087653449784065123";
    const row = {
      cmid: "1!reply*", encrypt_uin: "owner", seq_no: cursor, pub_time: 1704087653, content: "谢谢",
      replied_comments: [{ CmId: "1!other*", Nick: "同名", EncryptUin: "other" }],
    };
    const data = { comments: [row, row], total: 96, total_cm_num: 0, has_more: 1 };
    const page = mapQqCommentPage(data, undefined, true);
    expect(page).toMatchObject({ total: 96, hasMore: true, cursor });
    expect(page.items).toHaveLength(1);
    expect(page.items[0]).toMatchObject({
      authorId: "owner", replyTo: "同名", replyToAuthorId: "other", replyToCommentId: "1!other*", time: "1704087653000",
    });
    expect(mapQqCommentPage({ ...data, has_more: 0 }, undefined, true)).toMatchObject({ hasMore: false, cursor: undefined });
  });
});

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
