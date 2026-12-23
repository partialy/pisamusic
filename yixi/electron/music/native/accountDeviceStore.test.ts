import { describe, it, expect } from "vitest";
import { mkdtempSync, rmSync, readFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { KgAccountDeviceStore } from "./accountDeviceStore";

describe("account-local DFID", () => {
  it("registers three KG accounts independently and separates KL", async () => {
    const dir=mkdtempSync(join(tmpdir(),"pisa-dfid-test-"));
    try {
      const file=()=>join(dir,"devices.json"), store=new KgAccountDeviceStore(file);
      let calls=0;
      const bind=(source:"kg"|"kg-lite",uid:string)=>store.resolve(source,uid,
        {guid:"guid-"+uid,mid:"mid-"+uid}, async()=> "dfid-test-"+(++calls));
      const [a,b]=await Promise.all([bind("kg","101"),bind("kg","101")]);
      expect(a).toEqual(b); expect(calls).toBe(1);
      const c=await bind("kg","102"),d=await bind("kg","103"),e=await bind("kg-lite","101");
      expect(new Set([a.dfid,c.dfid,d.dfid,e.dfid]).size).toBe(4);
      expect(await bind("kg","101")).toEqual(a);
      expect(new KgAccountDeviceStore(file).find("kg","101")).toEqual(a);
      expect(()=>store.adopt("kg","104",a)).toThrow();
      expect(JSON.parse(readFileSync(file(),"utf8"))["kg:101"]).toEqual(a);
      expect(calls).toBe(4);
    } finally { rmSync(dir,{recursive:true,force:true}); }
  });
});
