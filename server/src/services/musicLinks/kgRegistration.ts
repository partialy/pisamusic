import { createHash } from "node:crypto";
import { readKgRegistration, writeKgRegistration } from "../../db/kgRegistrationStore";
import type { GatewaySignConfig } from "../gatewaySigner";
import { objectValue } from "./adapter";
import { combineMusicLinkRequests, withMusicLinkRefreshLock } from "./cache";
import { MusicLinkError, type MusicLinkResponse } from "./types";

const DFID_PATTERN = /^[a-zA-Z0-9_-]{1,64}$/;
let current: { scope: string; dfid: string } | undefined;

function parseDfid(value: unknown): string | undefined {
  return typeof value === "string" && DFID_PATTERN.test(value) ? value : undefined;
}

export function configuredKgDfid(): string | undefined {
  return parseDfid(process.env.MUSIC_LINK_KG_DFID?.trim());
}

export function resolveKgDfid(
  registrationUrl: URL, signing: GatewaySignConfig, register: () => Promise<MusicLinkResponse>,
): Promise<string> {
  const scope = createHash("sha256").update(JSON.stringify([registrationUrl.href, signing.as, signing.secret])).digest("hex");
  if (current?.scope === scope) return Promise.resolve(current.dfid);

  const key = `kg-registration:${scope}`;
  return combineMusicLinkRequests(key, async () => {
    async function readStoredDfid() {
      const stored = objectValue(await readKgRegistration());
      return stored.scope === scope ? parseDfid(stored.dfid) : undefined;
    }

    const dfid = await readStoredDfid() ?? await withMusicLinkRefreshLock(key, async () => {
      const stored = await readStoredDfid();
      if (stored) return stored;
      const response = await register();
      const payload = objectValue(response.body);
      const registered = parseDfid(objectValue(payload.data).dfid);
      if (response.status < 200 || response.status >= 300 || Number(payload.error_code ?? 0) !== 0 || !registered) {
        throw new MusicLinkError(502, "酷狗设备注册未返回有效 dfid");
      }
      await writeKgRegistration({ scope, dfid: registered });
      return registered;
    });
    current = { scope, dfid };
    return dfid;
  });
}
