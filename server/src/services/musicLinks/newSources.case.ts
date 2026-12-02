import assert from "node:assert/strict";
import test from "node:test";
import { migrateMusicSources, restoreMusicSourceDefaults, effectiveMusicSources } from "../../config/musicSources";
import { parseLinkRequest } from "./adapter";
import { trustedMusicMediaUrl } from "./mediaProbe";
test("new source defaults and media domains", () => {
  const cfg = migrateMusicSources({msBaseUrl:"https://gateway.partialy.cn/music-service/"}, {enabledSources:[]});
  Reflect.deleteProperty(cfg.sources,"jamendo");
  Reflect.deleteProperty(cfg.sources,"joox");
  restoreMusicSourceDefaults(cfg);
  for (const source of ["jamendo","joox"] as const) {
    assert.equal(cfg.sources[source].enabled,false);
    cfg.sources[source].enabled=true;
    const effective=effectiveMusicSources(cfg);
    assert.equal(effective.sources[source].capabilities.includes("play"),true);
    assert.equal(effective.sources[source].capabilities.includes("download"),true);
    assert.equal(effective.qualities[source].every(t=>t.downloadable),true);
  }
  assert.ok(trustedMusicMediaUrl("https://prod-1.storage.jamendo.com/a.ogg","jamendo"));
  assert.ok(trustedMusicMediaUrl("https://hk.stream.music.joox.com/a.mp3","joox"));
  assert.ok(trustedMusicMediaUrl("https://any-cdn.example.com/a","joox"));
  assert.equal(trustedMusicMediaUrl("javascript:alert(1)","joox"),undefined);
});
test("JOOX opaque ID round-trip, source-scoped validation", () => {
  const id="bLnv0PqDX_qAlIqapc+Okw==";
  assert.equal(parseLinkRequest("joox",id,"standard","quality").id,id);
  assert.throws(()=>parseLinkRequest("qq",id,"standard","quality"));
  assert.throws(()=>parseLinkRequest("joox","../bad","standard","quality"));
  assert.equal(parseLinkRequest("jamendo","1401629",undefined,"quality").id,"1401629");
});
