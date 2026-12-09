import {describe,it,expect} from "vitest";
import {mkdtemp,readFile,readdir,rm} from "node:fs/promises";
import os from "node:os";
import path from "node:path";
import {writeExclusiveSidecar} from "./atomicSidecar";
describe("sidecar protection",()=>{it("publishes complete bytes, never overwrites existing user assets and removes staging files",async()=>{const dir=await mkdtemp(path.join(os.tmpdir(),"yixi-sidecar-"));try{const target=path.join(dir,"song.json");await writeExclusiveSidecar(target,"original");await expect(writeExclusiveSidecar(target,"new")).rejects.toThrow();expect(await readFile(target,"utf8")).toBe("original");expect(await readdir(dir)).toEqual(["song.json"]);}finally{await rm(dir,{recursive:true,force:true});}});});
