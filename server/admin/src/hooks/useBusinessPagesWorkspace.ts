import { useCallback, useEffect } from "react";
import { message } from "antd";
import {
  fetchBusinessDomainConfig,
  fetchBusinessPagesManifest,
  fetchBusinessPagesNavConfig,
  issueAdminPreviewToken,
  saveBusinessDomainConfig,
  saveBusinessPagesNavConfig,
} from "../api/businessPages";
import { useAdminLayout } from "../layouts/AdminLayoutContext";
import type { AdminPreviewTokenResult, BusinessPagesManifestResult, H5NavConfig, H5PageManifestItem } from "../types/businessPages";
import { useAdminWorkspaceStore } from "./useAdminWorkspaceStore";

type NavDraft = Pick<H5NavConfig, "enabled" | "pageSwitches">;

type Workspace = {
  domain?: string;
  domainDraft?: string;
  domainLoading: boolean;
  domainSaving: boolean;
  domainError?: string;
  nav?: H5NavConfig;
  navDraft?: NavDraft;
  navLoading: boolean;
  navSaving: boolean;
  navError?: string;
  manifest?: BusinessPagesManifestResult;
  manifestRevision: number;
  manifestLoading: boolean;
  manifestError?: string;
  preview?: AdminPreviewTokenResult;
  previewRevision: number;
  previewLoading: boolean;
  previewError?: string;
  search: string;
  category: string;
  selectedKey: string;
};

const ROUTE = "businessPages";
const INITIAL: Workspace = {
  domainLoading: false,
  domainSaving: false,
  navLoading: false,
  navSaving: false,
  manifestRevision: 0,
  manifestLoading: false,
  previewRevision: 0,
  previewLoading: false,
  search: "",
  category: "all",
  selectedKey: "quota-rules",
};

const errorText = (error: unknown, fallback: string) => error instanceof Error ? error.message : fallback;
const cleanDomain = (domain: string) => domain.trim().replace(/\/+$/, "");

export function resolvePageNavEnabled(page: H5PageManifestItem, config: NavDraft) {
  return config.pageSwitches[page.key] ?? (page.status === "ready");
}

function isDomainDirty({ domain, domainDraft }: Workspace) {
  return domain !== undefined && domainDraft !== undefined && cleanDomain(domainDraft) !== domain;
}

function isNavDirty({ nav, navDraft }: Workspace) {
  if (!nav || !navDraft) return false;
  return nav.enabled !== navDraft.enabled || Object.entries(navDraft.pageSwitches)
    .some(([key, value]) => nav.pageSwitches[key] !== value);
}

export function useBusinessPagesWorkspace() {
  const { registerPageActions, setTabDirty } = useAdminLayout();
  const { snapshot, read, update } = useAdminWorkspaceStore(ROUTE, INITIAL);

  const updateDraft = useCallback((patch: Partial<Workspace>) => {
    if (!update(patch)) return false;
    const current = read();
    setTabDirty(ROUTE, isDomainDirty(current) || isNavDirty(current));
    return true;
  }, [read, setTabDirty, update]);

  const loadDomain = useCallback(async () => {
    const current = read();
    if (current.domainLoading || current.domainSaving || !update({ domainLoading: true, domainError: undefined })) return;
    try {
      const { domain } = await fetchBusinessDomainConfig();
      updateDraft({ domain, domainDraft: domain });
    } catch (error) {
      update({ domainError: errorText(error, "读取业务域名失败") });
    } finally {
      update({ domainLoading: false });
    }
  }, [read, update, updateDraft]);

  const loadNav = useCallback(async () => {
    const current = read();
    if (current.navLoading || current.navSaving || !update({ navLoading: true, navError: undefined })) return;
    try {
      const nav = await fetchBusinessPagesNavConfig();
      updateDraft({ nav, navDraft: { enabled: nav.enabled, pageSwitches: { ...nav.pageSwitches } } });
    } catch (error) {
      update({ navError: errorText(error, "读取导航配置失败") });
    } finally {
      update({ navLoading: false });
    }
  }, [read, update, updateDraft]);

  const loadManifest = useCallback(async (domainChanged = false) => {
    const current = read();
    if (current.manifestLoading && !domainChanged) return;
    const revision = current.manifestRevision + 1;
    if (!update({
      manifest: domainChanged ? undefined : current.manifest,
      manifestRevision: revision,
      manifestLoading: true,
      manifestError: undefined,
    })) return;
    try {
      const manifest = await fetchBusinessPagesManifest();
      if (read().manifestRevision !== revision) return;
      const { selectedKey } = read();
      update({
        manifest,
        selectedKey: manifest.pages.some((page) => page.key === selectedKey) ? selectedKey : manifest.pages[0]?.key ?? "",
      });
    } catch (error) {
      if (read().manifestRevision === revision) update({ manifestError: errorText(error, "读取页面清单失败") });
    } finally {
      if (read().manifestRevision === revision) update({ manifestLoading: false });
    }
  }, [read, update]);

  const loadPreview = useCallback(async () => {
    if (read().previewLoading || !update({ previewLoading: true, previewError: undefined })) return;
    try {
      const preview = await issueAdminPreviewToken();
      update({ preview, previewRevision: read().previewRevision + 1 });
    } catch (error) {
      update({ previewError: errorText(error, "签发预览授权失败") });
    } finally {
      update({ previewLoading: false });
    }
  }, [read, update]);

  const refresh = useCallback(async () => {
    const current = read();
    if (current.domainSaving || current.navSaving) return;
    await Promise.all([loadDomain(), loadNav(), loadManifest(), loadPreview()]);
  }, [loadDomain, loadManifest, loadNav, loadPreview, read]);

  useEffect(() => {
    const current = read();
    if (current.domain === undefined && !current.domainError) void loadDomain();
    if (!current.nav && !current.navError) void loadNav();
    if (!current.manifest && !current.manifestError) void loadManifest();
    if ((!current.preview || current.preview.expiresAt <= Date.now()) && !current.previewError) void loadPreview();
    registerPageActions({ refresh });
    return () => registerPageActions(null);
  }, [loadDomain, loadManifest, loadNav, loadPreview, read, refresh, registerPageActions]);

  function changeDomain(domainDraft: string) {
    updateDraft({ domainDraft, domainError: undefined });
  }

  async function saveDomain() {
    const current = read();
    if (!isDomainDirty(current) || current.domainDraft === undefined || current.domainLoading || current.domainSaving) return;
    if (!update({ domainSaving: true, domainError: undefined })) return;
    try {
      const { domain } = await saveBusinessDomainConfig(cleanDomain(current.domainDraft));
      if (updateDraft({ domain, domainDraft: domain })) {
        void message.success(domain ? "业务域名已保存" : "已清空自定义业务域名");
        await loadManifest(true);
      }
    } catch (error) {
      update({ domainError: errorText(error, "保存业务域名失败") });
    } finally {
      update({ domainSaving: false });
    }
  }

  function changeNav(enabled: boolean) {
    const { navDraft, navLoading, navSaving } = read();
    if (navDraft && !navLoading && !navSaving) updateDraft({ navDraft: { ...navDraft, enabled }, navError: undefined });
  }

  function changePageNav(page: H5PageManifestItem, checked: boolean) {
    const { nav, navDraft, navLoading, navSaving } = read();
    if (!nav || !navDraft || !navDraft.enabled || navLoading || navSaving) return;
    const pageSwitches = { ...navDraft.pageSwitches, [page.key]: checked };
    if (nav.pageSwitches[page.key] === undefined && checked === resolvePageNavEnabled(page, nav)) {
      delete pageSwitches[page.key];
    }
    updateDraft({ navDraft: { ...navDraft, pageSwitches }, navError: undefined });
  }

  async function saveNav() {
    const current = read();
    const { navDraft } = current;
    if (!navDraft || !isNavDirty(current) || current.navLoading || current.navSaving) return;
    if (!update({ navSaving: true, navError: undefined })) return;
    try {
      const pageSwitches = { ...navDraft.pageSwitches };
      for (const page of current.manifest?.pages ?? []) {
        pageSwitches[page.key] = resolvePageNavEnabled(page, navDraft);
      }
      const nav = await saveBusinessPagesNavConfig({ enabled: navDraft.enabled, pageSwitches });
      if (updateDraft({ nav, navDraft: { enabled: nav.enabled, pageSwitches: { ...nav.pageSwitches } } })) {
        void message.success("导航配置已保存");
      }
    } catch (error) {
      update({ navError: errorText(error, "保存导航配置失败") });
    } finally {
      update({ navSaving: false });
    }
  }

  function applyReplacement(savedDomain: string | undefined) {
    if (savedDomain === undefined) return loadManifest();
    if (!updateDraft({ domain: savedDomain, domainDraft: savedDomain, domainError: undefined })) return;
    return loadManifest(true);
  }

  return {
    ...snapshot,
    domainDirty: isDomainDirty(snapshot),
    navDirty: isNavDirty(snapshot),
    loadDomain,
    loadNav,
    loadManifest,
    loadPreview,
    changeDomain,
    changeNav,
    changePageNav,
    saveDomain,
    saveNav,
    applyReplacement,
    updateList: (patch: Pick<Partial<Workspace>, "search" | "category" | "selectedKey">) => update(patch),
  };
}
