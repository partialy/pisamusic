import type { DbClient } from "../../db/core/types";
import { readAppConfig } from "../../db/configStore";
import { buildMusicCredentialBase } from "../musicLinks/adapter";
import type { RefreshResponse } from "../musicCredentials/refreshResponse";
import { refreshMusicCredential } from "../musicCredentials/refresh";
import { encryptCredential, decryptCredential } from "../musicCredentials/secret";
import { probeMusicMediaHealth } from "../musicLinks/mediaProbe";
import { resolveFreshMusicLink } from "../musicLinks/service";
import type { LinkSource, MusicLinkRequest } from "../musicLinks/types";
import type { TaskHandler, TaskType } from "./types";
import { growthSettlementHandler } from "../musicCredentials/contributorGrowthJobs";
import { contributionCheckHandler, contributionRewardHandler } from "../musicCredentials/contributionJobs";

interface ProbeRow {
  id: string; task_id: string; source: LinkSource; credential_id: string | null; url_encrypted: string;
  song_id: string | null; quality: string | null; fetched_at: number | null; first_checked_at: number | null;
  last_success_at: number | null; first_failed_at: number | null; last_probe_at: number | null;
  completed_at: number | null; success_count: number; failure_count: number; consecutive_failures: number;
  end_reason: string | null; gaps_json: string;
}
export function taskHandlers(db: DbClient): Record<TaskType, TaskHandler> {
  return {
    CREDENTIAL_VIP_CHECK: contributionCheckHandler(db),
    CREDENTIAL_REWARD_SETTLEMENT: contributionRewardHandler(db),
    CREDENTIAL_GROWTH_SETTLEMENT: growthSettlementHandler(db),
    COOKIE_REFRESH: async (task, signal) => {
      const { credentialId } = JSON.parse(task.config_json) as { credentialId: string };
      const { bootstrap } = await readAppConfig();
      let response: RefreshResponse | undefined;
      const result = await refreshMusicCredential(db, credentialId, source => buildMusicCredentialBase(source, bootstrap), bootstrap.gatewaySign, { signal, fence: task, onResponse: value => { response = value; } });
      const detail: Record<string, unknown> = { reason: result.reason, credentialId, taskRevision: task.revision };
      if (response && task.lease_owner) {
        try { detail.responseEncrypted = encryptCredential(JSON.stringify(response), "refresh-response:" + credentialId + ":" + task.lease_owner); }
        catch { detail.responseUnavailable = true; }
      }
      return { success: result.success, detail };
    },
    LINK_HEALTH_CHECK: async (task, signal) => {
      const config = JSON.parse(task.config_json) as { source: LinkSource; mode: string; urlEncrypted?: string; request?: MusicLinkRequest; credentialId?: string };
      const session = await db.queryOne<ProbeRow>("SELECT * FROM link_probe_sessions WHERE task_id=?", [task.id]);
      if (!session) {
        let url: string, credentialId: string | undefined, fetchedAt: number | null = null;
        try {
          if (config.mode === "url") url = decryptCredential(config.urlEncrypted!, "probe-input:" + task.id);
          else {
            const result = await resolveFreshMusicLink(config.request!, config.credentialId);
            url = result.url; credentialId = result.credentialId; fetchedAt = Date.now();
          }
        } catch { return { success: false, terminal: "failed", detail: { reason: "初始化媒体链接失败" } }; }
        const encrypted = encryptCredential(url, "link-probe:" + task.id);
        return { success: true, nextDelayMs: 0, detail: { phase: "initialized" }, commit: async tx => {
          await tx.execute("INSERT INTO link_probe_sessions(id,task_id,source,credential_id,url_encrypted,song_id,quality,fetched_at,success_count,failure_count,consecutive_failures,gaps_json) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)",
            [task.id, task.id, config.source, credentialId ?? null, encrypted, config.request?.id ?? null, config.request?.value ?? null, fetchedAt, 0, 0, 0, "[]"]);
        }};
      }
      const url = decryptCredential(session.url_encrypted, "link-probe:" + task.id);
      const status = await probeMusicMediaHealth(url, session.source, [], signal);
      const now = Date.now(), good = status === "available";
      const failures = good ? 0 : Number(session.consecutive_failures) + 1;
      const definite = status === "host" || status === 401 || status === 403 || status === 404 || status === 410;
      const terminal = !good && (definite || failures >= 3);
      const reason = terminal ? definite ? "unavailable" : "probe_error" : null;
      const firstFailed = good ? null : session.first_failed_at ?? now;
      const gaps = JSON.parse(session.gaps_json) as Array<{ from: number; to: number }>;
      const expected = Number(session.consecutive_failures) > 0 ? 10000 : Number(task.interval_ms);
      if (session.last_probe_at && now - Number(session.last_probe_at) > expected + 5000) gaps.push({ from: Number(session.last_probe_at), to: now });
      return {
        success: good, terminal: terminal ? definite ? "completed" : "failed" : undefined,
        nextDelayMs: !good && !terminal ? 10000 : undefined,
        detail: { status, consecutiveFailures: failures, reason },
        commit: async tx => {
          await tx.execute("UPDATE link_probe_sessions SET first_checked_at=COALESCE(first_checked_at,?),last_probe_at=?,last_success_at=?,first_failed_at=?,success_count=success_count+?,failure_count=failure_count+?,consecutive_failures=?,completed_at=?,end_reason=?,gaps_json=? WHERE task_id=?",
            [now, now, good ? now : session.last_success_at, firstFailed, good ? 1 : 0, good ? 0 : 1, failures, terminal ? now : null, reason, JSON.stringify(gaps), task.id]);
        },
      };
    },
  };
}
