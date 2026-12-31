import { configureKgAccountDeviceStore, accountDeviceStore } from "../../music/native/accountDeviceStore";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
const env=vi.hoisted(()=>({root:""}));
vi.mock("electron",()=>({safeStorage:{
  isEncryptionAvailable:()=>true,
  encryptString:(s:string)=>Buffer.from(s,"utf8"),
  decryptString:(b:Buffer)=>b.toString("utf8"),
}}));
vi.mock("../../core/appPaths",()=>({getAppDataPath:(...paths:string[])=>join(env.root,...paths)}));
import {clearAutoAccounts,commitAccount,importKlAccount,readAccounts,removeAccount,type ConceptVipAccount} from "./store";
const fixture:ConceptVipAccount={userid:"123",token:"fixture-source",dfid:"source-dfid",mid:"source-mid",nickname:"Source",autoCheckinEnabled:true,credentialRevision:"seed"};
beforeEach(()=>{env.root=mkdtempSync(join(tmpdir(),"kl-scope-test-"));});
afterEach(()=>{rmSync(env.root,{recursive:true,force:true});});
describe("independent KL account scopes",()=>{
  it("stores direct logins separately, imports both ways, deletes only destination",()=>{
    const auto=commitAccount(fixture)!;
    expect(readAccounts("personal")).toEqual([]);
    expect(importKlAccount("personal",auto.userid,auto.credentialRevision,null)).toBe(true);
    const personal=readAccounts("personal")[0];
    expect(personal.token).toBe(auto.token);
    expect(personal.autoCheckinEnabled).toBe(false);
    expect(personal.credentialRevision).not.toBe(auto.credentialRevision);
    const refreshed=commitAccount({...personal,token:"fixture-new"},personal.credentialRevision,"personal")!;
    expect(readAccounts()[0].token).toBe(auto.token);
    expect(importKlAccount("auto",refreshed.userid,refreshed.credentialRevision,auto.credentialRevision)).toBe(true);
    const updated=readAccounts()[0];
    expect(updated.token).toBe("fixture-new");
    expect(updated.autoCheckinEnabled).toBe(true);
    expect(removeAccount(personal.userid,refreshed.credentialRevision,"personal")).toBe(true);
    expect(readAccounts("personal")).toEqual([]);
    expect(readAccounts()[0]).toEqual(updated);
  });
  it("rejects stale snapshots and replaces the entire credential tuple",()=>{
    const auto=commitAccount(fixture)!;
    const personal=commitAccount({...fixture,token:"fixture-old",dfid:"target-dfid",mid:"target-mid"},undefined,"personal")!;
    expect(importKlAccount("personal",auto.userid,"stale",personal.credentialRevision)).toBe(false);
    expect(importKlAccount("personal",auto.userid,auto.credentialRevision,null)).toBe(false);
    expect(readAccounts("personal")[0]).toEqual(personal);
    expect(importKlAccount("personal",auto.userid,auto.credentialRevision,personal.credentialRevision)).toBe(true);
    expect(readAccounts("personal")[0]).toMatchObject({token:auto.token,dfid:auto.dfid,mid:auto.mid,autoCheckinEnabled:false});
    expect(readAccounts()[0]).toEqual(auto);
  });
  it("replaces single-slot personal account on import when targetRevision matches",()=>{
    const auto=commitAccount(fixture)!;
    const p456=commitAccount({...fixture,userid:"456"},undefined,"personal")!;
    expect(importKlAccount("personal",auto.userid,auto.credentialRevision,null)).toBe(false);
    expect(importKlAccount("personal",auto.userid,auto.credentialRevision,p456.credentialRevision)).toBe(true);
    expect(readAccounts("personal")).toHaveLength(1);
    expect(readAccounts("personal")[0].userid).toBe("123");
    expect(readAccounts("personal")[0].autoCheckinEnabled).toBe(false);
  });
  it("clearAutoAccounts wipes only auto scope and never touches personal scope",()=>{
    const auto=commitAccount(fixture)!;
    const personal=commitAccount({...fixture,userid:"789",token:"personal-keep"},undefined,"personal")!;
    const removed=clearAutoAccounts();
    expect(removed).toEqual([auto.userid]);
    expect(readAccounts("auto")).toEqual([]);
    expect(readAccounts("personal")).toEqual([personal]);
  });
});

describe("canonical KL device import",()=>{
  it("keeps the first complete tuple across both account scopes",()=>{
    configureKgAccountDeviceStore(()=>join(env.root,"device-bindings.json"));
    const auto=commitAccount({...fixture,mid:"first-mid",dfid:"first-dfid",extraCookieFields:{KUGOU_API_GUID:"first-guid",KUGOU_API_MID:"first-mid"}})!;
    const personal=commitAccount({...fixture,token:"personal-token",dfid:"second-dfid",mid:"second-mid",extraCookieFields:{KUGOU_API_GUID:"second-guid",KUGOU_API_MID:"second-mid"}},undefined,"personal")!;
    expect(personal).toMatchObject({dfid:auto.dfid,mid:auto.mid,extraCookieFields:{KUGOU_API_GUID:"first-guid",KUGOU_API_MID:"first-mid"}});
    expect(importKlAccount("auto",personal.userid,personal.credentialRevision,auto.credentialRevision)).toBe(true);
    expect(readAccounts("auto")[0]).toMatchObject({dfid:"first-dfid",mid:"first-mid",token:"personal-token",autoCheckinEnabled:true});
    expect(accountDeviceStore()?.find("kg-lite","123")).toMatchObject({dfid:"first-dfid",mid:"first-mid",guid:"first-guid"});
  });
});
