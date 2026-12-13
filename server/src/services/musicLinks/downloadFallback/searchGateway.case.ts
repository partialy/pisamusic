import test from "node:test";
import assert from "node:assert/strict";
import { parseSearchCandidates } from "./searchGateway";
import { PlaybackSourceMetadataParser } from "./metadataParser";
import { PlaybackSourceMatcher } from "./matcher";

test("KG 精确 Hash 与三源真实协议形状的歌曲匹配，拒绝不同版本和缺失时长",()=>{
  const id="a".repeat(32), title="测试歌曲", artist="测试歌手";
  const parsed=new PlaybackSourceMetadataParser().parseSearchExactHash([{FileHash:id,SongName:title,OriSongName:title,SingerName:artist,Duration:240,AlbumName:"测试专辑"}],id);
  assert.ok(parsed.ok);
  if(!parsed.ok)return;
  const origin={id,source:"kg",name:title,artist,durationMs:240000};
  const fixtures=[
    ...parseSearchCandidates("wy",{code:200,result:{songs:[{id:123,name:title,ar:[{name:artist}],dt:240000},{id:124,name:title+" (DJ版)",ar:[{name:artist}],dt:240000},{id:125,name:title,ar:[{name:artist}]}]}},"route",10),
    ...parseSearchCandidates("kw",{code:0,success:true,data:[{source:"kuwo",id:"456",name:title,artist,duration:240,extra:{rid:"456"}}]},"route",10),
    ...parseSearchCandidates("qq",{code:0,data:{song:[{mid:"001TestAbCd",name:title,singer:[{name:artist}],interval:240,file:{media_mid:"001MediaAbCd"}}]}},"route",10),
  ];
  assert.equal(fixtures.length,4);
  const matched=new PlaybackSourceMatcher().rankCandidates(origin,fixtures,.85,5,parsed.value);
  assert.deepEqual(matched.map(x=>x.candidate.source).sort(),["kw","qq","wy"]);
});

test("KL 候选保留 FileHash、专辑标识和毫秒时长", () => {
  const hash = "b".repeat(32);
  const [candidate] = parseSearchCandidates("kg-lite", { status: 1, error_code: 0, data: { lists: [
    { FileHash: hash, OriSongName: "歌曲", SingerName: "歌手", Duration: 224567, AlbumID: "12", MixSongID: 34, Audioid: 56 },
    { FileHash: "invalid", OriSongName: "未知来源", SingerName: "歌手", Duration: 225 },
  ] } }, "kl-route", 10);
  assert.equal(candidate?.source, "kg-lite");
  assert.equal(candidate?.playRef, hash);
  assert.equal(candidate?.durationMs, 224567);
  assert.deepEqual(candidate?.musicServiceExtra, { album_id: "12", album_audio_id: "34" });
  assert.throws(() => parseSearchCandidates("kg-lite", { status: 0, error_code: 152 }, "kl-route", 10));
});
