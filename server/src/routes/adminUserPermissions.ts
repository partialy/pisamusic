import { Router, type Response } from "express";
import {
  getAdminUserPermissionsGlobal,
  getAdminUserPermissionsPage,
  saveAdminBatchUserPermissions,
  saveAdminUserPermission,
  saveAdminUserPermissionsGlobal,
  UserPermissionValidationError,
} from "../services/userPermissionService";
import { fail, ok } from "../types/response";

export const adminUserPermissionsRouter = Router();

function handleError(res: Response, error: unknown, fallback: string) {
  if (error instanceof UserPermissionValidationError) {
    return res.status(error.statusCode).json(fail(error.message, error.statusCode));
  }
  const message = error instanceof Error ? error.message : fallback;
  return res.status(500).json(fail(message, 500));
}

adminUserPermissionsRouter.get("/global", async (_req, res) => {
  try {
    return res.json(ok(await getAdminUserPermissionsGlobal()));
  } catch (error) {
    return handleError(res, error, "读取全局用户权限失败");
  }
});

adminUserPermissionsRouter.put("/global", async (req, res) => {
  try {
    return res.json(ok(await saveAdminUserPermissionsGlobal(req.body), "全局下载权限已更新"));
  } catch (error) {
    return handleError(res, error, "保存全局用户权限失败");
  }
});

adminUserPermissionsRouter.get("/users", async (req, res) => {
  try {
    return res.json(ok(await getAdminUserPermissionsPage(req.query as Record<string, unknown>)));
  } catch (error) {
    return handleError(res, error, "读取账号权限列表失败");
  }
});

adminUserPermissionsRouter.put("/users/batch", async (req, res) => {
  try {
    return res.json(ok(await saveAdminBatchUserPermissions(req.body), "批量账号下载权限已更新"));
  } catch (error) {
    return handleError(res, error, "批量更新账号下载权限失败");
  }
});

adminUserPermissionsRouter.put("/users/:userId", async (req, res) => {
  try {
    return res.json(ok(await saveAdminUserPermission(req.params.userId, req.body), "账号下载权限已更新"));
  } catch (error) {
    return handleError(res, error, "更新账号下载权限失败");
  }
});
