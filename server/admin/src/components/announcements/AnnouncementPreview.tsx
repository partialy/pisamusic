import { definition, parseAction, selectAction, supportsPlatform, type Platform } from "../../shared/pmAction/protocol";
import { Button, Space, Tag, Typography, message } from "antd";
import { CopyOutlined, LinkOutlined } from "@ant-design/icons";
import type { Announcement, AnnouncementContent } from "../../types/config";
import {
  announcementColorHex,
  announcementPlatformLabels,
  describeAnnouncementGoto,
  describeAnnouncementVersion,
} from "../../utils/announcementPresentation";

const { Text } = Typography;

function blockCount(content: AnnouncementContent): string {
  const images = content.blocks.filter((block) => block.type === "image").length;
  const highlights = content.blocks.filter((block) => block.type === "highlight").length;
  return `${content.blocks.length} 个内容块${images ? ` · ${images} 张图片` : ""}${highlights ? ` · ${highlights} 个高亮` : ""}`;
}

export default function AnnouncementPreview({
  announcement,
  platform = "android",
}: {
  announcement: Announcement;
  platform?: Platform;
}) {
  const gotoDescription = describeAnnouncementGoto(announcement);
  const waitSeconds = announcement.waitSeconds ?? 0;
  return (
    <div className="rounded-lg border border-slate-200 bg-white p-4">
      <div className="mb-4 flex flex-wrap items-start justify-between gap-4 border-b border-slate-100 pb-3">
        <div>
          <div className="break-words text-base font-semibold text-slate-800">{announcement.publisher || "PisaMusic Team"}</div>
        </div>
        <div className="text-right text-xs text-slate-400">
          <div>{announcement.time || "刚刚"}</div>
          <div className="mt-1">{blockCount(announcement.content)}</div>
        </div>
      </div>

      <div className="mb-3 flex flex-wrap gap-1">
        <Tag>V{announcement.announcementVersion ?? 1}</Tag>
        <Tag>{announcementPlatformLabels[announcement.platform ?? "all"]}</Tag>
        <Tag className="max-w-full whitespace-normal break-words">{describeAnnouncementVersion(announcement.versionRule)}</Tag>
        {waitSeconds > 0 && <Tag>自动弹出等待 {waitSeconds} 秒</Tag>}
      </div>
      <div className="whitespace-pre-wrap break-words text-sm leading-7 text-slate-700">
        {announcement.content.blocks.map((block, index) => {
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
            return <span key={index} className="my-3 block">
              {block.url ? (
                <img src={block.url} alt={block.alt || "公告图片"} className="max-h-80 w-full rounded-xl border border-slate-200 object-contain" />
              ) : (
                <span className="block rounded-xl border border-dashed border-slate-300 px-4 py-8 text-center text-xs text-slate-400">图片尚未上传（{block.fileId || "未选择文件"}）</span>
              )}
            </span>;
          }
          let action: ReturnType<typeof parseAction> | null = null;
          let supported = false;
          try {
            if (block.action) {
              action = parseAction(selectAction(block.action, platform));
              supported = supportsPlatform(action, platform);
            }
          } catch {
            // 草稿中可能有尚未填完的动作，预览保留文字。
          }
          return (
            <span
              key={index}
              className={`font-medium ${action && supported ? "cursor-pointer underline decoration-1 underline-offset-2" : ""}`}
              style={{ color: announcementColorHex(block.color) }}
              title={block.actionLabel ?? (action ? definition(action.operation).label : undefined)}
              onClick={() => {
                if (action && supported) void message.info("预览："+definition(action.operation).label);
              }}
            >
              {block.text}
              {action?.operation === "copy_text" && <CopyOutlined className="ml-1 text-xs" />}
              {action && action.operation !== "copy_text" && supported && <LinkOutlined className="ml-1 text-xs" />}
            </span>
          );
        })}
      </div>

      <div className="mt-5 flex flex-wrap items-center justify-between gap-3 border-t border-slate-100 pt-4">
        <Tag color="blue">预览模式</Tag>
        <Space>
          {gotoDescription && <Button size="small" onClick={() => message.info(gotoDescription)}>前往</Button>}
          <Button size="small" type="primary">{announcement.confirmText || "我知道了"}</Button>
        </Space>
      </div>
      {gotoDescription && <Text type="secondary" className="mt-2 block break-all text-right text-[11px]">{gotoDescription}</Text>}
    </div>
  );
}
