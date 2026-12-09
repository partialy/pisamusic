import { describe,it,expect } from "vitest";
import { DatabaseSync } from "node:sqlite";
import { migrateDatabase } from "./schema";
import { LocalLyricMatchRepository } from "./localLyricMatchRepository";
const input={id:"scan",sourceType:"wy" as const,sourceSongId:"123",sourceSongName:"name",sourceArtist:"artist",lyrics:{krc:"",lrc:"[00:01.00]Hello",tlyric:"[00:01.00]你好"}};
describe("local lyric schema v13",()=>{
 it("migrates idempotently, resolves aliases, atomically replaces and deletes manual data without outbox writes",()=>{
   const db=new DatabaseSync(":memory:");try{
     migrateDatabase(db);migrateDatabase(db);
     expect(db.prepare("SELECT version FROM schema_migrations WHERE version=13").get()).toMatchObject({version:13});
     const repo=new LocalLyricMatchRepository(db);
     repo.save("local:scan","c:/a.mp3",input);
     expect(repo.find("local:download","c:/a.mp3")?.tlyric).toBe(input.lyrics.tlyric);
     repo.save("local:download","c:/a.mp3",{...input,lyrics:{krc:"",lrc:"[00:01.00]New"}});
     expect(repo.listKeys().songKeys).toEqual(["local:download"]);
     expect(repo.find("local:scan","c:/a.mp3")?.lrc).toContain("New");
     expect(db.prepare("SELECT count(*) AS n FROM sync_outbox").get()).toMatchObject({n:0});
     expect(repo.remove("local:scan","c:/a.mp3").removed).toBe(true);
     expect(repo.find("local:download","c:/a.mp3")).toBeNull();
   }finally{db.close();}
 });
 it("rejects invalid or oversized lyrics and preserves prior record",()=>{
   const db=new DatabaseSync(":memory:");try{
     migrateDatabase(db);const repo=new LocalLyricMatchRepository(db);
     repo.save("local:scan","c:/a.mp3",input);
     expect(()=>repo.save("local:scan","c:/a.mp3",{...input,lyrics:{krc:"",lrc:""}})).toThrow();
     expect(()=>repo.save("local:scan","c:/a.mp3",{...input,lyrics:{krc:"",lrc:"a".repeat(4194305)}})).toThrow();
     expect(repo.find("local:scan","c:/a.mp3")?.lrc).toBe(input.lyrics.lrc);
   }finally{db.close();}
 });
});
