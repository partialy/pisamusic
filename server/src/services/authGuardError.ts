import type { Response } from "express";
import { fail } from "../types/response";
export class AuthGuardError extends Error {
  constructor(public readonly status: number, public readonly errorKey: string, message: string, public readonly retryAfterSeconds?: number) { super(message); }
}
export function respondAuthGuardError(res: Response, error: unknown): boolean {
  if (!(error instanceof AuthGuardError)) return false;
  if (error.retryAfterSeconds) res.setHeader("Retry-After", String(error.retryAfterSeconds));
  res.status(error.status).json({...fail(error.message,error.status), errorKey:error.errorKey, retryAfterSeconds:error.retryAfterSeconds});
  return true;
}
