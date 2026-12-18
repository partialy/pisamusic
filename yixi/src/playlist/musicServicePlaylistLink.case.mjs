import assert from "node:assert/strict";
import { test } from "vitest";
import { parseMusicServicePlaylistLink } from "./musicServicePlaylistLink.ts";
test("verified public links and opaque IDs", () => {
  for (const [source, link] of [
    ["kw", "http://www.kuwo.cn/playlist_detail/3689572335"],
    ["qq", "https://y.qq.com/n/ryqq/playlist/7526057833"],
    ["soda", "https://www.qishui.com/playlist/7638128119917232168"],
    ["migu", "https://music.migu.cn/v5/#/playlist?playlistId=135765874&playlistType=ordinary"],
    ["qianqian", "https://music.91q.com/songlist/309749"],
    ["bilibili", "https://www.bilibili.com/video/BV1BZbSzZEGT"],
    ["jamendo", "https://www.jamendo.com/playlist/11696"],
    ["fivesing", "http://5sing.kugou.com/54366916/dj/56ace0c4482b861d20f135e9.html"],
    ["apple", "https://music.apple.com/us/playlist/taylor-swift-essentials/pl.3950454ced8c45a3b0cc693c2a7db97b"],
  ]) {
    assert.equal(parseMusicServicePlaylistLink("分享 " + link + "。")?.source, source);
  }
});
test("reject unrelated, userinfo, or spoofed links", () => {
  for (const link of ["https://y.qq.com.evil.test/n/ryqq/playlist/12", "https://evil@y.qq.com/n/ryqq/playlist/12",
    "https://y.qq.com/n/ryqq/songDetail/123", "http://127.0.0.1/playlist/1", "https://www.kuwo.cn:8000/playlist_detail/1"])
    assert.equal(parseMusicServicePlaylistLink(link), null);
});
