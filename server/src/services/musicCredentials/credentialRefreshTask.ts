import { readCredentialAuthorization } from "../../db/musicCredentialAuthorizationStore";
import type { DbClient } from "../../db/core/types";
import { MusicCredentialStore } from "../../db/musicCredentialStore";
import { readLoginSettings } from "../../db/system/musicCredentialLoginSettingsStore";
import { readAppConfig, type BootstrapConfig } from "../../db/configStore";
import { buildMusicCredentialBase } from "../musicLinks/adapter";
import { resolveLoginGatewaySign } from "./loginSession";
import { CredentialRefreshError, checkQqRefreshSession } from "./qqRefresh";
import { prepareCredentialRefresh } from "./refresh";
import { diagnoseCredential, isDiagnosticSource } from "./diagnosticUpstream";
import type { RefreshResponse } from "./refreshResponse";
import { CredentialKeyError, encryptCredential } from "./secret";
import { defaultRefreshSchedule, refreshConfig, scheduledRefreshAt, type RefreshConfig, type RefreshSchedule } from "./credentialRefreshSchedule";
import type { TaskHandler, TaskResult } from "../scheduledTasks/types";

async function qqTarget(db: DbClient, bootstrap: BootstrapConfig) {
  const settings = await readLoginSettings(db, "qq");
  if (settings.baseUrl) {
    const base = new URL(settings.baseUrl);
    return { base, signing: resolveLoginGatewaySign(base, bootstrap) };
  }
  const configured = bootstrap.musicSources?.sources.qq.serviceBaseUrl || bootstrap.endpoints.msBaseUrl;
  if (!configured) throw new CredentialRefreshError("QQ 刷新服务未配置", "configuration");
  const gateway = new URL(configured);
  if (gateway.protocol !== "https:" || gateway.username || gateway.password || gateway.search || gateway.hash) {
    throw new CredentialRefreshError("QQ 刷新网关地址无效", "configuration");
  }
  if (!gateway.pathname.endsWith("/")) gateway.pathname += "/";
  const base = gateway.pathname.endsWith("/qq/") ? gateway : new URL("qq/", gateway);
  return { base, signing: resolveLoginGatewaySign(base, bootstrap) };
}

function retry(config: RefreshConfig, error: CredentialRefreshError, detail: Record<string, unknown>): TaskResult {
  const failures = (config.failures ?? 0) + 1;
  const delays = [5, 15, 30];
  const pauseReason = error.kind === "reauthorize" || error.kind === "configuration" ? error.kind
    : failures > delays.length ? "retry_exhausted" : undefined;
  const pause = pauseReason !== undefined;
  const nextDelayMs = pause ? undefined : Math.max(error.retryAfterMs ?? 0, delays[failures - 1]! * 60000 + Math.floor(Math.random() * 60000));
  const phase = config.phase ?? (error.kind === "uncertain" ? "uncertain" : undefined);
  return { success: false, pause, nextDelayMs, config: { ...config, failures, phase, pauseReason },
    detail: { ...detail, reason: error.message, failureKind: error.kind, failures, nextDelayMs } };
}

export function credentialRefreshHandler(db: DbClient): TaskHandler {
  return async (task, signal) => {
    const config = refreshConfig(task), { credentialId } = config, store = new MusicCredentialStore(db);
    let response: RefreshResponse | undefined;
    const detail = (reason?: string): Record<string, unknown> => {
      const data: Record<string, unknown> = { credentialId, reason };
      if (response && task.lease_owner) {
        try { data.responseEncrypted = encryptCredential(JSON.stringify(response), "refresh-response:" + credentialId + ":" + task.lease_owner); }
        catch { data.responseUnavailable = true; }
      }
      return data;
    };
    let current;
    try { current = await store.readSecret(credentialId); }
    catch (error) {
      const safe = error instanceof CredentialKeyError ? new CredentialRefreshError("凭据加密配置异常", "configuration")
        : new CredentialRefreshError("凭据暂时无法读取", "retry");
      return retry(config, safe, detail());
    }
    if (!current || !current.row.enabled) return { success: false, pause: true, config: { ...config, pauseReason: "credential" }, detail: detail("账号不存在或已停用") };
    if((await readCredentialAuthorization(db,credentialId))?.auto_sync)return {success:false,pause:true,config:{...config,pauseReason:"credential"},detail:detail("客户端负责凭据刷新")};
    try {
      const { bootstrap } = await readAppConfig();
      const qq = current.row.source === "qq" ? await qqTarget(db, bootstrap) : undefined;
      const schedule = task.schedule_type === "once" ? defaultRefreshSchedule(current.row.source) : task as RefreshSchedule;
      if (qq && config.phase) {
        const check = await checkQqRefreshSession(current.cookie, qq, { signal });
        if (check === undefined) throw new CredentialRefreshError("QQ 登录复验暂不可用", "uncertain");
        if (config.phase === "verify") {
          if (check) throw new CredentialRefreshError("QQ 新凭据复验已过期，请重新授权", "reauthorize");
          return { success: true, config: { credentialId }, recurring: schedule,
            nextRunAt: Math.max(Date.now(), config.normalNextAt ?? scheduledRefreshAt("qq", schedule, current.cookie)),
            detail: detail("QQ 新凭据复验通过") };
        }
      }
      if (!qq && config.phase === "uncertain" && isDiagnosticSource(current.row.source)) {
        const check = await diagnoseCredential(current.row.source, "login", current.cookie, bootstrap, { signal, credential: current });
        if (check.status === "unavailable") throw new CredentialRefreshError("音源登录暂无法确认", "uncertain");
        if (check.status === "invalid") throw new CredentialRefreshError("账号凭据无法验证，请重新授权", "reauthorize");
      }
      const cookie = await prepareCredentialRefresh(db, current, source => buildMusicCredentialBase(source, bootstrap), bootstrap.gatewaySign,
        { signal, qq, onResponse: value => { response = value; } });
      const next = scheduledRefreshAt(current.row.source, schedule, cookie);
      if (qq) {
        const check = await checkQqRefreshSession(cookie, qq, { signal });
        if (check) throw new CredentialRefreshError("QQ 返回的新凭据已过期，请重新授权", "reauthorize");
        if (check === undefined) {
          return { success: true, config: { credentialId, phase: "verify", normalNextAt: next }, recurring: schedule,
            nextDelayMs: 300000, detail: detail("QQ 已换票，等待登录复验"), ...store.prepareRefreshWrite(current.row, cookie) };
        }
      }
      return { success: true, config: { credentialId }, recurring: schedule, nextRunAt: next,
        detail: detail("刷新成功"), ...store.prepareRefreshWrite(current.row, cookie) };
    } catch (error) {
      const safe = error instanceof CredentialRefreshError ? error : new CredentialRefreshError("音源刷新暂不可用", "uncertain");
      return { ...retry(config, safe, detail()), ...store.prepareRefreshFailure(current.row) };
    }
  };
}
