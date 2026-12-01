import assert from "node:assert/strict";
import { test } from "node:test";
import { mapKuwoSearchSong, searchKuwoLegacy } from "./kuwoSearch";

const raw = (id: number) => ({ MUSICRID: "MUSIC_" + id, SONGNAME: "歌曲" + id, ARTIST: "歌手", ALBUM: "专辑",
  ALBUMID: "123", DURATION: "240", web_albumpic_short: "120/1/2/123.jpg", hts_MVPIC: "https://img2.kuwo.cn/wmvpic/324/3.jpg",
  N_MINFO: "level:ff,bitrate:2000,format:flac,size:12.3Mb;level:h,bitrate:128,format:mp3,size:2.3Mb", arbitrary: "ignored" });

test("W 映射专辑图、歌曲字段和已有音质格式", () => {
  assert.deepEqual(mapKuwoSearchSong(raw(1)), { id:1, name:"歌曲1", artist:"歌手", album:"专辑", album_id:123, duration:240,
    cover:"https://img1.kuwo.cn/star/albumcover/120/1/2/123.jpg", quality:{lossless:{size:"12.3MB"},standard:{size:"2.3MB"}} });
});
test("无专辑图时兜底、拒绝外站及无效 ID", () => {
  assert.equal(mapKuwoSearchSong({...raw(1),web_albumpic_short:"",ALBUMID:"0"})?.cover, "https://img2.kuwo.cn/wmvpic/324/3.jpg");
  assert.equal(mapKuwoSearchSong({...raw(1),web_albumpic_short:"https://example.com/a.jpg",hts_MVPIC:"",web_artistpic_short:"120/5/6.jpg"})?.cover, "https://img1.kuwo.cn/star/starheads/120/5/6.jpg");
  assert.equal(mapKuwoSearchSong({...raw(1),MUSICRID:"bad"}),null);
});
test("offset/limit 跨页准确、实际总数、异常响应区分", async () => {
  const calls: string[] = [];
  const fetcher: typeof fetch = async (input) => {
    const u = new URL(String(input)); assert.equal(u.origin,"https://search.kuwo.cn");
    const pn = Number(u.searchParams.get("pn")), rn = Number(u.searchParams.get("rn"));
    calls.push(pn + ":" + rn);
    return Response.json({TOTAL:"25",abslist:Array.from({length:Math.min(rn,Math.max(0,25-pn*rn))},(_,i)=>raw(pn*rn+i+1))});
  };
  const result = await searchKuwoLegacy("test",15,10,fetcher);
  assert.deepEqual(calls,["1:10","2:10"]);
  assert.deepEqual(result.list.map(x=>x.id),[16,17,18,19,20,21,22,23,24,25]);
  assert.equal(result.total,25); assert.equal(result.hasMore,false);
  await assert.rejects(searchKuwoLegacy("test",0,10,async()=>Response.json({error:"upstream error"})),/响应格式无效/);
  await assert.rejects(searchKuwoLegacy("test",0,0,fetcher),/搜索参数无效/);
});
