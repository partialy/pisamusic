import { useEffect, useState } from "react";
import { H5_PAGE_MANIFEST, type H5PageManifestItem } from "../pages/manifest";
import { useAdminPreviewContext } from "./previewBridge";
import { requestHostPublicApi } from "./hostBridge";

export type H5NavConfig = {
  enabled: boolean;
  pageSwitches: Record<string, boolean>;
  updatedAt?: number;
};

const SORTED_MANIFEST_PAGES = [...H5_PAGE_MANIFEST].sort((a, b) => a.sortOrder - b.sortOrder);

let cachedNavConfig: H5NavConfig | null = null;
let inflightNavPromise: Promise<H5NavConfig | null> | null = null;
let lastNavFailureAt = 0;
const NAV_FAILURE_COOLDOWN_MS = 10_000;

function normalizeNavConfig(raw: unknown): H5NavConfig | null {
  if (!raw || typeof raw !== "object" || Array.isArray(raw)) return null;
  const obj = raw as Record<string, unknown>;
  if (typeof obj.enabled !== "boolean") return null;
  const pageSwitches: Record<string, boolean> = {};
  if (obj.pageSwitches && typeof obj.pageSwitches === "object" && !Array.isArray(obj.pageSwitches)) {
    for (const [key, val] of Object.entries(obj.pageSwitches as Record<string, unknown>)) {
      if (typeof val === "boolean") {
        pageSwitches[key] = val;
      }
    }
  }
  return {
    enabled: obj.enabled,
    pageSwitches,
    updatedAt: typeof obj.updatedAt === "number" ? obj.updatedAt : undefined,
  };
}

export async function fetchH5NavConfig(forceRefresh = false): Promise<H5NavConfig | null> {
  if (!forceRefresh && cachedNavConfig) {
    return cachedNavConfig;
  }
  if (!forceRefresh && lastNavFailureAt && Date.now() - lastNavFailureAt < NAV_FAILURE_COOLDOWN_MS) {
    return null;
  }
  if (!forceRefresh && inflightNavPromise) {
    return inflightNavPromise;
  }

  const run = async (): Promise<H5NavConfig | null> => {
    try {
      const normalized = normalizeNavConfig(await requestHostPublicApi("/api/config/h5-nav"));
      if (normalized) {
        cachedNavConfig = normalized;
        lastNavFailureAt = 0;
      } else {
        lastNavFailureAt = Date.now();
      }
      return normalized;
    } catch {
      lastNavFailureAt = Date.now();
      return null;
    } finally {
      if (inflightNavPromise === promise) {
        inflightNavPromise = null;
      }
    }
  };

  const promise = run();
  inflightNavPromise = promise;
  return promise;
}

export function resolveVisibleNavPages(config: H5NavConfig | null): H5PageManifestItem[] {
  if (config && config.enabled === false) {
    return [];
  }
  return SORTED_MANIFEST_PAGES.filter((page) => {
    const configured = config?.pageSwitches[page.key];
    return typeof configured === "boolean" ? configured : page.status === "ready";
  });
}

export function useH5NavPages(): {
  pages: H5PageManifestItem[];
  visible: boolean;
} {
  const { isPreview, state } = useAdminPreviewContext();
  const [remoteConfig, setRemoteConfig] = useState<H5NavConfig | null>(() => cachedNavConfig);

  const previewNavConfig = isPreview ? state.navConfig : undefined;

  useEffect(() => {
    if (previewNavConfig) return;
    let active = true;
    void fetchH5NavConfig().then((next) => {
      if (active && next) {
        setRemoteConfig(next);
      }
    });
    return () => {
      active = false;
    };
  }, [previewNavConfig]);

  const effectiveConfig = previewNavConfig ?? remoteConfig;
  const pages = resolveVisibleNavPages(effectiveConfig);
  return {
    pages,
    visible: pages.length > 0,
  };
}
