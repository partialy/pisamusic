import { describe,it,expect } from "vitest";
import { DatabaseSync } from "node:sqlite";
import { migrateDatabase } from "./schema";
import { LocalLyricMatchRepository } from "./localLyricMatchRepository";
import { resolveLocalLyricPriority } from "../localLibrary/localLyricPriority";
const input={id:"scan",sourceType:"wy" as const,sourceSongId:"123",sourceSongName:"name",sourceArtist:"artist",lyrics:{krc:"",lrc:"[00:01.00]Hello",tlyric:"[00:01.00]你好"}};
describe("local lyric schema v13",()=>{
 it("manual > original sidecar > automatic > empty",async()=>{
  const manual={krc:"manual",lrc:"",tlyric:"translation"},original={krc:"",lrc:"original"},automatic={krc:"",lrc:"automatic"},empty={krc:"",lrc:""};
  const forbidden=()=>{throw Error("must not read lower-priority source");};
  expect(await resolveLocalLyricPriority(manual,async()=>forbidden(),forbidden,()=>empty)).toEqual(manual);
  expect(await resolveLocalLyricPriority(null,async()=>original,forbidden,()=>empty)).toEqual(original);
  expect(await resolveLocalLyricPriority(null,async()=>null,()=>automatic,()=>empty)).toEqual(automatic);
  expect(await resolveLocalLyricPriority(null,async()=>null,()=>null,()=>empty)).toEqual(empty);
 });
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

describe("online lyric schema v14", () => {
  it("retains a cross-source match across repository instances and restores only the requested song", () => {
    const db = new DatabaseSync(":memory:");
    try {
      migrateDatabase(db);
      const repo = new LocalLyricMatchRepository(db);
      const kg = { source: "kg" as const, id: input.id };
      const wy = { source: "wy" as const, id: input.id };
      const wordLyrics = { ...input.lyrics, krc: "[1000,500](1000,250,0)你(1250,250,0)好" };
      repo.saveOnline({ ...input, ...kg, lyrics: wordLyrics });
      repo.saveOnline({ ...input, ...wy, sourceType: "kg" });
      migrateDatabase(db);
      const reopened = new LocalLyricMatchRepository(db);
      expect(reopened.findOnline(kg)).toMatchObject({ sourceType: "wy", lyrics: wordLyrics });
      expect(reopened.findOnline(wy)).toMatchObject({ sourceType: "kg", lyrics: input.lyrics });
      expect(reopened.removeOnline(kg).removed).toBe(true);
      expect(reopened.findOnline(kg)).toBeNull();
      expect(reopened.findOnline(wy)).not.toBeNull();
      expect(reopened.listKeys().songKeys).toEqual([]);
      expect(db.prepare("SELECT count(*) AS n FROM sync_outbox").get()).toMatchObject({ n: 0 });
    } finally {
      db.close();
    }
  });
});
