import type { NextFunction, Request, Response } from "express";
import jwt from "jsonwebtoken";
import { readInstallation } from "../db/installationStore";
import { readAdminUser } from "../db/configStore";
import { fail } from "../types/response";

export type AdminAuthedRequest = Request & {
  adminAuth?: {
    username: string;
  };
  /** 兼容既有后台路由读取的管理员用户名。 */
  adminUsername?: string;
};

export function getAdminAuth(req: AdminAuthedRequest): { username: string } {
  if (!req.adminAuth) throw new Error("缺少管理员身份");
  return req.adminAuth;
}

export function getAdminJwtSecret(): string {
  return process.env.ADMIN_JWT_SECRET ?? "pisa-admin-dev-secret-change-in-production";
}

export async function verifyAdminToken(rawToken: string): Promise<{ username: string } | null> {
  const raw = rawToken.trim();
  if (!raw) return null;
  try {
    const decoded = jwt.verify(raw, getAdminJwtSecret()) as { sub?: unknown; installationId?: unknown };
    if (typeof decoded.sub !== "string" || !decoded.sub.trim()) {
      return null;
    }
    const username = decoded.sub.trim();
    const installation = await readInstallation();
    if (
      !installation?.initialized_at ||
      installation.transfer_status !== "ready" ||
      decoded.installationId !== installation.installation_id ||
      !(await readAdminUser(username))
    ) {
      return null;
    }
    return { username };
  } catch {
    return null;
  }
}

export async function requireAdminJwt(req: AdminAuthedRequest, res: Response, next: NextFunction): Promise<void> {
  const auth = req.headers.authorization;
  if (!auth?.startsWith("Bearer ")) {
    res.status(401).json(fail("需要登录", 401));
    return;
  }
  const raw = auth.slice(7).trim();
  if (!raw) {
    res.status(401).json(fail("需要登录", 401));
    return;
  }
  const verified = await verifyAdminToken(raw);
  if (!verified) {
    res.status(401).json(fail("登录已失效，请重新登录", 401));
    return;
  }
  req.adminAuth = { username: verified.username };
  req.adminUsername = verified.username;
  next();
}
