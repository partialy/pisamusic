import jwt from "jsonwebtoken";
import { getAppDb } from "../db/appDb";
import { readContributorGrowth } from "../db/musicContributorGrowthStore";
import { configManager } from "../config/configManager";
import { readInstallation } from "../db/installationStore";
import { toOwnAccountUser, type OwnAccountUser, type UserRecord } from "../db/userStore";
import { getUserJwtSecret } from "../middleware/requireUserJwt";
import { assertAccountActive } from "./userAccountPolicy";

export const USER_JWT_EXPIRES_SECONDS = 7 * 24 * 60 * 60;

export function getUserJwtTtlSeconds(): number {
  return configManager.get("auth.userJwtTtlSeconds", USER_JWT_EXPIRES_SECONDS);
}

export type UserAuthTokenResult = {
  token: string;
  expiresAt: number;
  user: OwnAccountUser;
};

/** 签发用户 JWT（供登录、注册、刷新令牌及启动聚合复用）。 */
export async function issueUserAuthToken(
  user: UserRecord | OwnAccountUser,
): Promise<UserAuthTokenResult> {
  if ("passwordHash" in user) assertAccountActive(user);
  const publicUser = { ...("passwordHash" in user ? toOwnAccountUser(user) : user), contributorGrowth: await readContributorGrowth(getAppDb(),user.id) };
  const installation = await readInstallation();
  const ttlSeconds = getUserJwtTtlSeconds();
  const token = jwt.sign(
    { sub: publicUser.id, installationId: installation?.installation_id },
    getUserJwtSecret(),
    { expiresIn: ttlSeconds },
  );
  return {
    token,
    expiresAt: Date.now() + ttlSeconds * 1000,
    user: publicUser,
  };
}
