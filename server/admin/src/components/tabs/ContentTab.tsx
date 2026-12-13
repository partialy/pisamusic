import { useRef, useState } from "react";
import { Input, Tag } from "antd";
import { uploadAnnouncementImage } from "../../api/client";
import type { AnnouncementContent, AppConfigJson } from "../../types/config";
import { SystemConfigPanel } from "../system/SystemSettingsPage";
import { PlainTextEditor } from "../ui/PlainTextEditor";
import { ContentBlocksWorkspace } from "../contentBlocks/ContentBlocksWorkspace";
import { ContactContentPreview } from "../contentBlocks/ContactContentPreview";
import { fromAnnouncementContent, toAnnouncementContent } from "../contentBlocks/adapters";
import { capabilitiesForMode, type UnifiedBlock } from "../contentBlocks/types";

export type ContentDraft = Pick<AppConfigJson, "agreement" | "privacy" | "about" | "contact">;

type Props = {
  draft: ContentDraft;
  updateSection: <K extends "agreement" | "privacy" | "about", F extends keyof ContentDraft[K]>(
    section: K,
    field: F,
    value: ContentDraft[K][F],
  ) => void;
  updateContact: (transform: (content: AnnouncementContent) => AnnouncementContent) => void;
  uploadingContactBlock?: number;
  onContactUploadStateChange: (block?: number) => void;
};

const CONTACT_CAPS = capabilitiesForMode("announcement");

export default function ContentTab({
  draft,
  updateSection,
  updateContact,
  uploadingContactBlock,
  onContactUploadStateChange,
}: Props) {
  const [uploadProgress, setUploadProgress] = useState(0);
  const runtimeBlocksRef = useRef<UnifiedBlock[] | undefined>(undefined);
  const unifiedBlocks = fromAnnouncementContent(draft.contact, runtimeBlocksRef.current);
  runtimeBlocksRef.current = unifiedBlocks;
  return (
    <>
      <SystemConfigPanel section="agreement" title="服务协议">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <p className="m-0 text-xs pisa-text-secondary">
            客户端展示的用户服务协议与条款，保存后同步更新线上文本。
          </p>
          <Tag color="blue" style={{ marginInlineEnd: 0 }}>v{draft.agreement.version}</Tag>
        </div>

        <div className="space-y-1.5">
          <label htmlFor="content-agreement-title" className="block text-xs font-medium pisa-text-primary">
            协议标题
          </label>
          <Input
            id="content-agreement-title"
            value={draft.agreement.title}
            onChange={(e) => updateSection("agreement", "title", e.target.value)}
            placeholder="例如：服务协议与条款"
          />
        </div>

        <PlainTextEditor
          id="content-agreement-body"
          label="纯文本协议正文"
          value={draft.agreement.content}
          onChange={(val) => updateSection("agreement", "content", val)}
        />
      </SystemConfigPanel>

      <SystemConfigPanel section="privacy" title="隐私政策">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <p className="m-0 text-xs pisa-text-secondary">
            客户端与推广页展示的隐私政策文本，保存后立即对外生效。
          </p>
          <Tag color="blue" style={{ marginInlineEnd: 0 }}>v{draft.privacy.version}</Tag>
        </div>

        <div className="space-y-1.5">
          <label htmlFor="content-privacy-title" className="block text-xs font-medium pisa-text-primary">
            政策标题
          </label>
          <Input
            id="content-privacy-title"
            value={draft.privacy.title}
            onChange={(e) => updateSection("privacy", "title", e.target.value)}
            placeholder="例如：用户隐私政策"
          />
        </div>

        <PlainTextEditor
          id="content-privacy-body"
          label="纯文本政策正文"
          value={draft.privacy.content}
          onChange={(val) => updateSection("privacy", "content", val)}
        />
      </SystemConfigPanel>

      <SystemConfigPanel section="about" title="关于我们">
        <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
          <div className="space-y-1.5">
            <label htmlFor="content-about-app-name" className="block text-xs font-medium pisa-text-primary">
              应用名称
            </label>
            <Input
              id="content-about-app-name"
              value={draft.about.appName}
              onChange={(e) => updateSection("about", "appName", e.target.value)}
              placeholder="PisaMusic"
            />
          </div>

          <div className="space-y-1.5">
            <label htmlFor="content-about-team" className="block text-xs font-medium pisa-text-primary">
              团队名称
            </label>
            <Input
              id="content-about-team"
              value={draft.about.team}
              onChange={(e) => updateSection("about", "team", e.target.value)}
              placeholder="PisaMusic Team"
            />
          </div>

          <div className="space-y-1.5">
            <label htmlFor="content-about-website-label" className="block text-xs font-medium pisa-text-primary">
              官网入口显示文本
            </label>
            <Input
              id="content-about-website-label"
              value={draft.about.websiteLabel}
              onChange={(e) => updateSection("about", "websiteLabel", e.target.value)}
              placeholder="官方网站"
            />
          </div>

          <div className="space-y-1.5">
            <label htmlFor="content-about-website-url" className="block text-xs font-medium pisa-text-primary">
              官网直达链接
            </label>
            <Input
              id="content-about-website-url"
              value={draft.about.websiteUrl}
              onChange={(e) => updateSection("about", "websiteUrl", e.target.value)}
              placeholder="https://pisamusic.partialy.cn"
            />
          </div>
        </div>

        <div className="space-y-1.5">
          <label htmlFor="content-about-description" className="block text-xs font-medium pisa-text-primary">
            应用简介描述
          </label>
          <Input.TextArea
            id="content-about-description"
            rows={3}
            value={draft.about.description}
            onChange={(e) => updateSection("about", "description", e.target.value)}
            placeholder="介绍应用的核心亮点与定位..."
          />
        </div>

        <div className="space-y-1.5">
          <label htmlFor="content-about-copyright" className="block text-xs font-medium pisa-text-primary">
            版权声明
          </label>
          <Input
            id="content-about-copyright"
            value={draft.about.copyright}
            onChange={(e) => updateSection("about", "copyright", e.target.value)}
            placeholder="Copyright © 2026 PisaMusic. All rights reserved."
          />
        </div>
      </SystemConfigPanel>

      <SystemConfigPanel section="contact" title="联系我们">
        <ContentBlocksWorkspace
          blocks={unifiedBlocks}
          capabilities={CONTACT_CAPS}
          imageUploader={{
            uploading: uploadingContactBlock !== undefined,
            uploadProgress,
            upload: async (file, onProgress) => {
              onContactUploadStateChange(0);
              setUploadProgress(0);
              try {
                return await uploadAnnouncementImage(file, "about_contact", (p) => {
                  setUploadProgress(p);
                  onProgress(p);
                });
              } finally {
                onContactUploadStateChange();
                setUploadProgress(0);
              }
            },
          }}
          onChange={(next) => {
            runtimeBlocksRef.current = next;
            updateContact(() => toAnnouncementContent(next));
          }}
          renderPreview={({ platform }) => (
            <ContactContentPreview content={draft.contact} platform={platform} />
          )}
        />
      </SystemConfigPanel>
    </>
  );
}
