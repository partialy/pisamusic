import { useCallback } from "react";
import { fetchAppConfig, saveAppConfigSections } from "../api/client";
import { useAdminConfigWorkspace } from "../state/AdminConfigWorkspaceContext";
import type { AppConfigJson } from "../types/config";
import { useSystemSettingsEditor } from "./useSystemSettingsEditor";

type Basics = Pick<AppConfigJson, "availability" | "email" | "discover"> & {
  bootstrap: Pick<AppConfigJson["bootstrap"], "version" | "updatedAt" | "updater">;
};

const sections = {
  availability: { route: "systemAvailability", label: "应用可用性" },
  email: { route: "systemEmail", label: "邮件服务" },
  bootstrap: { route: "systemBootstrap", label: "启动与更新" },
  discover: { route: "systemDiscover", label: "发现页配置" },
} as const;

function pickSection<K extends keyof Basics>(config: AppConfigJson, section: K): Basics[K] {
  if (!config[section]) throw new Error(`服务端未返回${sections[section].label}`);
  const bootstrap = config.bootstrap;
  const basics: Basics = { ...config, bootstrap: bootstrap && { version: bootstrap.version, updatedAt: bootstrap.updatedAt, updater: bootstrap.updater } };
  return basics[section];
}

export function useAppBasicsEditor<K extends keyof Basics>(section: K) {
  const { setAppConfig, setAppConfigServer } = useAdminConfigWorkspace();
  const { route, label } = sections[section];
  const load = useCallback(async () => pickSection(await fetchAppConfig(), section), [section]);
  const persist = useCallback(async (draft: Basics[K]) => {
    const response = await saveAppConfigSections({ [section]: draft });
    const saved = pickSection(response, section);
    // 启动配置和网关共享 bootstrap，回写仅涉及当前页负责的字段。
    const merge = (current: AppConfigJson): AppConfigJson => section === "bootstrap"
      ? { ...current, bootstrap: { ...current.bootstrap, ...pickSection(response, "bootstrap") } }
      : { ...current, [section]: saved };
    setAppConfig(merge);
    setAppConfigServer(merge);
    return saved;
  }, [section, setAppConfig, setAppConfigServer]);
  return useSystemSettingsEditor(route, label, load, persist);
}
