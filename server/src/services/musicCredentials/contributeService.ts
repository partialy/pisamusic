import { createHash } from "node:crypto";
import { getAppDb } from "../../db/appDb";
import { MusicCredentialStore } from "../../db/musicCredentialStore";
import type { PublicUser } from "../../db/userStore";
import { resolveCredentialFingerprint, validateContributedCookie } from "./fingerprint";
import { isCredentialSource } from "./pool";

export class CredentialContributeError extends Error {
  constructor(
    message: string,
    public readonly status = 400,
    public readonly code = status,
  ) {
    super(message);
  }
}

function resolveUserDisplayName(user: PublicUser): string {
  const email = user.email?.trim() ?? "";
  if (email && !email.endsWith("@phone.invalid")) return [...email].slice(0, 128).join("");
  const phone = user.phone?.trim() ?? "";
  if (phone) return [...phone].slice(0, 128).join("");
  const username = user.username?.trim() ?? "";
  if (username) return [...username].slice(0, 128).join("");
  return [...user.id].slice(0, 128).join("");
}

export async function contributeUserCredential(user: PublicUser, body: unknown) {
  if (!body || typeof body !== "object" || Array.isArray(body)) {
    throw new CredentialContributeError("请求参数无效", 400, 400);
  }
  const input = body as Record<string, unknown>;
  if (!isCredentialSource(input.source)) {
    throw new CredentialContributeError("暂不支持该音源投稿", 400, 400);
  }
  const source = input.source;
  if (typeof input.cookie !== "string" || !input.cookie.trim()) {
    throw new CredentialContributeError("账号凭据不能为空", 400, 400);
  }
  let cookie: string;
  try {
    cookie = validateContributedCookie(source, input.cookie);
  } catch (err) {
    throw new CredentialContributeError(err instanceof Error ? err.message : "Cookie 格式无效", 400, 400);
  }

  const fingerprint =
    resolveCredentialFingerprint(source, cookie, input.accountId) ??
    createHash("sha256").update(`${source}:raw:${cookie}`, "utf8").digest("hex");

  const name = resolveUserDisplayName(user);
  const store = new MusicCredentialStore(getAppDb());
  const result = await store.createContributed({
    source,
    name,
    cookie,
    submittedByUserId: user.id,
    accountFingerprint: fingerprint,
  });
  if (!result.created) {
    throw new CredentialContributeError("请勿重复投稿，如需取消投稿请前往反馈提交", 409, 409);
  }
  return {
    id: result.id,
    source,
    name,
    enabled: false,
  };
}
