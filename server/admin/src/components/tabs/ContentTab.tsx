import { Input, Tag, message } from "antd";
import { CopyOutlined } from "@ant-design/icons";
import type { AnnouncementContent, AppConfigJson } from "../../types/config";
import { definition, parseAction } from "../../shared/pmAction/protocol";
import { announcementColorHex } from "../../utils/announcementPresentation";
import { SystemConfigPanel } from "../system/SystemSettingsPage";
import { PlainTextEditor } from "../ui/PlainTextEditor";
import { AnnouncementEditor } from "../ui/AnnouncementEditor";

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

function ContactContentPreview({ content }: { content: AnnouncementContent }) {
  return (
    <div className="rounded-xl border border-slate-200 bg-white p-4">
      <div className="mb-3 flex items-center justify-between border-b border-slate-100 pb-2">
        <span className="text-xs font-semibold text-slate-700">客户端 Sheet 实时预览</span>
        <Tag color="blue" style={{ marginInlineEnd: 0 }}>{content.blocks.length} 个内容块</Tag>
      </div>
      <div className="whitespace-pre-wrap break-words text-sm leading-7 text-slate-700">
        {content.blocks.map((block, index) => {
          if (block.type === "text") {
            return (
              <span
                key={index}
                style={{
                  color: block.color ? announcementColorHex(block.color) : undefined,
                  fontWeight: block.bold ? 700 : undefined,
                  fontStyle: block.italic ? "italic" : undefined,
                }}
              >
                {block.text}
              </span>
            );
          }
          if (block.type === "image") {
            return (
              <span key={index} className="my-3 block">
                {block.url ? (
                  <img
                    src={block.url}
                    alt={block.alt || "联系图片"}
                    className="max-h-72 w-full rounded-xl border border-slate-200 object-contain"
                  />
                ) : (
                  <span className="block rounded-xl border border-dashed border-slate-300 px-4 py-6 text-center text-xs text-slate-400">
                    图片尚未上传（{block.fileId || "未选择文件"}）
                  </span>
                )}
              </span>
            );
          }
          let action: ReturnType<typeof parseAction> | null = null;
          try {
            if (block.action) action = parseAction(block.action.default);
          } catch {
            // 草稿中尚未填完的动作在预览中保留文字
          }
          return (
            <span
              key={index}
              className={`font-semibold ${action ? "cursor-pointer" : ""}`}
              style={{ color: announcementColorHex(block.color) }}
              title={block.actionLabel ?? (action ? definition(action.operation).label : undefined)}
              onClick={() => {
                if (action) void message.info(`预览：${definition(action.operation).label}`);
              }}
            >
              {block.text}
              {action?.operation === "copy_text" && <CopyOutlined className="ml-1 text-xs" />}
            </span>
          );
        })}
      </div>
    </div>
  );
}

export default function ContentTab({
  draft,
  updateSection,
  updateContact,
  uploadingContactBlock,
  onContactUploadStateChange,
}: Props) {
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
        <div className="grid min-w-0 gap-4 lg:grid-cols-[minmax(0,5fr)_minmax(0,3fr)]">
          <div className="min-w-0">
            <AnnouncementEditor
              announcementId="about_contact"
              title="联系我们内容"
              description="复用公告块格式（支持文字加粗、颜色、换行、图片与一键复制高亮块），随关于接口一起下发客户端。"
              value={draft.contact}
              onChange={updateContact}
              uploadingBlock={uploadingContactBlock}
              onUploadStateChange={onContactUploadStateChange}
            />
          </div>
          <div className="min-w-0">
            <ContactContentPreview content={draft.contact} />
          </div>
        </div>
      </SystemConfigPanel>
    </>
  );
}
