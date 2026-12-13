import { test } from "node:test";
import assert from "node:assert/strict";
import {
  defaultDownloadQualityMapping, DOWNLOAD_FALLBACK_SOURCES, planDownloadQualityCandidates,
  validateDownloadQualityMapping, type DownloadFallbackCatalog,
} from "./qualityPlanner";

const make = (keys: string[]) => keys.map(key => ({ key, value: key.split(":")[1]!, label: key, rank: 0, downloadable: true }));
const catalog: DownloadFallbackCatalog = {
  kg: make(["kg:128", "kg:320", "kg:flac", "kg:high", "kg:viper_atmos"]),
  wy: make(["wy-level:standard", "wy-level:higher", "wy-level:exhigh", "wy-level:lossless"]),
  kw: make(["kw:standard", "kw:exhigh", "kw:lossless"]),
  qq: make(["qq:standard", "qq:high", "qq:lossless"]),
};
const defaults = { mapping: defaultDownloadQualityMapping(), catalog, sources: ["wy", "kw", "qq", "kg"] as const, allowQualityDowngrade: true };

test("同档跨源优先，按配置顺序尝试，再下降到下一档", () => {
  const plan = planDownloadQualityCandidates({ ...defaults, requestedQualityKey: "kg:flac" });
  assert.deepEqual(plan.slice(0, 4).map(x => x.qualityKey), ["wy-level:lossless", "kw:lossless", "qq:lossless", "kg:flac"]);
  assert.deepEqual(plan.slice(4, 8).map(x => x.qualityKey), ["wy-level:exhigh", "kw:exhigh", "qq:high", "kg:320"]);
  assert.ok(plan.slice(4).every(x => x.downgraded));
  assert.ok(!plan.some(x => x.qualityKey === "kg:high"));
});

test("默认同档顺序 KL、KW、WY、QQ、KG，KL 使用本源档位", () => {
  const plan = planDownloadQualityCandidates({
    ...defaults,
    sources: DOWNLOAD_FALLBACK_SOURCES,
    catalog: { ...catalog, "kg-lite": make(["kg-lite:320"]) },
    requestedQualityKey: "kg:320",
    allowQualityDowngrade: false,
  });
  assert.deepEqual(plan.map(item => item.qualityKey), ["kg-lite:320", "kw:exhigh", "wy-level:exhigh", "qq:high", "kg:320"]);
});

test("候选仅使用可下载目录且不静默升档", () => {
  const plan = planDownloadQualityCandidates({ ...defaults, requestedQualityKey: "kg:320", catalog: { ...catalog, qq: make(["qq:standard"]) }, allowQualityDowngrade: false });
  assert.deepEqual(plan.map(x => x.qualityKey), ["wy-level:exhigh", "kw:exhigh", "kg:320"]);
});

test("未知特殊档位仅尝试原档", () => {
  assert.deepEqual(planDownloadQualityCandidates({ ...defaults, requestedQualityKey: "kg:viper_atmos" }).map(x => x.qualityKey), ["kg:viper_atmos"]);
});

test("特殊档显式映射、降级开关与原档兜底", () => {
  const mapping=defaultDownloadQualityMapping();
  mapping.special["kg:viper_atmos"]={equivalents:{qq:["qq:atmos"]},downgradeTo:"lossless"};
  const effective={...catalog,qq:make(["qq:standard","qq:high","qq:lossless","qq:atmos"])};
  const same=planDownloadQualityCandidates({...defaults,mapping,catalog:effective,requestedQualityKey:"kg:viper_atmos",allowQualityDowngrade:false});
  assert.deepEqual(same.map(c=>c.qualityKey),["qq:atmos","kg:viper_atmos"]);
  const down=planDownloadQualityCandidates({...defaults,mapping,catalog:effective,requestedQualityKey:"kg:viper_atmos"});
  assert.ok(down.slice(2).every(c=>c.downgraded));
  assert.ok(down.some(c=>c.qualityKey==="wy-level:lossless"));
});
test("默认映射通过校验，重复 key 以及跨源 key 拒绝", () => {
  assert.deepEqual(validateDownloadQualityMapping(defaultDownloadQualityMapping()).bands, defaults.mapping.bands);
  assert.throws(() => validateDownloadQualityMapping({ bands: [{id:"a", keys:{kg:["wy-level:standard"]}}], special:{} }));
  assert.throws(() => validateDownloadQualityMapping({ bands: [{id:"a", keys:{kg:["kg:128","kg:128"]}}], special:{} }));
});
