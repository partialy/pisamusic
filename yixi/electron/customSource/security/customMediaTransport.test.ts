import test from "node:test";
import assert from "node:assert/strict";
import {validateMediaResponse} from "./customMediaTransport.ts";
test("media transport checks byte range, content type and exact length",()=>{
 const headers={"content-type":"audio/mpeg","content-length":"100","content-range":"bytes 100-199/200"};
 assert.deepEqual(validateMediaResponse(206,headers,{start:100}),{start:100,length:100,total:200});
 assert.throws(()=>validateMediaResponse(200,headers,{start:100}),/INVALID_MEDIA_RESPONSE/);
 assert.throws(()=>validateMediaResponse(206,{...headers,"content-range":"bytes 99-198/200"},{start:100}),/INVALID_MEDIA_RESPONSE/);
 assert.throws(()=>validateMediaResponse(206,{...headers,"content-type":"text/html"},{start:100}),/INVALID_MEDIA_RESPONSE/);
 assert.throws(()=>validateMediaResponse(206,{...headers,"content-encoding":"gzip"},{start:100}),/INVALID_MEDIA_RESPONSE/);
 assert.deepEqual(validateMediaResponse(200,{"content-type":"audio/flac","content-length":"100"}),{start:0,length:100,total:100});
});
