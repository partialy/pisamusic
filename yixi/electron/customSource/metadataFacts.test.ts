import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import {kgMetadataFacts,dynamicMetadataFacts,kwMetadataFacts} from "./metadataFacts.ts";
import {buildLxMusicInfo} from "./musicInfoAdapter.ts";
const f=JSON.parse(fs.readFileSync(new URL("../../../shared/custom-source/fixtures/metadata-facts-cases.json",import.meta.url),"utf8"));
test("KG exact hash, Audioid and independent quality hashes",()=>{
 const {rows,...input}=f.kg;const fact=kgMetadataFacts(input,rows),info=buildLxMusicInfo(fact,"320k");
 assert.equal(info.hash,rows[0].FileHash);assert.equal(info.songmid,"123");assert.equal(info.albumAudioId,"456");
 assert.equal(kgMetadataFacts(input,[{...rows[0],ResFileHash:"0".repeat(32)}]).qualityFacts.length,3);
 assert.equal(fact.qualityFacts.length,4);assert.ok(!JSON.stringify(info).includes("not exported"));
 assert.throws(()=>kgMetadataFacts(input,[{...rows[0],Audioid:undefined}]),/METADATA_INCOMPLETE/);
 assert.throws(()=>kgMetadataFacts(input,[rows[0],{...rows[0],Audioid:"321"}]),/METADATA_INCOMPLETE/);
 assert.throws(()=>kgMetadataFacts({...input,id:"99999999999999999999999999999999"},rows),/METADATA_INCOMPLETE/);
});
test("dynamic quality evidence ignores unavailable and unrelated tiers",()=>{
 const {entries,...wy}=f.wy;assert.deepEqual(dynamicMetadataFacts(wy,entries).qualityFacts,[{type:"128k",size:"1.00MB"},{type:"flac",size:"10.00MB"}]);
 const {entries:q,...qq}=f.qq;assert.deepEqual(dynamicMetadataFacts(qq,q).qualityFacts.map(x=>x.type),["128k","320k","flac"]);
 assert.throws(()=>buildLxMusicInfo(dynamicMetadataFacts(qq,q),"flac24bit"),/METADATA_INCOMPLETE/);
});
test("KW exact ID and per-song quality block",()=>{
 const {rows,...input}=f.kw;const fact=kwMetadataFacts(input,rows);
 assert.deepEqual(fact.qualityFacts,[{type:"128k",size:"1.23MB"},{type:"flac",size:"20.5MB"}]);
 assert.equal(buildLxMusicInfo(fact,"flac").albumId,"678");
 assert.throws(()=>kwMetadataFacts(input,[rows[0]]),/METADATA_INCOMPLETE/);
});
