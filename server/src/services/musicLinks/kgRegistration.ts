import { createHash } from "node:crypto";
import { readKgRegistration, writeKgRegistration, type KgRegistrationSource } from "../../db/kgRegistrationStore";
import type { GatewaySignConfig } from "../gatewaySigner";
import { objectValue } from "./adapter";
import { combineMusicLinkRequests, withMusicLinkRefreshLock } from "./cache";
import { MusicLinkError, type MusicLinkResponse } from "./types";

const DFID_PATTERN = /^[a-zA-Z0-9_-]{1,64}$/;
const currentBySource = new Map<KgRegistrationSource, { scope: string; dfid: string }>();

function parseDfid(value: unknown): string | undefined {
  return typeof value === "string" && DFID_PATTERN.test(value) ? value : undefined;
}

export function configuredKgDfid(value: string): string | undefined {
  return parseDfid(value.trim());
}

export function clearKgDfidMemoryCache(source?: KgRegistrationSource): void {
  if (source) currentBySource.delete(source);
  else currentBySource.clear();
}

export function resolveKgDfid(
  registrationUrl: URL,
  signing: GatewaySignConfig,
  register: () => Promise<MusicLinkResponse>,
  source: KgRegistrationSource = "kg",
): Promise<string> {
  const scope = createHash("sha256")
    .update(JSON.stringify([source, registrationUrl.href, signing.as, signing.secret]))
    .digest("hex");
  const cached = currentBySource.get(source);
  if (cached?.scope === scope) return Promise.resolve(cached.dfid);

  const key = `kg-registration:${source}:${scope}`;
  return combineMusicLinkRequests(key, async () => {
    async function readStoredDfid() {
      const stored = objectValue(await readKgRegistration(source));
      return stored.scope === scope ? parseDfid(stored.dfid) : undefined;
    }

    const dfid = await readStoredDfid() ?? await withMusicLinkRefreshLock(key, async () => {
      const stored = await readStoredDfid();
      if (stored) return stored;
      const response = await register();
      const payload = objectValue(response.body);
      const registered = parseDfid(objectValue(payload.data).dfid);
      const statusOk = payload.status === undefined || Number(payload.status) === 1;
      if (response.status < 200 || response.status >= 300 || !statusOk || Number(payload.error_code ?? 0) !== 0 || !registered) {
        throw new MusicLinkError(502, source === "kg-lite" ? "酷狗概念版设备注册未返回有效 dfid" : "酷狗设备注册未返回有效 dfid");
      }
      await writeKgRegistration({ scope, dfid: registered }, source);
      return registered;
    });
    currentBySource.set(source, { scope, dfid });
    return dfid;
  });
}
