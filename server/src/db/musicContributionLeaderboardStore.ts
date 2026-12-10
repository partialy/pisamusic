import { readFireflySettings, fireflyPublicConfig, type FireflySettings } from "./system/fireflyActivitySettingsStore";
import type { DbTransaction } from "./core/types";
import { ACTIVE_CONTRIBUTION } from "./musicContributorStore";
import { publicAccountAvatarUrl } from "./userStore";
import { defaultAccountAvatarUrl } from "../services/defaultAccountAvatarService";
import { readGrowthLevels } from "./system/credentialGrowthPolicyStore";
import { growthInt, resolveContributorLevel } from "../services/musicCredentials/contributorLevel";

function safeDisplayName(nickname: string | null): string {
  const value = (nickname ?? "").trim();
  const compact = value.replace(/[\p{C}\p{Z}]/gu, "");
  return !compact || /@|\d{7,}/u.test(compact) ? "***" : value.replace(/\p{C}/gu,"");
}

/** Never fall back to a login name, email, phone, or account identifier. */
export function maskContributorNickname(nickname: string | null): string {
  const value = (nickname ?? "").trim().replace(/[\p{C}\p{Z}]/gu, "");
  if (!value || /@|\d{7,}/u.test(value)) return "***";
  const chars = Array.from(value);
  return chars.length < 2 ? "***" : chars.length === 2 ? chars[0] + "***" : chars[0] + "***" + chars.at(-1);
}

export type FireflyLeaderboardSelfSummary = {
  isContributor: boolean;
  rank: number | null;
  level: number | null;
  levelName: string | null;
  totalDownloadsEarned: number;
  gapToTop3: number | null;
};

export async function readContributionLeaderboard(tx: DbTransaction, currentUserId: string | null, now = Date.now(), settings?: FireflySettings) {
  const limit = settings?.leaderboardLimit ?? 10;
  if (settings && !settings.leaderboardEnabled) return {list:[],limit,updatedAt:now};
  const rows = await tx.query<{ user_id: string; display_name: string | null; avatar: string; avatar_key: string; updated_at: number; total_downloads_earned: number; active: number; growth_value_units: number | null }>(
    `SELECT * FROM (SELECT mc.user_id,u.display_name,u.avatar,u.avatar_key,u.updated_at,mc.total_downloads_earned,mc.became_at,g.growth_value_units,
      CASE WHEN EXISTS (SELECT 1 FROM music_credential_contributions c
        JOIN music_source_credentials m ON m.id=c.credential_id
        WHERE c.user_id=mc.user_id AND ${ACTIVE_CONTRIBUTION}) THEN 1 ELSE 0 END AS active
      FROM music_contributors mc JOIN users u ON u.id=mc.user_id LEFT JOIN music_contributor_growth g ON g.user_id=mc.user_id
      WHERE mc.total_downloads_earned>0
      ) ranked ${settings && !settings.includeHistorical ? "WHERE active=1" : ""}
      ORDER BY total_downloads_earned DESC,became_at ASC,user_id ASC LIMIT ?`, [limit],
  );
  const levels = await readGrowthLevels(tx);
  return {
    list: rows.map((row, index) => {
      const level=Number(row.active)===1 && row.growth_value_units!=null?resolveContributorLevel(growthInt(row.growth_value_units),levels):null;
      let avatarUrl: string;
      try {
        avatarUrl = publicAccountAvatarUrl({
          id: row.user_id, avatarKey: row.avatar_key || "default", avatar: row.avatar || "", updatedAt: Number(row.updated_at),
        });
      } catch {
        // 历史七牛配置不可用时不阻断整个榜单。
        avatarUrl = defaultAccountAvatarUrl();
      }
      return {
      rank: index + 1,
      displayName: settings && !settings.maskNickname ? safeDisplayName(row.display_name) : maskContributorNickname(row.display_name),
      avatarUrl: settings?.maskAvatar ? null : avatarUrl,
      isContributor: Number(row.active) === 1,
      level: level?.level ?? null,
      levelName: level?.levelName ?? null,
      totalDownloadsEarned: Number(row.total_downloads_earned),
      isSelf: Boolean(currentUserId && row.user_id === currentUserId),
      };
    }),
    limit,
    updatedAt: now,
  };
}

/** V1 cannot represent masked counts; omit rows rather than leak counts. */
export async function readFireflyLeaderboard(tx: DbTransaction, userId: string | null, version: 1 | 2) {
  const settings = await readFireflySettings(tx);
  const config = await fireflyPublicConfig(tx,settings);
  const result = await readContributionLeaderboard(tx,userId,Date.now(), version === 1 ? {...settings, leaderboardLimit:Math.min(10,settings.leaderboardLimit)} : settings);
  if (version === 1) return {...result, list:settings.maskRewardCount ? [] : result.list};
  const last = result.list.at(-1);
  let rankGap: number | null = null;
  let selfSummary: FireflyLeaderboardSelfSummary | null = null;

  if (userId) {
    const selfRow = result.list.find((row) => row.isSelf);
    const third = result.list.find((row) => row.rank === 3) ?? null;
    if (selfRow) {
      const gapToTop3 = !settings.maskRewardCount && selfRow.rank > 3 && third && third.totalDownloadsEarned > selfRow.totalDownloadsEarned
        ? third.totalDownloadsEarned - selfRow.totalDownloadsEarned
        : null;
      selfSummary = {
        isContributor: selfRow.isContributor,
        rank: selfRow.rank,
        level: selfRow.level,
        levelName: selfRow.levelName,
        totalDownloadsEarned: selfRow.totalDownloadsEarned,
        gapToTop3,
      };
    } else {
      const mine = await tx.queryOne<{ total_downloads_earned: number; active: number; growth_value_units: number | null }>(
        `SELECT mc.total_downloads_earned, g.growth_value_units,
          CASE WHEN EXISTS (SELECT 1 FROM music_credential_contributions c
            JOIN music_source_credentials m ON m.id=c.credential_id
            WHERE c.user_id=mc.user_id AND ${ACTIVE_CONTRIBUTION}) THEN 1 ELSE 0 END AS active
         FROM music_contributors mc
         LEFT JOIN music_contributor_growth g ON g.user_id=mc.user_id
         WHERE mc.user_id=?`,
        [userId],
      );
      const earned = mine ? Number(mine.total_downloads_earned) : 0;
      if (config.showRankGap && last?.rank === result.limit && mine && earned < last.totalDownloadsEarned) {
        rankGap = last.totalDownloadsEarned - earned;
      }
      const levels = mine ? await readGrowthLevels(tx) : [];
      const active = mine ? Number(mine.active) === 1 : false;
      const level = active && mine?.growth_value_units != null
        ? resolveContributorLevel(growthInt(mine.growth_value_units), levels)
        : null;
      const gapToTop3 = !settings.maskRewardCount && third && third.totalDownloadsEarned > earned
        ? third.totalDownloadsEarned - earned
        : null;
      selfSummary = {
        isContributor: active,
        rank: null,
        level: level?.level ?? null,
        levelName: level?.levelName ?? null,
        totalDownloadsEarned: earned,
        gapToTop3,
      };
    }
  }

  return {...result, enabled:config.leaderboardEnabled, revision:config.revision, rankGap, selfSummary, list:result.list.map(row=>({...row, totalDownloadsEarned:settings.maskRewardCount && !row.isSelf ? null : row.totalDownloadsEarned, rewardDisplay:settings.maskRewardCount && !row.isSelf ? "****" : String(row.totalDownloadsEarned)}))};
}
