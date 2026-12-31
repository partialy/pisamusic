import type { NextFunction, Request, Response } from "express";
import { PERMISSION_DENIED_MESSAGE, type PermissionModuleKey } from "../config/accessPolicy";
import { resolveUserPermissions } from "../db/userPermissionStore";
import { tokenFromRequest, verifyUserToken, type UserAuthedRequest } from "./requireUserJwt";
import { fail } from "../types/response";

export function permissionDeniedResponse(res: Response, permissionKey: PermissionModuleKey) {
  return res.status(403).json({
    ...fail(PERMISSION_DENIED_MESSAGE, 403),
    data: {
      errorCode: "PERMISSION_DENIED",
      permissionKey,
    },
  });
}

/**
 * 模块准入校验中间件：
 * - 若前置已通过 requireUserJwt，直接使用 req.userAuth.userId；
 * - 否则尝试解析可选 Bearer Token（无 Token 按游客默认权限裁决）。
 */
export function requireModulePermission(
  moduleKey: PermissionModuleKey,
  options?: {
    exemptUser?: (userId: string) => Promise<boolean> | boolean;
  },
) {
  return async (req: Request, res: Response, next: NextFunction) => {
    try {
      let userId: string | null = (req as UserAuthedRequest).userAuth?.userId ?? null;
      if (!userId) {
        const rawToken = tokenFromRequest(req);
        if (rawToken) {
          const user = await verifyUserToken(rawToken);
          userId = user?.id ?? null;
        }
      }
      if (userId && options?.exemptUser && (await options.exemptUser(userId))) {
        next();
        return;
      }
      const permissions = await resolveUserPermissions(userId);
      if (!permissions.modules[moduleKey]) {
        permissionDeniedResponse(res, moduleKey);
        return;
      }
      next();
    } catch (error) {
      next(error);
    }
  };
}
