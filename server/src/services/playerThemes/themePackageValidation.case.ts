import { test } from "node:test";
import assert from "node:assert/strict";
import { crc32 } from "node:zlib";
import { validateThemePackage } from "./themePackageValidation";
import { openSqliteClient } from "../../db/core/sqliteClient";
import { PLAYER_THEME_SQL } from "../../db/schema/playerThemeSchema";
import * as store from "../../db/playerThemeStore";

type Entry=[string,Buffer|string,number?];
function zip(entries:Entry[],badCrc=false):Buffer{
  const locals:Buffer[]=[],central:Buffer[]=[];let offset=0;
  for(const [name,raw,mode] of entries){
    const n=Buffer.from(name),data=Buffer.from(raw),crc=badCrc?0:crc32(data);
    const local=Buffer.alloc(30);local.writeUInt32LE(0x04034b50);local.writeUInt16LE(20,4);local.writeUInt32LE(crc,14);local.writeUInt32LE(data.length,18);local.writeUInt32LE(data.length,22);local.writeUInt16LE(n.length,26);
    const c=Buffer.alloc(46);c.writeUInt32LE(0x02014b50);c.writeUInt16LE(0x314,4);c.writeUInt16LE(20,6);c.writeUInt32LE(crc,16);c.writeUInt32LE(data.length,20);c.writeUInt32LE(data.length,24);c.writeUInt16LE(n.length,28);c.writeUInt32LE(((mode??0o100644)<<16)>>>0,38);c.writeUInt32LE(offset,42);
    locals.push(local,n,data);central.push(c,n);offset+=local.length+n.length+data.length;
  }
  const directory=Buffer.concat(central),end=Buffer.alloc(22);end.writeUInt32LE(0x06054b50);end.writeUInt16LE(entries.length,8);end.writeUInt16LE(entries.length,10);end.writeUInt32LE(directory.length,12);end.writeUInt32LE(offset,16);
  return Buffer.concat([...locals,directory,end]);
}
const theme=(overrides:Record<string,unknown>={})=>JSON.stringify({schemaVersion:1,id:"test-theme",name:"星空测试",version:1,minEngineVersion:1,minAppVersionCode:545,config:{background:{rendererId:"cosmic"},progress:{rendererId:"planet",haloScale:1.2}},...overrides});
test("valid theme, SHA-256, compatibility and preview config",async()=>{
  const bytes=zip([["theme.json",theme()]]),pkg=await validateThemePackage(bytes);
  assert.equal(pkg.id,"test-theme");assert.equal(pkg.version,1);assert.equal(pkg.sha256.length,64);assert.equal(pkg.sizeBytes,bytes.length);assert.equal(pkg.minAppVersionCode,545);
});
test("reject path traversal, duplicate, symlink, unsupported executable and damaged CRC",async()=>{
  for(const entries of [
    [["theme.json",theme()],["../evil.svg","x"]],
    [["theme.json",theme()],["THEME.JSON","{}"]],
    [["theme.json",theme()],["assets/link.svg","x",0o120777]],
    [["theme.json",theme()],["evil.js","alert(1)"]],
  ] as Entry[][]) await assert.rejects(validateThemePackage(zip(entries)));
  await assert.rejects(validateThemePackage(zip([["theme.json",theme()]],true)),/完整性/);
});
test("reject missing assets, incorrect types, untrusted renderer and unsafe SVG",async()=>{
  for(const config of [
    {background:{rendererId:"arbitrary-code"}},
    {background:{rendererId:"image",imageAsset:"missing.webp"}},
    {progress:{rendererId:"planet",haloScale:"large"}},
    {background:{imageUri:"file:///private/file"}},
  ])await assert.rejects(validateThemePackage(zip([["theme.json",theme({config})]])));
  for(const svg of ['<svg><script>alert(1)</script></svg>','<svg><use href="&#x68;ttps://example.com/x"/></svg>','<svg><path onload="x"/></svg>'])
    await assert.rejects(validateThemePackage(zip([["theme.json",theme()],["assets/a.svg",svg]])));
  await validateThemePackage(zip([["theme.json",theme()],["assets/a.svg",'<svg xmlns="http://www.w3.org/2000/svg"><defs><linearGradient id="a"/></defs><path fill="url(#a)" d="M0 0"/></svg>']]));
});
test("SQLite version storage: compatibility, publish, rollback, downline and referenced category",async()=>{
  const db=openSqliteClient(":memory:");
  try{
    for(const sql of PLAYER_THEME_SQL.split(";"))if(sql.trim())await db.execute(sql);
    const p1=await validateThemePackage(zip([["theme.json",theme()]])),p2=await validateThemePackage(zip([["theme.json",theme({version:2,minAppVersionCode:546})]]));
    await db.transaction(async tx=>{
      await store.saveCategory(tx,{id:"cosmic",label:"星空",sortOrder:1,enabled:true});
      await store.insertVersion(tx,p1,"cosmic","f1","");
      await store.insertVersion(tx,p2,"cosmic","f2","");
      assert.equal((await store.publishedThemes(1,546,tx)).length,0);
      await store.setPublished(tx,p1.id,2,true);
      assert.equal((await store.publishedThemes(1,545,tx)).length,0);
      assert.equal((await store.publishedThemes(1,546,tx))[0].version,2);
      assert.equal(await store.downloadableVersion(p1.id,1,1,546,tx),null);
      await store.setPublished(tx,p1.id,1,true);
      assert.equal((await store.downloadableVersion(p1.id,1,1,545,tx))?.version,1);
      assert.equal(await store.deleteCategory(tx,"cosmic"),false);
      await store.setPublished(tx,p1.id,1,false);
      assert.equal(await store.downloadableVersion(p1.id,1,1,545,tx),null);
      assert.equal((await store.versionRow(p1.id,2,tx))?.package_file_id,"f2");
    });
  }finally{await db.close();}
});
