import { useRef } from "react";
import { Alert, Button, ColorPicker, Image, Input, Progress, Segmented, Select, Space, Switch, Tag, Typography, message } from "antd";
import { BoldOutlined, FileImageOutlined, UploadOutlined } from "@ant-design/icons";
import { ActionBindingField } from "../pmAction/ActionBindingField";
import { announcementColorHex, announcementColors } from "../../utils/announcementPresentation";
import { normalizeHex6 } from "./adapters";
import type { BlockCapabilities, BlockImageUploader, UnifiedBlock } from "./types";

const { Text } = Typography;

const PRESET_COLOR_SWATCHES = announcementColors.map((item) => ({
  ...item,
  // 公告/FAQ 两端共用 6 个标准语义色
}));

type Props = {
  block: UnifiedBlock | undefined;
  index: number;
  capabilities: BlockCapabilities;
  imageUploader: BlockImageUploader;
  disabled: boolean;
  error?: string;
  onChange: (next: UnifiedBlock) => void;
};

export function BlockInspectorPane({
  block,
  index,
  capabilities,
  imageUploader,
  disabled,
  error,
  onChange,
}: Props) {
  const fileInputRef = useRef<HTMLInputElement | null>(null);
  const uploading = Boolean(imageUploader.uploading);
  const busy = disabled || uploading;

  if (!block) {
    return (
      <section className="pisa-panel flex min-h-[280px] items-center justify-center p-6">
        <Text type="secondary" className="text-xs">请在左侧选择或添加一个内容块进行编辑</Text>
      </section>
    );
  }

  const handleSelectFile = async (file: File) => {
    if (busy) return;
    try {
      const uploaded = await imageUploader.upload(file, () => undefined);
      onChange({
        ...block,
        kind: "image",
        fileId: uploaded.fileId,
        url: uploaded.url,
        alt: block.alt?.trim() || file.name,
      });
    } catch (err) {
      void message.error(err instanceof Error ? err.message : "图片上传失败");
    } finally {
      if (fileInputRef.current) fileInputRef.current.value = "";
    }
  };

  const resolvedColorHex = block.color ? announcementColorHex(block.color) : "#475569";

  return (
    <section className="pisa-panel flex min-h-0 flex-col">
      <div className="pisa-panel-head flex flex-wrap items-center justify-between gap-2">
        <div className="flex items-center gap-2">
          <h3 className="pisa-panel-title">块属性 · #{index + 1}</h3>
          <Tag color={block.kind === "text" ? "blue" : block.kind === "image" ? "purple" : "orange"} className="!mr-0">
            {block.kind === "text" ? "文字块" : block.kind === "image" ? "图片块" : "高亮动作块"}
          </Tag>
        </div>

        {capabilities.supportsHighlight && block.kind !== "image" && (
          <Segmented<"text" | "highlight">
            size="small"
            disabled={busy}
            value={block.kind}
            onChange={(kind) =>
              onChange({
                ...block,
                kind,
                color: kind === "highlight" ? (block.color || "info") : block.color,
                action: kind === "highlight" ? (block.action ?? null) : undefined,
                actionLabel: kind === "highlight" ? block.actionLabel : undefined,
              })
            }
            options={[
              { label: "普通文字", value: "text" },
              { label: "高亮动作", value: "highlight" },
            ]}
          />
        )}
      </div>

      <div className="pisa-panel-body flex-1 space-y-4 overflow-y-auto max-h-[560px]">
        {error && <Alert type="error" showIcon message={error} className="!py-1.5 text-xs" />}

        {block.kind === "image" ? (
          <div className="space-y-3">
            {uploading && typeof imageUploader.uploadProgress === "number" && (
              <Progress percent={imageUploader.uploadProgress} size="small" />
            )}

            {block.url ? (
              <div className="flex justify-center rounded-xl border border-[var(--pisa-page-line)] bg-[var(--pisa-shell-panel)] p-3">
                <Image src={block.url} alt={block.alt || "内容图片"} style={{ maxHeight: 220, objectFit: "contain" }} />
              </div>
            ) : (
              <div className="flex flex-col items-center justify-center gap-2 rounded-xl border border-dashed border-[var(--pisa-page-line)] py-8 text-xs pisa-text-secondary">
                <FileImageOutlined className="text-xl" />
                <span>尚未上传图片，请点击下方按钮选择图片</span>
              </div>
            )}

            <Space wrap>
              <Button
                type="primary"
                icon={<UploadOutlined />}
                loading={uploading}
                disabled={disabled}
                onClick={() => fileInputRef.current?.click()}
              >
                {block.url ? "替换图片" : "选择并上传图片"}
              </Button>
              <input
                ref={fileInputRef}
                type="file"
                accept="image/jpeg,image/png,image/webp"
                hidden
                onChange={(event) => {
                  const file = event.target.files?.[0];
                  if (file) void handleSelectFile(file);
                }}
              />
              {block.fileId && <Text type="secondary" className="font-mono text-[11px]">ID: {block.fileId}</Text>}
            </Space>

            <div>
              <Text className="mb-1 block text-xs">图片说明（可选）</Text>
              <Input
                value={block.alt ?? ""}
                maxLength={200}
                disabled={busy}
                placeholder="例如：操作示意图"
                onChange={(e) => onChange({ ...block, alt: e.target.value })}
              />
            </div>
          </div>
        ) : (
          <div className="space-y-3">
            <div>
              <Text className="mb-1 block text-xs">
                {block.kind === "highlight" ? "高亮显示文字 *" : "文本内容 *"}
              </Text>
              <Input.TextArea
                rows={5}
                value={block.text}
                maxLength={capabilities.maxTextLength}
                showCount
                disabled={busy}
                placeholder={
                  block.kind === "highlight"
                    ? "高亮块显示文字，支持换行"
                    : "请输入文字内容，回车换行；预览中会与相邻内容块连续排版"
                }
                onChange={(e) => onChange({ ...block, text: e.target.value })}
              />
            </div>

            <div className="flex flex-wrap items-center gap-4 rounded-lg border border-[var(--pisa-page-line)] px-3 py-2">
              {block.kind === "text" && (
                <>
                  <Space size={6}>
                    <BoldOutlined className="pisa-text-secondary" />
                    <span className="text-xs pisa-text-secondary">加粗</span>
                    <Switch
                      size="small"
                      disabled={busy}
                      checked={Boolean(block.bold)}
                      onChange={(bold) => onChange({ ...block, bold: bold || undefined })}
                    />
                  </Space>
                  <Space size={6}>
                    <span className="text-xs italic pisa-text-secondary">斜体</span>
                    <Switch
                      size="small"
                      disabled={busy}
                      checked={Boolean(block.italic)}
                      onChange={(italic) => onChange({ ...block, italic: italic || undefined })}
                    />
                  </Space>
                </>
              )}

              <Space size={6} wrap>
                <span className="text-xs pisa-text-secondary">文字颜色</span>
                <Select
                  size="small"
                  className="min-w-24"
                  disabled={busy}
                  value={PRESET_COLOR_SWATCHES.some((item) => item.value === block.color) ? block.color : undefined}
                  placeholder="预设色"
                  allowClear={block.kind === "text"}
                  options={PRESET_COLOR_SWATCHES.map((item) => ({ label: item.label, value: item.value }))}
                  onChange={(color) => onChange({ ...block, color: color || undefined })}
                />
                <ColorPicker
                  size="small"
                  disabled={busy}
                  disabledAlpha
                  value={resolvedColorHex}
                  presets={[{ label: "快捷色板", colors: PRESET_COLOR_SWATCHES.map((item) => item.hex) }]}
                  onChange={(color) => onChange({ ...block, color: normalizeHex6(color.toHexString()) })}
                />
                {block.kind === "text" && block.color && (
                  <Button size="small" type="link" onClick={() => onChange({ ...block, color: undefined })}>
                    恢复默认
                  </Button>
                )}
              </Space>
            </div>

            {block.kind === "highlight" && (
              <div>
                <Text className="mb-1 block text-xs">动作提示文本（可选）</Text>
                <Input
                  value={block.actionLabel ?? ""}
                  maxLength={100}
                  disabled={busy}
                  placeholder="鼠标悬停或无障碍读屏提示"
                  onChange={(e) => onChange({ ...block, actionLabel: e.target.value || undefined })}
                />
              </div>
            )}

            {((block.kind === "highlight" && capabilities.supportsHighlight) ||
              (block.kind === "text" && capabilities.supportsTextAction)) && (
              <div className="rounded-lg border border-[var(--pisa-page-line)] p-3">
                <ActionBindingField
                  mode="inline"
                  value={block.action ?? null}
                  onChange={(action) => onChange({ ...block, action })}
                />
              </div>
            )}
          </div>
        )}

        {capabilities.supportsEndWrap && (
          <div className="flex items-center gap-2 pt-1">
            <span className="text-xs pisa-text-secondary">末尾换行</span>
            <Select<number>
              size="small"
              disabled={busy}
              value={block.endWrap}
              options={[0, 1, 2, 3].map((v) => ({ value: v, label: v ? `${v} 行` : "不换行" }))}
              onChange={(endWrap) => onChange({ ...block, endWrap })}
            />
          </div>
        )}
      </div>
    </section>
  );
}
