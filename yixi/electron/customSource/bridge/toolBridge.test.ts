import test from "node:test";
import assert from "node:assert/strict";
import {callTool} from "./toolBridge.ts";
test("binary and bounded crypto/zlib",()=>{
 const b=callTool("buffer.from",["Pisa 音乐","utf8"]);
 assert.equal(callTool("buffer.toString",[b,"utf8"]),"Pisa 音乐");
 assert.equal(callTool("crypto.md5",["abc"]),"900150983cd24fb0d6963f7d28e17f72");
 assert.deepEqual(callTool("zlib.inflate",[callTool("zlib.deflate",[b])]),b);
 assert.equal((callTool("crypto.randomBytes",[16]) as number[]).length,16);
 assert.throws(()=>callTool("crypto.randomBytes",[1000000]));
 assert.throws(()=>callTool("buffer.from",[[256]]));
});
