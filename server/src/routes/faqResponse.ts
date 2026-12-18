import type { Request, Response, RequestHandler } from "express";
import { FaqError } from "../services/faqCommon";
import { PmDocValidationError } from "../services/pmDocService";
import { ok, fail } from "../types/response";

export function faqResponse(handler: (req: Request) => Promise<unknown>, message = "ok"): RequestHandler {
  return async (req: Request, res: Response) => {
    res.set("Cache-Control", "no-store");
    try {
      return res.json(ok(await handler(req), message));
    } catch (e) {
      if (e instanceof FaqError || e instanceof PmDocValidationError) {
        return res.status(e.status).json(fail(e.message, e.status));
      }
      console.error("[faq] 请求失败", e);
      return res.status(500).json(fail("常见问题操作失败，请稍后重试", 500));
    }
  };
}
