import { Router, type Response } from "express";
import {
  getAdminPermissionPolicies,
  getAdminUserPermissionDetail,
  getAdminUserPermissionsPage,
  saveAdminBatchPermissionTarget,
  saveAdminPermissionDefaults,
  saveAdminPermissionVip,
  saveAdminUserPermissionBundle,
  UserPermissionValidationError,
} from "../services/userPermissionService";
import { fail, ok } from "../types/response";

export const adminPermissionsRouter = Router();

function handleError(res: Response, error: unknown, fallback: string) {
  if (error instanceof UserPermissionValidationError) {
    return res.status(error.statusCode).json(fail(error.message, error.statusCode));
  }
  const message = error instanceof Error ? error.message : fallback;
  return res.status(500).json(fail(message, 500));
}

adminPermissionsRouter.get("/policies", async (_req, res) => {
  try {
    return res.json(ok(await getAdminPermissionPolicies()));
  } catch (error) {
    return handleError(res, error, "读取权限策略失败");
  }
});

adminPermissionsRouter.put("/defaults", async (req, res) => {
  try {
    return res.json(ok(await saveAdminPermissionDefaults(req.body), "基础默认权限已保存"));
  } catch (error) {
    return handleError(res, error, "保存基础默认权限失败");
  }
});

adminPermissionsRouter.put("/vip", async (req, res) => {
  try {
    return res.json(ok(await saveAdminPermissionVip(req.body), "VIP 特权已保存"));
  } catch (error) {
    return handleError(res, error, "保存 VIP 特权失败");
  }
});

adminPermissionsRouter.get("/users", async (req, res) => {
  try {
    return res.json(ok(await getAdminUserPermissionsPage(req.query as Record<string, unknown>)));
  } catch (error) {
    return handleError(res, error, "读取用户权限列表失败");
  }
});

adminPermissionsRouter.put("/users/batch", async (req, res) => {
  try {
    return res.json(ok(await saveAdminBatchPermissionTarget(req.body), "批量用户权限已更新"));
  } catch (error) {
    return handleError(res, error, "批量更新用户权限失败");
  }
});

adminPermissionsRouter.get("/users/:userId", async (req, res) => {
  try {
    return res.json(ok(await getAdminUserPermissionDetail(req.params.userId)));
  } catch (error) {
    return handleError(res, error, "读取用户权限详情失败");
  }
});

adminPermissionsRouter.put("/users/:userId", async (req, res) => {
  try {
    return res.json(ok(await saveAdminUserPermissionBundle(req.params.userId, req.body), "用户权限已保存"));
  } catch (error) {
    return handleError(res, error, "保存用户权限失败");
  }
});
