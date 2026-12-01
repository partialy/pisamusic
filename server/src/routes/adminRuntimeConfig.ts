import { Router } from "express";
import { configManager, type RuntimeConfigManager } from "../config/configManager";
import type { ConfigChange } from "../config/configTypes";
import { fail, ok } from "../types/response";

export function createAdminRuntimeConfigRouter(manager: RuntimeConfigManager = configManager): Router {
  const router = Router();

  router.get("/", (_req, res) => {
    try {
      const items = manager.getAllDTOs();
      const snapshot = manager.getAdminSnapshot();
      res.json(
        ok({
          items,
          snapshot,
        }),
      );
    } catch (e) {
      const message = e instanceof Error ? e.message : "获取运行时配置失败";
      res.status(500).json(fail(message, 500));
    }
  });

  router.patch("/", async (req, res) => {
    try {
      const rawChanges = req.body?.changes;
      if (!Array.isArray(rawChanges) || rawChanges.length === 0) {
        res.status(400).json(fail("changes 列表不能为空", 400));
        return;
      }

      const changes: ConfigChange[] = rawChanges.map((item) => ({
        key: String(item?.key ?? "").trim(),
        value: item?.value,
      }));

      const result = await manager.setManyFromAdmin(changes);
      res.json(ok(result));
    } catch (e) {
      const message = e instanceof Error ? e.message : "修改运行时配置失败";
      res.status(400).json(fail(message, 400));
    }
  });

  router.put("/secrets", async (req, res) => {
    try {
      const rawChanges = req.body?.changes;
      if (!Array.isArray(rawChanges) || rawChanges.length === 0) {
        res.status(400).json(fail("changes 列表不能为空", 400));
        return;
      }

      const changes: ConfigChange[] = rawChanges.map((item) => ({
        key: String(item?.key ?? "").trim(),
        value: item?.value,
      }));

      const result = await manager.setSecretsFromAdmin(changes);
      res.json(ok(result));
    } catch (e) {
      const message = e instanceof Error ? e.message : "修改敏感配置失败";
      res.status(400).json(fail(message, 400));
    }
  });

  return router;
}

export const adminRuntimeConfigRouter = createAdminRuntimeConfigRouter();
