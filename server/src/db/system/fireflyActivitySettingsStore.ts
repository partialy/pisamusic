import { createHash } from "node:crypto";
import type { DbTransaction } from "../core/types";
import { beijingDay, contributionPatrolWindowLabel, readContributionPolicy } from "./credentialContributionPolicyStore";
import { readGrowthRatio } from "./credentialGrowthPolicyStore";

const KEY = "musicCredentials.firefly";
export const DEFAULT_CONSENT_VERSION = "2026-12-07-v1";
export const DEFAULT_CONSENT_TEXT = "仅授权本人且平台允许共享使用的音乐账号。授权后，该账号的凭据将加密保存在服务端号池，用于平台允许的音乐服务请求及会员资格复检，直到撤回或失效。审核通过后按现有规则结算权益。可随时在我的投稿中撤回，撤回后停止使用并清除凭据。不会影响本机个人三方账号。";
export const defaultFireflySettings = {
  revision: 0, leaderboardEnabled: true, leaderboardLimit: 10,
  maskNickname: true, maskAvatar: true, maskRewardCount: false,
  includeHistorical: true, showRankGap: false,
  rulesText: "授权符合条件的音乐会员账号即可参与。\n奖励按有效请求的 {{rewardRatio}} 计算，每日 {{settlementTime}} 巡检结算。\n每账号日保底：{{dailyMin}}；日上限：{{dailyCap}}。\n贡献榜展示前 {{leaderboardLimit}} 名，按累计奖励降序，同分按贡献时间排序。\n昵称：{{nicknamePrivacy}}；头像：{{avatarPrivacy}}；奖励次数：{{rewardPrivacy}}。\n可随时撤回授权，已获得权益保留。",
  consentText: DEFAULT_CONSENT_TEXT,
};
export type FireflySettings = typeof defaultFireflySettings;
export const variableNames = ["leaderboardLimit","rewardRatio","settlementTime","dailyMin","dailyCap","nicknamePrivacy","avatarPrivacy","rewardPrivacy","growthRatio"] as const;
export function validateFireflySettings(input: unknown): FireflySettings {
  if (!input || typeof input !== "object") throw new Error("活动配置格式无效");
  const x = input as Record<string, unknown>;
  const bool = (key: string) => { if (typeof x[key] !== "boolean") throw new Error("活动开关无效：" + key); return x[key]; };
  const int = (key: string, min: number, max: number) => { const v = x[key]; if (typeof v !== "number" || !Number.isSafeInteger(v) || v < min || v > max) throw new Error("活动数值无效：" + key); return v; };
  const str = (key: string) => { const v = x[key]; if (typeof v !== "string" || !v.trim() || v.length > 12000) throw new Error("文案不能为空或超过12000字"); return v; };
  const rulesText = str("rulesText");
  for (const match of rulesText.matchAll(/\{\{([^{}]+)\}\}/g)) if (!(variableNames as readonly string[]).includes(match[1])) throw new Error("未知规则变量：" + match[1]);
  return { revision: int("revision",0,Number.MAX_SAFE_INTEGER-1), leaderboardEnabled: bool("leaderboardEnabled"), leaderboardLimit: int("leaderboardLimit",3,100), maskNickname: bool("maskNickname"), maskAvatar: bool("maskAvatar"), maskRewardCount: bool("maskRewardCount"), includeHistorical: bool("includeHistorical"), showRankGap: bool("showRankGap"), rulesText, consentText: str("consentText") };
}
export async function readFireflySettings(tx: DbTransaction): Promise<FireflySettings> {
  const row = await tx.queryOne<{value_json:string}>("SELECT value_json FROM runtime_configs WHERE `key`=?", [KEY]);
  return row ? validateFireflySettings(JSON.parse(row.value_json)) : { ...defaultFireflySettings };
}
export async function lockFireflySettings(tx: DbTransaction) {
  await tx.execute((tx.dialect === "mysql" ? "INSERT IGNORE" : "INSERT OR IGNORE") + " INTO runtime_configs (`key`,name,value_json,updated_at) VALUES(?,?,?,?)", [KEY,"萤火计划活动配置",JSON.stringify(defaultFireflySettings),Date.now()]);
  await tx.queryOne("SELECT `key` FROM runtime_configs WHERE `key`=?" + (tx.dialect === "mysql" ? " FOR UPDATE" : ""), [KEY]);
  return readFireflySettings(tx);
}
export async function writeFireflySettings(tx: DbTransaction, settings: FireflySettings) {
  await tx.execute("UPDATE runtime_configs SET value_json=?,updated_at=? WHERE `key`=?", [JSON.stringify(settings),Date.now(),KEY]);
}
export function consentVersion(text: string) {
  return text === DEFAULT_CONSENT_TEXT ? DEFAULT_CONSENT_VERSION : "firefly-" + createHash("sha256").update(text).digest("hex");
}
export async function fireflyVariables(tx: DbTransaction, settings: FireflySettings) {
  const p = await readContributionPolicy(tx);
  const ratio = await readGrowthRatio(tx,beijingDay());
  return {
    leaderboardLimit: String(settings.leaderboardLimit), rewardRatio: p.ratioBps / 100 + "%",
    settlementTime: contributionPatrolWindowLabel(p.recheckHour), dailyMin: p.dailyMin === null ? "不设" : String(p.dailyMin),
    dailyCap: p.dailyCap === null ? "不限" : String(p.dailyCap),
    nicknamePrivacy: settings.maskNickname ? "脱敏昵称" : "公开昵称",
    avatarPrivacy: settings.maskAvatar ? "匿名头像" : "公开头像",
    rewardPrivacy: settings.maskRewardCount ? "隐藏" : "公开", growthRatio: String(ratio / 10000),
  };
}
export async function fireflyPublicConfig(tx: DbTransaction, settings?: FireflySettings) {
  const s = settings ?? await readFireflySettings(tx);
  const variables = await fireflyVariables(tx,s);
  const rulesText = s.rulesText.replace(/\{\{([^{}]+)\}\}/g, (full, key) => variables[key as keyof typeof variables] ?? full);
  return { revision:s.revision, leaderboardEnabled:s.leaderboardEnabled, leaderboardLimit:s.leaderboardLimit,
    maskNickname:s.maskNickname,maskAvatar:s.maskAvatar,maskRewardCount:s.maskRewardCount,includeHistorical:s.includeHistorical,
    showRankGap:s.showRankGap && !s.maskRewardCount, rulesText,consentText:s.consentText,consentVersion:consentVersion(s.consentText) };
}
