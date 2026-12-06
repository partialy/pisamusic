import { readInstallation } from "../db/installationStore";
import type { NextFunction, Request, Response } from "express";
import jwt from "jsonwebtoken";
import { readUserById, type PublicUser, type UserRecord, toAccountProfile, toPublicUser } from "../db/userStore";
import { fail } from "../types/response";
import {
  AccountBannedError,
  accountBannedResponse,
  computeUsernameChangesRemaining,
  isAccountBanned,
  type AccountProfile,
} from "../services/userAccountPolicy";

export type UserJwtPayload = jwt.JwtPayload & {
  sub: string;
  installationId?: string;
};

export type UserAuthedRequest = Request & {
  userAuth?: {
    userId: string;
    user: PublicUser;
    profile: AccountProfile & { usernameChangesRemainingToday: number };
  };
};

export function getUserJwtSecret(): string {
  return process.env.USER_JWT_SECRET ?? process.env.ADMIN_JWT_SECRET ?? "pisa-user-dev-secret-change-in-production";
}

export function tokenFromRequest(req: Request): string {
  const raw = req.header("authorization") ?? "";
  if (!raw.startsWith("Bearer ")) return "";
  return raw.slice("Bearer ".length).trim();
}

type VerifiedAccount = { user: UserRecord; ban: AccountBannedError | null };

export async function verifyAccountSession(rawToken: string): Promise<VerifiedAccount | null> {
  if (!rawToken) return null;
  try {
    const payload = jwt.verify(rawToken, getUserJwtSecret()) as UserJwtPayload;
    if (!payload.sub) return null;
    const installation = await readInstallation();
    if (!installation?.initialized_at || installation.transfer_status !== "ready") return null;
    if (!payload.installationId || payload.installationId !== installation.installation_id) return null;
    const user = await readUserById(payload.sub);
    if (!user) return null;
    return { user, ban: isAccountBanned(user) ? new AccountBannedError(user.banExpiresAt) : null };
  } catch {
    return null;
  }
}

export async function verifyUserToken(rawToken: string): Promise<PublicUser | null> {
  const session = await verifyAccountSession(rawToken);
  return session && !session.ban ? toPublicUser(session.user) : null;
}

export async function requireUserJwt(req: UserAuthedRequest, res: Response, next: NextFunction): Promise<void> {
  const session = await verifyAccountSession(tokenFromRequest(req));
  if (!session) {
    res.status(401).json(fail("账号登录已失效，请重新登录", 401));
    return;
  }
  if (session.ban) {
    res.status(403).json(accountBannedResponse(session.ban));
    return;
  }
  const user = toPublicUser(session.user);
  req.userAuth = {
    userId: user.id,
    user,
    profile: {
      ...toAccountProfile(session.user),
      usernameChangesRemainingToday: computeUsernameChangesRemaining(
        session.user.usernameChangeDay,
        session.user.usernameChangeCount,
      ),
    },
  };
  next();
}

export function getUserAuth(req: UserAuthedRequest) {
  if (!req.userAuth) throw new Error("缺少账号身份");
  return req.userAuth;
}
