import assert from "node:assert/strict";
import { test } from "vitest";
import { parseQQStructured, parseQQLegacy } from "./QQLyricParser";
import { LyricParser } from "./LyricParser";
test("QQ independent tracks and millisecond timing",()=>{
  const result=parseQQStructured({format:"qrc",original:"[10000,1500]?(10000,500)? (live)(10500,1000)\n[12000,500]?(12000,500)",romanization:"[10000,1500]ni(10000,500) hao(10500,1000)",translation:"[00:10.000]Hello"});
  const lines=LyricParser.parseYrc(result.krc);
  assert.equal(lines.length,2);
  assert.equal(lines[0].words.map(w=>w.word).join(""),"?? (live)");
  assert.equal(lines[0].words[1].startTime,10500);
  assert.equal(lines[0].words[1].endTime,11500);
  assert.equal(result.romalrc,"[00:10.000]ni hao");
  assert.equal(result.tlyric,"[00:10.000]Hello");
  assert.equal(result.lrc,"[00:10.000]?? (live)\n[00:12.000]?");
});
test("legacy flattened QQ keeps primary only",()=>{
  const result=parseQQLegacy("[00:30.91]?[00:31.10]?[00:31.35]\n[00:30.91]a [00:31.10]b [00:31.35]\n[00:35.000]???");
  const lines=LyricParser.parseYrc(result.krc);
  assert.equal(lines.length,2);
  assert.equal(lines[0].words.map(w=>w.word).join(""),"??");
  assert.equal(lines[0].endTime,31350);
  assert.equal(result.romalrc,"");
});
test("plain LRC and invalid response",()=>{
  assert.equal(parseQQStructured({format:"lrc",original:"[00:01.00]word",romanization:"",translation:""}).krc,"");
  assert.throws(()=>parseQQStructured({format:"qrc",original:"[ti:metadata]",romanization:"",translation:""}));
});
