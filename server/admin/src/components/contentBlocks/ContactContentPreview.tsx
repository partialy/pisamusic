import { Tag, message } from "antd";
import { CopyOutlined, LinkOutlined } from "@ant-design/icons";
import { definition, parseAction, selectAction, supportsPlatform, type Platform } from "../../shared/pmAction/protocol";
import type { AnnouncementContent } from "../../types/config";
import { announcementColorHex } from "../../utils/announcementPresentation";

export function ContactContentPreview({
  content,
  platform = "android",
}: {
  content: AnnouncementContent;
  platform?: Platform;
}) {
  return (
    <div className="rounded-xl border border-slate-200 bg-white p-4">
      <div className="mb-3 flex items-center justify-between border-b border-slate-100 pb-2">
        <span className="text-xs font-semibold text-slate-700">
          {platform === "android" ? "Pisa Music手机端预览" : "Pisa Music桌面端预览"}
        </span>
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
          let supported = false;
          try {
            if (block.action) {
              action = parseAction(selectAction(block.action, platform));
              supported = supportsPlatform(action, platform);
            }
          } catch {
            // 草稿中尚未填完的动作在预览中保留文字
          }
          return (
            <span
              key={index}
              className={`font-semibold ${action && supported ? "cursor-pointer underline decoration-1 underline-offset-2" : ""}`}
              style={{ color: announcementColorHex(block.color) }}
              title={block.actionLabel ?? (action ? definition(action.operation).label : undefined)}
              onClick={() => {
                if (action && supported) {
                  void message.info(`预览：${definition(action.operation).label}`);
                }
              }}
            >
              {block.text}
              {action?.operation === "copy_text" && <CopyOutlined className="ml-1 text-xs" />}
              {action && action.operation !== "copy_text" && supported && <LinkOutlined className="ml-1 text-xs" />}
            </span>
          );
        })}
      </div>
    </div>
  );
}
