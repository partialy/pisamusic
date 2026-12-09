import type { DbTransaction } from "./core/types";
import { ACTIVE_CONTRIBUTION } from "./musicContributorStore";
import { publicAccountAvatarUrl } from "./userStore";
import { defaultAccountAvatarUrl } from "../services/defaultAccountAvatarService";
import { readGrowthLevels } from "./system/credentialGrowthPolicyStore";
import { growthInt, resolveContributorLevel } from "../services/musicCredentials/contributorLevel";

/** Never fall back to a login name, email, phone, or account identifier. */
export function maskContributorNickname(nickname: string | null): string {
  const value = (nickname ?? "").trim().replace(/[\p{C}\p{Z}]/gu, "");
  if (!value || /@|\d{7,}/u.test(value)) return "***";
  const chars = Array.from(value);
  return chars.length < 2 ? "***" : chars.length === 2 ? chars[0] + "***" : chars[0] + "***" + chars.at(-1);
}

export async function readContributionLeaderboard(tx: DbTransaction, currentUserId: string, now = Date.now()) {
  const rows = await tx.query<{ user_id: string; display_name: string | null; avatar: string; avatar_key: string; updated_at: number; total_downloads_earned: number; active: number; growth_value_units: number | null }>(
    `SELECT mc.user_id,u.display_name,u.avatar,u.avatar_key,u.updated_at,mc.total_downloads_earned,g.growth_value_units,
      CASE WHEN EXISTS (SELECT 1 FROM music_credential_contributions c
        JOIN music_source_credentials m ON m.id=c.credential_id
        WHERE c.user_id=mc.user_id AND ${ACTIVE_CONTRIBUTION}) THEN 1 ELSE 0 END AS active
      FROM music_contributors mc JOIN users u ON u.id=mc.user_id LEFT JOIN music_contributor_growth g ON g.user_id=mc.user_id
      WHERE mc.total_downloads_earned>0
      ORDER BY mc.total_downloads_earned DESC,mc.became_at ASC,mc.user_id ASC LIMIT 10`,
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
      displayName: maskContributorNickname(row.display_name),
      avatarUrl,
      isContributor: Number(row.active) === 1,
      level: level?.level ?? null,
      levelName: level?.levelName ?? null,
      totalDownloadsEarned: Number(row.total_downloads_earned),
      isSelf: row.user_id === currentUserId,
      };
    }),
    limit: 10,
    updatedAt: now,
  };
}
