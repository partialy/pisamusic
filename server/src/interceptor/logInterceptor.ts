import { Request, Response, NextFunction } from "express";
import { getRequestId } from "../middleware/requestId";

export const logInterceptor = (req: Request, res: Response, next: NextFunction) => {
  const reqId = getRequestId(req, res);
  console.log(`[${new Date().toLocaleString("zh-CN", { timeZone: "Asia/Shanghai" })}] [${reqId}] [${req.method}] ${req.url}`);
  next();
};
