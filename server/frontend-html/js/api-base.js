/**
 * PisaMusic 官网统一 API 基址与跨源下载归因工具
 *
 * 默认行为：
 * - 固定官网域名或静态部署时直连 https://pm.hs.partialy.cn；
 * - 本地开发（localhost / 127.0.0.1 / ::1 / IP）或与 API 同源时默认走相对路径；
 * - 支持通过 window.__PM_API_BASE__ = "" 或 <meta name="pm-api-base" content="" /> 强制切换为同源反代。
 */
(function () {
  "use strict";

  const DEFAULT_API_ORIGIN = "https://pm.hs.partialy.cn";
  const OFFICIAL_SITE_HOST = "pisamusic.partialy.cn";
  const SHARE_CODE_RE = /^[A-Za-z0-9]{6}$/;
  const CONFIRMED_STORAGE_KEY = "pm_app_share_confirmed";
  const ATTRIBUTION_WINDOW_MS = 7 * 24 * 60 * 60 * 1000;

  function normalizeOrigin(value) {
    if (typeof value !== "string") return "";
    const trimmed = value.trim();
    if (!trimmed || trimmed === "/") return "";
    try {
      const url = new URL(trimmed);
      if (url.protocol !== "http:" && url.protocol !== "https:") return "";
      return url.origin;
    } catch {
      return "";
    }
  }

  function resolveApiBase() {
    if (typeof window.__PM_API_BASE__ === "string") {
      return normalizeOrigin(window.__PM_API_BASE__);
    }

    if (typeof document !== "undefined") {
      const meta = document.querySelector('meta[name="pm-api-base"]');
      if (meta) {
        const content = meta.getAttribute("content");
        if (content === "" || content === "/") return "";
        const normalized = normalizeOrigin(content);
        if (normalized) return normalized;
      }
    }

    const hostname = (window.location.hostname || "").toLowerCase();
    if (
      !hostname ||
      hostname === "localhost" ||
      hostname === "127.0.0.1" ||
      hostname === "::1" ||
      hostname === "[::1]" ||
      /^\d+\.\d+\.\d+\.\d+$/.test(hostname)
    ) {
      return "";
    }

    if (window.location.origin === DEFAULT_API_ORIGIN) {
      return "";
    }

    return DEFAULT_API_ORIGIN;
  }

  function apiUrl(path) {
    if (typeof path !== "string" || !path) return path;
    if (/^https?:\/\//i.test(path)) return path;
    const normalizedPath = path.startsWith("/") ? path : `/${path}`;
    const apiBase = resolveApiBase();
    return apiBase ? `${apiBase}${normalizedPath}` : normalizedPath;
  }

  function readConfirmedShareCode() {
    try {
      const raw = window.localStorage.getItem(CONFIRMED_STORAGE_KEY);
      if (!raw) return "";
      const current = JSON.parse(raw);
      const now = Date.now();
      if (
        current &&
        SHARE_CODE_RE.test(current.code) &&
        Number.isSafeInteger(current.sequence) &&
        Number.isSafeInteger(current.openedAt) &&
        current.openedAt <= now + 30000 &&
        now - current.openedAt <= ATTRIBUTION_WINDOW_MS
      ) {
        return current.code;
      }
    } catch {
      /* 存储受限时忽略本地归因缓存。 */
    }
    return "";
  }

  function buildDownloadUrl(platform, { backup = false } = {}) {
    const apiBase = resolveApiBase();
    const rawEndpoint = apiUrl(`/api/config/download/${platform}`);
    const target = new URL(rawEndpoint, window.location.origin);
    if (backup) target.searchParams.set("route", "backup");
    const params = new URLSearchParams(window.location.search);

    if (params.has("code")) {
      const code = params.get("code") || "";
      target.searchParams.set(
        "code",
        SHARE_CODE_RE.test(code) && params.getAll("code").length === 1 ? code : "invalid"
      );
    } else {
      const confirmedCode = readConfirmedShareCode();
      if (confirmedCode) {
        target.searchParams.set("code", confirmedCode);
      }
    }

    const hostname = (window.location.hostname || "").toLowerCase();
    if (apiBase && hostname === OFFICIAL_SITE_HOST) {
      target.searchParams.set("site", OFFICIAL_SITE_HOST);
    }

    return apiBase ? target.toString() : `${target.pathname}${target.search}`;
  }

  window.__PM_OFFICIAL_SITE_HOST__ = OFFICIAL_SITE_HOST;
  window.__pmGetApiBase = resolveApiBase;
  window.__pmApiUrl = apiUrl;
  window.__pmReadConfirmedShareCode = readConfirmedShareCode;
  window.__pmBuildDownloadUrl = buildDownloadUrl;
})();
