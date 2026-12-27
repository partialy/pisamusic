import { useRef } from "react";
import { Button, Card, Form, Image, Input, Space, Tag, Tooltip, Typography } from "antd";
import {
  ArrowLeftOutlined,
  ArrowRightOutlined,
  DeleteOutlined,
  PictureOutlined,
  PlusOutlined,
  UndoOutlined,
  UploadOutlined,
} from "@ant-design/icons";
import type { PendingUpdateIcon, UpdateFormDraft, UpdatePreviewItem } from "../../types/config";
import { DEFAULT_UPDATE_APP_NAME } from "../../utils/updatePayload";

const { Text } = Typography;
const DEFAULT_ICON_PREVIEW = "/pisamusic_icon_1024.png";
const MAX_PREVIEW_IMAGES = 12;

function normalizeHexPreview(value: string): string | null {
  const raw = value.trim();
  if (!raw) return null;
  const hex = raw.startsWith("#") ? raw.slice(1) : raw;
  if (/^[0-9a-fA-F]{3}$/.test(hex)) {
    return `#${hex.split("").map((c) => c + c).join("").toUpperCase()}`;
  }
  if (/^[0-9a-fA-F]{6}$/.test(hex)) {
    return `#${hex.toUpperCase()}`;
  }
  return null;
}

function mixHex(hex: string, target: number, ratio: number): string {
  const r = parseInt(hex.slice(1, 3), 16);
  const g = parseInt(hex.slice(3, 5), 16);
  const b = parseInt(hex.slice(5, 7), 16);
  const clamp = (n: number) => Math.max(0, Math.min(255, Math.round(n)));
  const nr = clamp(r + (target - r) * ratio);
  const ng = clamp(g + (target - g) * ratio);
  const nb = clamp(b + (target - b) * ratio);
  return `#${[nr, ng, nb].map((v) => v.toString(16).padStart(2, "0")).join("")}`;
}

function buildSingleColorGradient(hex: string | null, fallbackGradient: string): { background: string; color: string } {
  if (!hex) return { background: fallbackGradient, color: "#FFFFFF" };
  const start = mixHex(hex, 255, 0.24);
  const end = mixHex(hex, 0, 0.12);
  const r = parseInt(hex.slice(1, 3), 16);
  const g = parseInt(hex.slice(3, 5), 16);
  const b = parseInt(hex.slice(5, 7), 16);
  const luminance = (0.299 * r + 0.587 * g + 0.114 * b) / 255;
  return {
    background: `linear-gradient(135deg, ${start} 0%, ${end} 100%)`,
    color: luminance > 0.72 ? "#111827" : "#FFFFFF",
  };
}

type Props = {
  draft: UpdateFormDraft;
  pendingIcon?: PendingUpdateIcon | null;
  previewItems: UpdatePreviewItem[];
  onChange: (next: UpdateFormDraft) => void;
  onSelectIcon: (file: File) => void;
  onRestoreDefaultIcon: () => void;
  onSelectPreviews: (files: File[]) => void;
  onRemovePreview: (key: string) => void;
  onMovePreview: (index: number, delta: -1 | 1) => void;
};

export default function UpdatePresentationEditor({
  draft,
  pendingIcon,
  previewItems,
  onChange,
  onSelectIcon,
  onRestoreDefaultIcon,
  onSelectPreviews,
  onRemovePreview,
  onMovePreview,
}: Props) {
  const iconInputRef = useRef<HTMLInputElement>(null);
  const previewInputRef = useRef<HTMLInputElement>(null);

  const effectiveIcon = pendingIcon?.previewUrl || draft.appIconUrl.trim() || DEFAULT_ICON_PREVIEW;
  const isDefaultIcon = !pendingIcon && !draft.appIconUrl.trim();

  return (
    <div className="space-y-4">
      <Card
        size="small"
        className="pisa-panel"
        title={
          <span className="text-xs font-semibold pisa-text-primary">
            弹窗展示信息（默认预制，可按需覆盖）
          </span>
        }
      >
        <div className="space-y-3">
          <div className="flex items-center gap-3">
            <div className="relative h-14 w-14 shrink-0 overflow-hidden rounded-xl border border-[var(--pisa-page-line)] bg-[var(--pisa-page-subtle)]">
              <Image
                src={effectiveIcon}
                alt="应用图标"
                width={56}
                height={56}
                className="object-cover"
              />
            </div>
            <div className="min-w-0 flex-1 space-y-1.5">
              <div className="flex items-center gap-2">
                <Text strong className="text-xs pisa-text-primary">
                  应用图标
                </Text>
                <Tag
                  color={pendingIcon ? "processing" : isDefaultIcon ? "default" : "blue"}
                  className="!mr-0 text-[10px]"
                >
                  {pendingIcon ? "待后台压缩上传" : isDefaultIcon ? "默认图标" : "自定义图标"}
                </Tag>
              </div>
              <Space size={6} wrap>
                <Button
                  size="small"
                  icon={<UploadOutlined />}
                  onClick={() => iconInputRef.current?.click()}
                >
                  更换图标
                </Button>
                {!isDefaultIcon && (
                  <Button
                    size="small"
                    icon={<UndoOutlined />}
                    onClick={onRestoreDefaultIcon}
                  >
                    恢复默认
                  </Button>
                )}
              </Space>
              <input
                ref={iconInputRef}
                type="file"
                accept="image/png,image/jpeg,image/webp"
                className="hidden"
                onChange={(e) => {
                  const file = e.currentTarget.files?.[0];
                  e.currentTarget.value = "";
                  if (file) onSelectIcon(file);
                }}
              />
            </div>
          </div>

          <Form.Item label="应用名称" className="!mb-0">
            <Input
              value={draft.appName}
              maxLength={64}
              placeholder={DEFAULT_UPDATE_APP_NAME}
              onChange={(e) => onChange({ ...draft, appName: e.target.value })}
              suffix={
                draft.appName.trim() !== DEFAULT_UPDATE_APP_NAME ? (
                  <Tooltip title="恢复默认名称">
                    <UndoOutlined
                      className="cursor-pointer pisa-text-secondary hover:text-blue-500"
                      onClick={() => onChange({ ...draft, appName: DEFAULT_UPDATE_APP_NAME })}
                    />
                  </Tooltip>
                ) : null
              }
            />
          </Form.Item>
        </div>
      </Card>

      <Card
        size="small"
        className="pisa-panel"
        title={
          <div className="flex items-center justify-between gap-2">
            <span className="inline-flex items-center gap-1.5 text-xs font-semibold pisa-text-primary">
              <PictureOutlined />
              新功能截图（{previewItems.length}/{MAX_PREVIEW_IMAGES}）
            </span>
            <Button
              size="small"
              type="primary"
              ghost
              icon={<PlusOutlined />}
              disabled={previewItems.length >= MAX_PREVIEW_IMAGES}
              onClick={() => previewInputRef.current?.click()}
            >
              选择截图
            </Button>
          </div>
        }
      >
        <input
          ref={previewInputRef}
          type="file"
          multiple
          accept="image/png,image/jpeg,image/webp"
          className="hidden"
          onChange={(e) => {
            const files = Array.from(e.currentTarget.files ?? []);
            e.currentTarget.value = "";
            if (files.length > 0) onSelectPreviews(files);
          }}
        />
        <Text type="secondary" className="block text-[11px] mb-2.5">
          支持多选或 Ctrl+V 粘贴，选择后仅在本地预览，确认发布时在后台压缩为 WebP（90% 质量）并上传；手机端与桌面端弹窗将以横向画廊展示，点击可放大。未配置时自动隐藏画廊。
        </Text>

        {previewItems.length === 0 ? (
          <div
            role="button"
            tabIndex={0}
            onClick={() => previewInputRef.current?.click()}
            onKeyDown={(e) => {
              if (e.key === "Enter") previewInputRef.current?.click();
            }}
            className="flex cursor-pointer flex-col items-center justify-center rounded-lg border border-dashed border-[var(--pisa-page-line)] bg-[var(--pisa-page-subtle)] py-6 text-center transition hover:border-blue-400"
          >
            <UploadOutlined className="text-lg pisa-text-secondary mb-1" />
            <Text type="secondary" className="text-xs">
              点击选择新功能截图，或 Ctrl+V 粘贴（PNG / JPG / WebP，后台压缩后 ≤ 5MB）
            </Text>
          </div>
        ) : (
          <Image.PreviewGroup>
            <div className="grid grid-cols-3 gap-2.5">
              {previewItems.map((item, idx) => (
                <div
                  key={item.key}
                  className="group flex flex-col overflow-hidden rounded-lg border border-[var(--pisa-page-line)] bg-[var(--pisa-page-subtle)]"
                >
                  <div className="relative aspect-[4/3] overflow-hidden bg-black/5">
                    <Image
                      src={item.kind === "uploaded" ? item.url : item.previewUrl}
                      alt={`截图 ${idx + 1}`}
                      width="100%"
                      height="100%"
                      className="object-cover"
                    />
                    <span className="pointer-events-none absolute left-1.5 top-1.5 rounded bg-black/55 px-1.5 py-0.5 text-[10px] font-semibold text-white">
                      #{idx + 1}
                    </span>
                    {item.kind === "pending" && (
                      <span className="pointer-events-none absolute right-1.5 top-1.5 rounded bg-blue-600/85 px-1.5 py-0.5 text-[10px] font-semibold text-white">
                        待上传
                      </span>
                    )}
                  </div>
                  <div className="truncate px-1.5 text-[10px] pisa-text-secondary" title={item.kind === "pending" ? item.file.name : undefined}>
                    {item.kind === "pending" ? item.file.name : "已上传"}
                  </div>
                  <div className="flex items-center justify-between px-1 py-1">
                    <Space size={2}>
                      <Button
                        type="text"
                        size="small"
                        disabled={idx === 0}
                        icon={<ArrowLeftOutlined className="text-[11px]" />}
                        onClick={() => onMovePreview(idx, -1)}
                      />
                      <Button
                        type="text"
                        size="small"
                        disabled={idx === previewItems.length - 1}
                        icon={<ArrowRightOutlined className="text-[11px]" />}
                        onClick={() => onMovePreview(idx, 1)}
                      />
                    </Space>
                    <Button
                      type="text"
                      size="small"
                      danger
                      icon={<DeleteOutlined className="text-[11px]" />}
                      onClick={() => onRemovePreview(item.key)}
                    />
                  </div>
                </div>
              ))}
            </div>
          </Image.PreviewGroup>
        )}
      </Card>

      <Card
        size="small"
        className="pisa-panel"
        title={
          <span className="text-xs font-semibold pisa-text-primary">
            按钮文案与颜色（留空走客户端默认；填单色自动渲染渐变）
          </span>
        }
      >
        <div className="space-y-3">
          {(
            [
              {
                key: "update",
                label: "立即更新按钮",
                textKey: "updateButtonText" as const,
                colorKey: "updateButtonColor" as const,
                defaultText: "立即更新",
                defaultColor: "#2F80ED",
                fallbackGradient: "linear-gradient(135deg, #56CCF2 0%, #2F80ED 100%)",
              },
              {
                key: "backup",
                label: "加速下载按钮",
                textKey: "backupButtonText" as const,
                colorKey: "backupButtonColor" as const,
                defaultText: "加速下载",
                defaultColor: "#10B981",
                fallbackGradient: "linear-gradient(135deg, #34D399 0%, #059669 100%)",
              },
              {
                key: "skip",
                label: "跳过更新按钮",
                textKey: "skipButtonText" as const,
                colorKey: "skipButtonColor" as const,
                defaultText: "跳过更新",
                defaultColor: "#2F80ED",
                fallbackGradient: "linear-gradient(135deg, #56CCF2 0%, #2F80ED 100%)",
              },
            ] as const
          ).map((item) => {
            const textVal = draft[item.textKey] ?? "";
            const colorVal = draft[item.colorKey] ?? "";
            const validHex = normalizeHexPreview(colorVal);
            const previewStyle = buildSingleColorGradient(validHex, item.fallbackGradient);
            const hasCustom = Boolean(textVal.trim() || colorVal.trim());
            return (
              <div
                key={item.key}
                className="rounded-lg border border-[var(--pisa-page-line)] bg-[var(--pisa-page-subtle)] p-2.5 space-y-2"
              >
                <div className="flex items-center justify-between gap-2">
                  <Text strong className="text-xs pisa-text-primary">
                    {item.label}
                  </Text>
                  <div className="flex items-center gap-2">
                    <span
                      className="inline-flex h-6 items-center rounded-full px-3 text-[11px] font-bold shadow-sm"
                      style={previewStyle}
                    >
                      {textVal.trim() || item.defaultText}
                    </span>
                    {hasCustom && (
                      <Tooltip title="恢复默认文案和颜色">
                        <Button
                          size="small"
                          type="text"
                          icon={<UndoOutlined className="text-[11px]" />}
                          onClick={() =>
                            onChange({
                              ...draft,
                              [item.textKey]: "",
                              [item.colorKey]: "",
                            })
                          }
                        />
                      </Tooltip>
                    )}
                  </div>
                </div>
                <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
                  <Input
                    size="small"
                    maxLength={32}
                    value={textVal}
                    placeholder={`默认：${item.defaultText}`}
                    onChange={(e) => onChange({ ...draft, [item.textKey]: e.target.value })}
                  />
                  <div className="flex items-center gap-1.5">
                    <input
                      type="color"
                      aria-label={`${item.label}颜色`}
                      value={validHex || item.defaultColor}
                      onChange={(e) =>
                        onChange({
                          ...draft,
                          [item.colorKey]: e.target.value.toUpperCase(),
                        })
                      }
                      className="h-6 w-8 shrink-0 cursor-pointer rounded border border-[var(--pisa-page-line)] bg-transparent p-0.5"
                    />
                    <Input
                      size="small"
                      maxLength={16}
                      value={colorVal}
                      placeholder={`单色 Hex，如 ${item.defaultColor}`}
                      status={colorVal.trim() && !validHex ? "error" : undefined}
                      onChange={(e) => onChange({ ...draft, [item.colorKey]: e.target.value })}
                    />
                  </div>
                </div>
              </div>
            );
          })}
        </div>
      </Card>
    </div>
  );
}
