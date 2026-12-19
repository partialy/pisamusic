import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import {buildLxMusicInfo} from "./musicInfoAdapter.ts";
import type {LxTrackFacts} from "./musicInfoAdapter.ts";
import type {LxQuality} from "./types.ts";
const cases=JSON.parse(fs.readFileSync(new URL("../../../shared/custom-source/fixtures/music-info-cases.json",import.meta.url),"utf8")) as {input:LxTrackFacts;requested:LxQuality;expected:unknown}[];
test("five shared LX musicInfo fixtures",()=>{
 for(const row of cases)assert.deepEqual(buildLxMusicInfo(row.input,row.requested),row.expected,row.input.source);
});
test("missing identifiers and unsupported quality fail closed",()=>{
 const kg=cases[0].input;assert.throws(()=>buildLxMusicInfo({...kg,extra:{album_audio_id:"456"}},"flac"),/METADATA_INCOMPLETE/);
 const qq=cases.find(x=>x.input.source==="qq")!.input;assert.throws(()=>buildLxMusicInfo({...qq,extra:{songmid:qq.id}},"128k"),/METADATA_INCOMPLETE/);
 const mg=cases.find(x=>x.input.source==="migu")!.input;assert.throws(()=>buildLxMusicInfo({...mg,extra:{song_id:"SONG123"}},"128k"),/METADATA_INCOMPLETE/);
 assert.throws(()=>buildLxMusicInfo({...kg,source:"kg-lite"},"128k"),/SOURCE_UNSUPPORTED/);
 assert.throws(()=>buildLxMusicInfo(kg,"320k"),/METADATA_INCOMPLETE/);
 const url=buildLxMusicInfo({...qq,coverUrl:"https://example.com/x?token=private"},"128k");assert.equal(url.img,undefined);
});
