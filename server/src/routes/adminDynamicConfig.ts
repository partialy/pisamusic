import { Router } from "express";
import {
  deleteDynamicConfig,
  listDynamicConfigs,
  readDynamicConfigById,
  saveDynamicConfig,
} from "../db/dynamicConfigStore";
import { normalizeDynamicConfigId, normalizeDynamicConfigPayload } from "../services/dynamicConfigService";
import { fail, ok } from "../types/response";

export const adminDynamicConfigRouter = Router();

adminDynamicConfigRouter.get("/", async (_req, res) => {
  try {
    return res.json(ok((await listDynamicConfigs())));
  } catch (e) {
    const message = e instanceof Error ? e.message : "读取动态配置失败";
    return res.status(500).json(fail(message, 500));
  }
});

adminDynamicConfigRouter.post("/", async (req, res) => {
  try {
    const result = normalizeDynamicConfigPayload(req.body);
    if (!result.ok) return res.status(400).json(fail(result.msg, 400));
    if ((await readDynamicConfigById(result.value.id))) {
      return res.status(409).json(fail("动态配置已存在", 409));
    }
    return res.json(ok((await saveDynamicConfig(result.value)), "动态配置已保存"));
  } catch (e) {
    const message = e instanceof Error ? e.message : "保存动态配置失败";
    return res.status(500).json(fail(message, 500));
  }
});

adminDynamicConfigRouter.put("/:id", async (req, res) => {
  try {
    const result = normalizeDynamicConfigPayload(req.body, String(req.params.id ?? "").trim());
    if (!result.ok) return res.status(400).json(fail(result.msg, 400));
    if (!(await readDynamicConfigById(result.value.id))) {
      return res.status(404).json(fail("动态配置不存在", 404));
    }
    return res.json(ok((await saveDynamicConfig(result.value)), "动态配置已保存"));
  } catch (e) {
    const message = e instanceof Error ? e.message : "保存动态配置失败";
    return res.status(500).json(fail(message, 500));
  }
});

adminDynamicConfigRouter.delete("/:id", async (req, res) => {
  try {
    const id = normalizeDynamicConfigId(req.params.id);
    if (!id.ok) return res.status(400).json(fail(id.msg, 400));
    const deleted = (await deleteDynamicConfig(id.value));
    if (!deleted) return res.status(404).json(fail("动态配置不存在", 404));
    return res.json(ok(null, "动态配置已删除"));
  } catch (e) {
    const message = e instanceof Error ? e.message : "删除动态配置失败";
    return res.status(500).json(fail(message, 500));
  }
});
