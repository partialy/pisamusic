import { useEffect, useMemo, useRef, useState, type ReactNode } from "react";
import { EditorContent, useEditor } from "@tiptap/react";
import StarterKit from "@tiptap/starter-kit";
import Placeholder from "@tiptap/extension-placeholder";
import {
  Button,
  Divider,
  Dropdown,
  Input,
  Modal,
  Popover,
  Progress,
  Segmented,
  Space,
  Tooltip,
  Typography,
  message,
} from "antd";
import type { MenuProps } from "antd";
import {
  BgColorsOutlined,
  BoldOutlined,
  LinkOutlined,
  PictureOutlined,
  PlusOutlined,
  RedoOutlined,
  UndoOutlined,
} from "@ant-design/icons";
import { MODAL_WIDTH } from "../../constants/theme";
import { ModalTitle } from "../ui/ModalTitle";
import { ActionTemplateContext, type ActionTemplateVariable } from "../pmAction/actionTemplate";
import { ActionBindingField } from "../pmAction/ActionBindingField";
import type { ActionBinding, Platform } from "../../shared/pmAction/protocol";
import {
  isSafeHttpsUrl,
  pmDocSchema,
  type PmDoc,
  type PmDocBlockType,
  type PmDocLinkTarget,
  type PmDocPreset,
  type PmDocTone,
} from "../../shared/pmDoc/protocol";
import {
  PmActionBarNode,
  PmCalloutNode,
  PmImageNode,
  PmKvCardNode,
  PmLinkMark,
  PmToneMark,
} from "./extensions";
import { pmDocToTiptap, tiptapToPmDoc } from "./pmDocSerializer";
import { PmDocPreview } from "./PmDocPreview";
import "./pmDocEditor.css";

const TONE_SWATCH: Record<PmDocTone, string> = {
  brand: "#0077ff",
  emerald: "#10b981",
  amber: "#f59e0b",
  violet: "#8b5cf6",
  rose: "#f43f5e",
  muted: "#646c7a",
};

export type PmDocImageUploader = {
  upload: (file: File, onProgress: (percent: number) => void) => Promise<{ fileId: string; url: string }>;
  uploading?: boolean;
  uploadProgress?: number;
};

type Props = {
  templateVariables?: ActionTemplateVariable[];
  value: PmDoc;
  preset: PmDocPreset;
  disabled?: boolean;
  placeholder?: string;
  imageUploader?: PmDocImageUploader;
  onChange: (next: PmDoc) => void;
  showPreview?: boolean;
  previewTitle?: string;
  previewSubtitle?: string;
  renderPreview?: (ctx: { platform: Platform; doc: PmDoc }) => ReactNode;
};

export function PmDocEditor({
  value,
  preset,
  disabled = false,
  placeholder = "输入正文内容，回车分段；选中文字可加粗、改色或绑定跳转动作…",
  imageUploader,
  onChange,
  showPreview = true,
  previewTitle,
  previewSubtitle,
  renderPreview,
  templateVariables,
}: Props) {
  const allowedBlocks = useMemo(() => new Set<string>(pmDocSchema.presets[preset].blocks), [preset]);
  const [platform, setPlatform] = useState<Platform>("android");
  const [colorOpen, setColorOpen] = useState(false);
  const [linkModalOpen, setLinkModalOpen] = useState(false);
  const [linkKind, setLinkKind] = useState<"action" | "external">("action");
  const [linkText, setLinkText] = useState("");
  const [linkBinding, setLinkBinding] = useState<ActionBinding | null>(null);
  const [linkUrl, setLinkUrl] = useState("");
  const fileInputRef = useRef<HTMLInputElement | null>(null);
  const lastEmittedRef = useRef<string>("");
  const onChangeRef = useRef(onChange);
  onChangeRef.current = onChange;

  const editor = useEditor({
    extensions: [
      StarterKit.configure({
        blockquote: false,
        codeBlock: false,
        code: false,
        strike: false,
        heading: allowedBlocks.has("heading") ? { levels: [2, 3] } : false,
        bulletList: allowedBlocks.has("list") ? {} : false,
        orderedList: allowedBlocks.has("list") ? {} : false,
        horizontalRule: allowedBlocks.has("divider") ? {} : false,
      }),
      Placeholder.configure({ placeholder }),
      PmToneMark,
      PmLinkMark,
      PmImageNode,
      PmCalloutNode,
      PmKvCardNode,
      PmActionBarNode,
    ],
    editable: !disabled,
    content: pmDocToTiptap(value),
    editorProps: {
      attributes: {
        class: "pmdoc-prosemirror",
      },
    },
    onUpdate({ editor: instance }) {
      const nextDoc = tiptapToPmDoc(instance.getJSON());
      const serialized = JSON.stringify(nextDoc);
      lastEmittedRef.current = serialized;
      onChangeRef.current(nextDoc);
    },
  });

  useEffect(() => {
    if (!editor) return;
    editor.setEditable(!disabled);
  }, [editor, disabled]);

  useEffect(() => {
    if (!editor) return;
    const incoming = JSON.stringify(value);
    if (incoming === lastEmittedRef.current) return;
    lastEmittedRef.current = incoming;
    editor.commands.setContent(pmDocToTiptap(value), { emitUpdate: false });
  }, [editor, value]);

  function openLinkDialog() {
    if (!editor) return;
    const { from, to } = editor.state.selection;
    const selected = editor.state.doc.textBetween(from, to, " ").trim();
    setLinkText(selected || "查看详情");
    setLinkKind("action");
    setLinkBinding({ default: "pm://action/open_page?page=home" });
    setLinkUrl("https://pisamusic.partialy.cn/");
    setLinkModalOpen(true);
  }

  function confirmInsertLink() {
    if (!editor) return;
    const label = linkText.trim();
    if (!label) {
      void message.warning("请输入链接显示文字");
      return;
    }
    let target: PmDocLinkTarget;
    if (linkKind === "action") {
      if (!linkBinding) {
        void message.warning("请先配置站内跳转动作");
        return;
      }
      target = { kind: "action", binding: linkBinding };
    } else {
      const trimmedUrl = linkUrl.trim();
      if (!isSafeHttpsUrl(trimmedUrl)) {
        void message.warning("外部链接必须是有效的 HTTPS 地址");
        return;
      }
      target = { kind: "external", url: trimmedUrl };
    }

    const { from, to } = editor.state.selection;
    const targetJson = JSON.stringify(target);
    if (from === to) {
      editor
        .chain()
        .focus()
        .insertContent({
          type: "text",
          text: label,
          marks: [
            { type: "bold" },
            { type: "pmTone", attrs: { tone: "brand" } },
            { type: "pmLink", attrs: { targetJson } },
          ],
        })
        .run();
    } else {
      editor
        .chain()
        .focus()
        .setMark("pmLink", { targetJson })
        .setMark("pmTone", { tone: "brand" })
        .run();
    }
    setLinkModalOpen(false);
  }

  async function handleFileSelect(file: File) {
    if (!editor || !imageUploader) return;
    try {
      const res = await imageUploader.upload(file, () => undefined);
      editor
        .chain()
        .focus()
        .insertContent([
          {
            type: "pmImage",
            attrs: { fileId: res.fileId, url: res.url, alt: "" },
          },
          { type: "paragraph" },
        ])
        .run();
    } catch (err) {
      void message.error(err instanceof Error ? err.message : "图片上传失败");
    }
  }

  const extMenuItems: MenuProps["items"] = useMemo(() => {
    const items: NonNullable<MenuProps["items"]> = [];
    const add = (key: PmDocBlockType, label: string, onClick: () => void) => {
      if (!allowedBlocks.has(key)) return;
      items.push({ key, label, onClick });
    };
    add("heading", "小标题", () => editor?.chain().focus().toggleHeading({ level: 3 }).run());
    add("list", "要点列表", () => editor?.chain().focus().toggleBulletList().run());
    add("callout", "提示卡片", () =>
      editor
        ?.chain()
        .focus()
        .insertContent([
          { type: "pmCallout", attrs: { tone: "amber", text: "补充提示信息", actionJson: "" } },
          { type: "paragraph" },
        ])
        .run(),
    );
    add("kv_card", "摘要信息卡", () =>
      editor
        ?.chain()
        .focus()
        .insertContent([
          {
            type: "pmKvCard",
            attrs: {
              tone: "emerald",
              itemsJson: JSON.stringify([
                { label: "项目", value: "+100 次", accent: true },
                { label: "有效期", value: "30 天" },
              ]),
            },
          },
          { type: "paragraph" },
        ])
        .run(),
    );
    add("action_bar", "跳转按钮", () =>
      editor
        ?.chain()
        .focus()
        .insertContent([
          {
            type: "pmActionBar",
            attrs: {
              actionsJson: JSON.stringify([
                { label: "查看详情", binding: { default: "pm://action/open_page?page=home" } },
              ]),
            },
          },
          { type: "paragraph" },
        ])
        .run(),
    );
    add("divider", "分割线", () => editor?.chain().focus().setHorizontalRule().run());
    return items;
  }, [allowedBlocks, editor]);

  const colorPopoverContent = (
    <div className="grid grid-cols-2 gap-1.5 w-[184px]">
      <Button
        size="small"
        onClick={() => {
          editor?.chain().focus().unsetMark("pmTone").run();
          setColorOpen(false);
        }}
      >
        默认文本
      </Button>
      {(Object.keys(pmDocSchema.tones) as PmDocTone[]).map((tone) => (
        <Button
          key={tone}
          size="small"
          onClick={() => {
            editor?.chain().focus().setMark("pmTone", { tone }).run();
            setColorOpen(false);
          }}
        >
          <span
            style={{
              display: "inline-block",
              width: 10,
              height: 10,
              borderRadius: "50%",
              background: TONE_SWATCH[tone],
              marginRight: 5,
            }}
          />
          {pmDocSchema.tones[tone].label}
        </Button>
      ))}
    </div>
  );

  const editorBox = (
    <div className="pmdoc-editor-surface rounded-xl border border-[var(--pisa-page-line)] bg-[var(--pisa-page-surface)] overflow-hidden">
      {/* 极简工具栏：加粗 / 语义色 / 动作链接 / 图片 + 可拓展插入块 + 撤销重做 */}
      <div className="flex flex-wrap items-center justify-between gap-2 border-b border-[var(--pisa-page-line)] bg-[var(--pisa-page-subtle)] px-2.5 py-2">
        <Space size={4} wrap>
          <Tooltip title="加粗">
            <Button
              size="small"
              type={editor?.isActive("bold") ? "primary" : "text"}
              disabled={disabled}
              icon={<BoldOutlined />}
              onClick={() => editor?.chain().focus().toggleBold().run()}
            />
          </Tooltip>

          <Popover
            trigger="click"
            open={colorOpen && !disabled}
            onOpenChange={setColorOpen}
            content={colorPopoverContent}
            placement="bottomLeft"
          >
            <Tooltip title="文本语义色（自动适配浅/深色）">
              <Button size="small" type="text" disabled={disabled} icon={<BgColorsOutlined />} />
            </Tooltip>
          </Popover>

          <Tooltip title="插入站内动作或 HTTPS 链接">
            <Button size="small" type="text" disabled={disabled} icon={<LinkOutlined />} onClick={openLinkDialog}>
              动作/链接
            </Button>
          </Tooltip>

          {imageUploader && allowedBlocks.has("image") && (
            <>
              <input
                ref={fileInputRef}
                type="file"
                accept="image/jpeg,image/png,image/webp"
                className="hidden"
                onChange={(e) => {
                  const file = e.target.files?.[0];
                  e.target.value = "";
                  if (file) void handleFileSelect(file);
                }}
              />
              <Button
                size="small"
                type="text"
                disabled={disabled || Boolean(imageUploader.uploading)}
                loading={Boolean(imageUploader.uploading)}
                icon={<PictureOutlined />}
                onClick={() => fileInputRef.current?.click()}
              >
                图片
              </Button>
            </>
          )}

          {extMenuItems.length > 0 && (
            <>
              <Divider type="vertical" className="!mx-1" />
              <Dropdown menu={{ items: extMenuItems }} trigger={["click"]} disabled={disabled}>
                <Button size="small" type="dashed" icon={<PlusOutlined />} disabled={disabled}>
                  插入块
                </Button>
              </Dropdown>
            </>
          )}
        </Space>

        <Space size={2}>
          <Tooltip title="撤销">
            <Button
              size="small"
              type="text"
              disabled={disabled || !editor?.can().undo()}
              icon={<UndoOutlined />}
              onClick={() => editor?.chain().focus().undo().run()}
            />
          </Tooltip>
          <Tooltip title="重做">
            <Button
              size="small"
              type="text"
              disabled={disabled || !editor?.can().redo()}
              icon={<RedoOutlined />}
              onClick={() => editor?.chain().focus().redo().run()}
            />
          </Tooltip>
        </Space>
      </div>

      {imageUploader?.uploading && (
        <div className="px-3 pt-2">
          <Progress percent={imageUploader.uploadProgress ?? 0} size="small" status="active" />
        </div>
      )}

      <div className="px-4 py-3 max-h-[56vh] overflow-y-auto">
        <EditorContent editor={editor} />
      </div>

      <div className="flex items-center justify-between border-t border-[var(--pisa-page-line)] bg-[var(--pisa-page-subtle)] px-3 py-1.5 text-[11px] pisa-text-secondary">
        <span>回车分段 · Shift+Enter 换行 · 选中文字可加粗、改色或绑定站内动作</span>
        <span>
          {value.blocks.length} / {pmDocSchema.presets[preset].maxBlocks} 块
        </span>
      </div>
    </div>
  );

  return (
    <ActionTemplateContext.Provider value={templateVariables ?? []}>
      {showPreview ? (
        <div className="grid min-w-0 grid-cols-1 gap-4 lg:grid-cols-[minmax(0,1.25fr)_minmax(0,0.85fr)]">
          <div className="min-w-0">{editorBox}</div>
          <div className="min-w-0">
            {renderPreview ? (
              renderPreview({ platform, doc: value })
            ) : (
              <PmDocPreview
                doc={value}
                title={previewTitle}
                subtitle={previewSubtitle}
                platform={platform}
                onPlatformChange={setPlatform}
              />
            )}
          </div>
        </div>
      ) : (
        editorBox
      )}

      <Modal
        open={linkModalOpen}
        centered
        width={MODAL_WIDTH.sm}
        title={<ModalTitle title="插入站内动作 / 外部链接" />}
        onCancel={() => setLinkModalOpen(false)}
        onOk={confirmInsertLink}
        okText="插入"
        cancelText="取消"
        destroyOnClose
      >
        <div className="space-y-3">
          <Segmented
            block
            value={linkKind}
            options={[
              { label: "站内动作（ActionBinding）", value: "action" },
              { label: "外部网页（HTTPS）", value: "external" },
            ]}
            onChange={(val) => setLinkKind(val as "action" | "external")}
          />

          <div className="space-y-1">
            <Typography.Text className="text-xs font-medium">显示文案</Typography.Text>
            <Input
              value={linkText}
              maxLength={pmDocSchema.limits.maxLabelLength}
              placeholder="例如：前往萤火计划"
              onChange={(e) => setLinkText(e.target.value)}
            />
          </div>

          {linkKind === "action" ? (
            <div className="rounded-lg border border-[var(--pisa-page-line)] p-3">
              <ActionBindingField allowEmpty={false} value={linkBinding} onChange={setLinkBinding} />
            </div>
          ) : (
            <div className="space-y-1">
              <Typography.Text className="text-xs font-medium">目标网址（仅允许 HTTPS）</Typography.Text>
              <Input
                value={linkUrl}
                placeholder="https://pisamusic.partialy.cn/"
                onChange={(e) => setLinkUrl(e.target.value)}
              />
            </div>
          )}
        </div>
      </Modal>
    </ActionTemplateContext.Provider>
  );
}