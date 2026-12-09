import type { DbTransaction } from "../core/types";
import { shiftBeijingDayKey } from "../../utils/beijingTime";
import { defaultContributorLevels, growthInt, validateContributorLevels, type ContributorLevel } from "../../services/musicCredentials/contributorLevel";
const KEY="musicCredentials.growth";
export async function readGrowthLevels(tx:DbTransaction):Promise<ContributorLevel[]> {
  const row=await tx.queryOne<{value_json:string}>("SELECT value_json FROM runtime_configs WHERE `key`=?",[KEY]);
  return row?validateContributorLevels(JSON.parse(row.value_json).levels):defaultContributorLevels;
}
export async function readGrowthRatio(tx:DbTransaction, day:string) {
  const row=await tx.queryOne<{ratio_bps:number}>("SELECT ratio_bps FROM music_contributor_growth_policies WHERE day_key<=? ORDER BY day_key DESC LIMIT 1",[day]);
  return growthInt(row?.ratio_bps??10000);
}
export async function writeGrowthSettings(tx:DbTransaction, input:unknown, now=Date.now()) {
  if(!input || typeof input!=="object") throw new Error("成长值配置无效");
  const obj=input as Record<string,unknown>, levels=validateContributorLevels(obj.levels);
  if(typeof obj.ratioBps!=="number" || !Number.isSafeInteger(obj.ratioBps) || obj.ratioBps<0 || obj.ratioBps>100000000) throw new Error("兑换比例须为非负数且最多四位小数");
  const day=shiftBeijingDayKey(now,1);
  await tx.execute(tx.dialect==="mysql"?
    "INSERT INTO runtime_configs (`key`,name,value_json,updated_at) VALUES(?,?,?,?) ON DUPLICATE KEY UPDATE value_json=VALUES(value_json),updated_at=VALUES(updated_at)":
    "INSERT INTO runtime_configs (`key`,name,value_json,updated_at) VALUES(?,?,?,?) ON CONFLICT(`key`) DO UPDATE SET value_json=excluded.value_json,updated_at=excluded.updated_at",[KEY,"萤火成长值等级",JSON.stringify({schema:1,levels}),now]);
  await tx.execute(tx.dialect==="mysql"?
    "INSERT INTO music_contributor_growth_policies (day_key,ratio_bps,created_at,updated_at) VALUES(?,?,?,?) ON DUPLICATE KEY UPDATE ratio_bps=VALUES(ratio_bps),updated_at=VALUES(updated_at)":
    "INSERT INTO music_contributor_growth_policies (day_key,ratio_bps,created_at,updated_at) VALUES(?,?,?,?) ON CONFLICT(day_key) DO UPDATE SET ratio_bps=excluded.ratio_bps,updated_at=excluded.updated_at",[day,obj.ratioBps,now,now]);
}
