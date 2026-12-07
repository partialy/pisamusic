import { describe, expect, it } from "vitest";
import { projectPublicGatewayPayload, isPublicKgPlaylist, verifiesWyPublicPage } from "./publicGatewayPayload";

describe("public cache payload compatibility", () => {
  it("preserves KG song search display, identity and cover fields", () => {
    const song = { FileHash: "hash", MixSongID: 123, OriSongName: "song", Suffix: "", SingerName: "artist",
      AlbumName: "album", Duration: 180, Image: "https://example.test/image", PayType: 1,
      SQ: {Hash: "sq", token: "private"}, HQ: {Hash: "hq"}, cookie: "private" };
    const value = projectPublicGatewayPayload({status: 1, error_code: 0, data: {total: 1, lists: [song]}}, "kg", "songSearch") as any;
    expect(value.data.lists[0]).toMatchObject({FileHash: "hash", MixSongID: 123, OriSongName: "song", Suffix: "",
      SingerName: "artist", AlbumName: "album", Duration: 180, Image: song.Image, PayType: 1, SQ: {Hash: "sq"}, HQ: {Hash: "hq"}});
    expect(JSON.stringify(value)).not.toContain("private");
  });
  it("preserves KG public playlist page and conversion fields", () => {
    const list = {global_collection_id: "list", is_pri: 0, is_publish: 1, is_drop: 0, name: "list", pic: "cover"};
    const row = {hash: "hash", mixsongid: 1, name: "song", timelen: 180000, size: 1234, feetype: 1,
      cover: "cover", singerinfo: [{name: "artist", id: 2}], albuminfo: {name: "album", id: 3}, user_id: "private"};
    const value = projectPublicGatewayPayload({status: 1, error_code: 0, data: {begin_idx: 30, pagesize: 30, count: 61, list_info: list, songs: [row]}}, "kg", "playlistTracks") as any;
    expect(isPublicKgPlaylist(value.data.list_info, "list")).toBe(true);
    expect(value.data).toMatchObject({begin_idx: 30, pagesize: 30, count: 61});
    expect(value.data.songs[0]).toMatchObject({hash: "hash", mixsongid: 1, name: "song", timelen: 180000, size: 1234,
      feetype: 1, cover: "cover", singerinfo: [{name: "artist", id: 2}], albuminfo: {name: "album", id: 3}});
    expect(JSON.stringify(value)).not.toContain("private");
  });
  it("preserves explicit empty result proof and refuses missing WY visibility", () => {
    const value = projectPublicGatewayPayload({code: 200, result: {songCount: 0, songs: []}}, "wy", "songSearch");
    expect(value).toEqual({code: 200, result: {songCount: 0, songs: []}});
    expect(verifiesWyPublicPage({code: 200, playlist: {id: 1, privacy: 0, trackCount: 1, trackIds: [{id: 2}]}},
      {code: 200, songs: [{id: 2}]}, "1", 0, 30)).toBe(false);
  });
});
