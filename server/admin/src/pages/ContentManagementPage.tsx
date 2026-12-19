import { useCallback, useState } from "react";
import { fetchAppConfig, saveAppConfigSections } from "../api/client";
import { useAdminConfigWorkspace } from "../state/AdminConfigWorkspaceContext";
import { useSystemSettingsEditor } from "../hooks/useSystemSettingsEditor";
import SystemSettingsPage from "../components/system/SystemSettingsPage";
import ContentTab, { type ContentDraft } from "../components/tabs/ContentTab";
import type { AnnouncementContent, AppConfigJson } from "../types/config";
import { validatePmDocDraft } from "../utils/announcementDraft";

const DEFAULT_CONTACT_CONTENT: AnnouncementContent = {
  schemaVersion: 1,
  blocks: [{ type: "paragraph", inlines: [{ type: "text", text: "暂无联系方式" }] }],
};

function pickContent(config: AppConfigJson): ContentDraft {
  if (!config.agreement || !config.privacy || !config.about) {
    throw new Error("服务端未返回完整的内容与协议配置");
  }
  return {
    agreement: config.agreement,
    privacy: config.privacy,
    about: config.about,
    contact: config.contact?.blocks?.length ? config.contact : DEFAULT_CONTACT_CONTENT,
  };
}

export default function ContentManagementPage() {
  const { setAppConfig, setAppConfigServer } = useAdminConfigWorkspace();
  const [uploadingContactBlock, setUploadingContactBlock] = useState<number | undefined>(undefined);

  const load = useCallback(async () => pickContent(await fetchAppConfig()), []);

  const persist = useCallback(async (draft: ContentDraft) => {
    if (uploadingContactBlock !== undefined) {
      throw new Error("联系我们图片正在上传，请稍候保存");
    }
    const contactError = validatePmDocDraft(draft.contact, "contact");
    if (contactError) {
      throw new Error(contactError);
    }
    const response = await saveAppConfigSections({
      agreement: draft.agreement,
      privacy: draft.privacy,
      about: draft.about,
      contact: draft.contact,
    });
    const saved = pickContent(response);
    const merge = (current: AppConfigJson): AppConfigJson => ({
      ...current,
      agreement: saved.agreement,
      privacy: saved.privacy,
      about: saved.about,
      contact: saved.contact,
    });
    setAppConfig(merge);
    setAppConfigServer(merge);
    return saved;
  }, [setAppConfig, setAppConfigServer, uploadingContactBlock]);

  const editor = useSystemSettingsEditor("content", "内容与协议", load, persist);

  const updateSection = useCallback(
    <K extends "agreement" | "privacy" | "about", F extends keyof ContentDraft[K]>(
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

  const updateContact = useCallback(
    (transform: (content: AnnouncementContent) => AnnouncementContent) => {
      editor.change((previous) => ({
        ...previous,
        contact: transform(previous.contact),
      }));
    },
    [editor],
  );

  return (
    <SystemSettingsPage
      title="内容与协议"
      description="维护客户端展示的服务协议、隐私政策、关于我们与联系方式信息。"
      editor={editor}
    >
      {(draft) => (
        <ContentTab
          draft={draft}
          updateSection={updateSection}
          updateContact={updateContact}
          uploadingContactBlock={uploadingContactBlock}
          onContactUploadStateChange={setUploadingContactBlock}
        />
      )}
    </SystemSettingsPage>
  );
}
