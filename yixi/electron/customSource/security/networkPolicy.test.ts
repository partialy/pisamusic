import test from "node:test";
import assert from "node:assert/strict";
import {isPublicAddress,parseNetworkUrl,resolvePublicTarget} from "./networkPolicy.ts";
test("private, mapped, reserved and ambiguous targets denied",()=>{
 for(const ip of ["127.0.0.1","10.1.2.3","169.254.169.254","100.64.0.1","192.168.1.2","0.0.0.0","224.1.1.1","::1","::ffff:8.8.8.8","fc00::1","fe80::1","2001:db8::1","2002::1"])assert.equal(isPublicAddress(ip),false,ip);
 assert.equal(isPublicAddress("8.8.8.8"),true);
 assert.equal(isPublicAddress("2606:4700:4700::1111"),true);
 for(const raw of ["http://127.1","http://2130706433","https://localhost.","https://user:pass@example.com","file:///etc/passwd","https://[::1]"])assert.throws(()=>parseNetworkUrl(raw));
 assert.throws(()=>parseNetworkUrl("http://example.com",true));
});
test("all DNS answers checked and one pinned",async()=>{
 const url=parseNetworkUrl("https://example.com");
 await assert.rejects(resolvePublicTarget(url,async()=>[{address:"8.8.8.8",family:4},{address:"127.0.0.1",family:4}]),/SECURITY/);
 assert.deepEqual(await resolvePublicTarget(url,async()=>[{address:"8.8.8.8",family:4}]),{address:"8.8.8.8",family:4});
});
