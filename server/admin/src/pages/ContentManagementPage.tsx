import { useCallback } from "react";
import { fetchAppConfig, saveAppConfigSections } from "../api/client";
import { useAdminConfigWorkspace } from "../state/AdminConfigWorkspaceContext";
import { useSystemSettingsEditor } from "../hooks/useSystemSettingsEditor";
import SystemSettingsPage from "../components/system/SystemSettingsPage";
import ContentTab, { type ContentDraft } from "../components/tabs/ContentTab";
import type { AppConfigJson } from "../types/config";

function pickContent(config: AppConfigJson): ContentDraft {
  if (!config.agreement || !config.privacy || !config.about) {
    throw new Error("服务端未返回完整的内容与协议配置");
  }
  return {
    agreement: config.agreement,
    privacy: config.privacy,
    about: config.about,
  };
}

export default function ContentManagementPage() {
  const { setAppConfig, setAppConfigServer } = useAdminConfigWorkspace();

  const load = useCallback(async () => pickContent(await fetchAppConfig()), []);

  const persist = useCallback(async (draft: ContentDraft) => {
    const response = await saveAppConfigSections({
      agreement: draft.agreement,
      privacy: draft.privacy,
      about: draft.about,
    });
    const saved = pickContent(response);
    const merge = (current: AppConfigJson): AppConfigJson => ({
      ...current,
      agreement: saved.agreement,
      privacy: saved.privacy,
      about: saved.about,
    });
    setAppConfig(merge);
    setAppConfigServer(merge);
    return saved;
  }, [setAppConfig, setAppConfigServer]);

  const editor = useSystemSettingsEditor("content", "内容与协议", load, persist);

  const updateSection = useCallback(
    <K extends keyof ContentDraft, F extends keyof ContentDraft[K]>(
      section: K,
      field: F,
      value: ContentDraft[K][F],
    ) => {
      editor.change((previous) => ({
        ...previous,
        [section]: {
          ...previous[section],
          [field]: value,
        },
      }));
    },
    [editor],
  );

  return (
    <SystemSettingsPage
      title="内容与协议"
      description="维护客户端展示的服务协议、隐私政策与关于我们信息。"
      editor={editor}
    >
      {(draft) => <ContentTab draft={draft} updateSection={updateSection} />}
    </SystemSettingsPage>
  );
}
