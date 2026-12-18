import { Mark, Node, mergeAttributes } from "@tiptap/core";
import { NodeViewWrapper, ReactNodeViewRenderer, type NodeViewProps } from "@tiptap/react";
import { Button, Input, Space, Switch, Typography } from "antd";
import { DeleteOutlined, PlusOutlined } from "@ant-design/icons";
import { ActionBindingField } from "../pmAction/ActionBindingField";
import type { ActionBinding } from "../../shared/pmAction/protocol";
import {
  pmDocSchema,
  type PmDocActionItem,
  type PmDocCalloutAction,
  type PmDocCardTone,
  type PmDocKvItem,
} from "../../shared/pmDoc/protocol";

const CARD_TONE_DOTS: Record<PmDocCardTone, string> = {
  brand: "#0ea5e9",
  emerald: "#10b981",
  amber: "#f59e0b",
  violet: "#8b5cf6",
  rose: "#f43f5e",
};

export const PmToneMark = Mark.create({
  name: "pmTone",
  addAttributes() {
    return {
      tone: {
        default: null,
        parseHTML: (el) => (el as HTMLElement).getAttribute("data-pm-tone"),
        renderHTML: (attrs) =>
          attrs.tone ? { "data-pm-tone": attrs.tone, class: `pmdoc-tone-${attrs.tone}` } : {},
      },
    };
  },
  parseHTML() {
    return [{ tag: "span[data-pm-tone]" }];
  },
  renderHTML({ HTMLAttributes }) {
    return ["span", mergeAttributes(HTMLAttributes), 0];
  },
});

export const PmLinkMark = Mark.create({
  name: "pmLink",
  inclusive: false,
  addAttributes() {
    return {
      targetJson: {
        default: "",
        parseHTML: (el) => (el as HTMLElement).getAttribute("data-pm-link") ?? "",
        renderHTML: (attrs) => (attrs.targetJson ? { "data-pm-link": attrs.targetJson } : {}),
      },
    };
  },
  parseHTML() {
    return [{ tag: "a[data-pm-link]" }];
  },
  renderHTML({ HTMLAttributes }) {
    return ["a", mergeAttributes({ class: "pmdoc-inline-link" }, HTMLAttributes), 0];
  },
});

function PmImageNodeView({ node, updateAttributes, deleteNode, editor }: NodeViewProps) {
  const disabled = !editor.isEditable;
  const fileId = String(node.attrs.fileId ?? "");
  const alt = String(node.attrs.alt ?? "");
  const url = String(node.attrs.url ?? "");

  return (
    <NodeViewWrapper className="my-2.5" contentEditable={false}>
      <div className="overflow-hidden rounded-xl border border-[var(--pisa-page-line)] bg-[var(--pisa-surface-subtle)]">
        {url ? (
          <img
            src={url}
            alt={alt || "图片预览"}
            className="block max-h-[240px] w-full object-contain bg-black/5"
          />
        ) : (
          <div className="flex h-28 items-center justify-center text-xs pisa-text-secondary">
            图片文件：{fileId || "未绑定"}
          </div>
        )}
        <div className="flex flex-wrap items-center gap-2 border-t border-[var(--pisa-page-line)] px-3 py-2">
          <Input
            size="small"
            disabled={disabled}
            value={alt}
            maxLength={pmDocSchema.limits.maxAltLength}
            placeholder="图片说明（可选）"
            className="flex-1 min-w-[160px]"
            onChange={(e) => updateAttributes({ alt: e.target.value })}
          />
          <Typography.Text type="secondary" className="font-mono text-[11px]">
            {fileId.slice(0, 8)}…
          </Typography.Text>
          {!disabled && (
            <Button size="small" type="text" danger icon={<DeleteOutlined />} onClick={deleteNode}>
              删除
            </Button>
          )}
        </div>
      </div>
    </NodeViewWrapper>
  );
}

export const PmImageNode = Node.create({
  name: "pmImage",
  group: "block",
  atom: true,
  selectable: true,
  draggable: true,
  addAttributes() {
    return {
      fileId: { default: "" },
      alt: { default: "" },
      url: { default: "" },
      aspectRatio: { default: null },
    };
  },
  parseHTML() {
    return [{ tag: "div[data-pm-image]" }];
  },
  renderHTML({ HTMLAttributes }) {
    return ["div", mergeAttributes({ "data-pm-image": "true" }, HTMLAttributes)];
  },
  addNodeView() {
    return ReactNodeViewRenderer(PmImageNodeView);
  },
});

function ToneDots({
  value,
  disabled,
  onChange,
}: {
  value: PmDocCardTone;
  disabled: boolean;
  onChange: (tone: PmDocCardTone) => void;
}) {
  return (
    <Space size={6}>
      {pmDocSchema.cardTones.map((tone) => (
        <button
          key={tone}
          type="button"
          disabled={disabled}
          title={pmDocSchema.tones[tone].label}
          onClick={() => onChange(tone)}
          style={{
            width: 14,
            height: 14,
            borderRadius: "50%",
            background: CARD_TONE_DOTS[tone],
            border: value === tone ? "2px solid currentColor" : "2px solid transparent",
            cursor: disabled ? "not-allowed" : "pointer",
          }}
        />
      ))}
    </Space>
  );
}

function PmCalloutNodeView({ node, updateAttributes, deleteNode, editor }: NodeViewProps) {
  const disabled = !editor.isEditable;
  const tone = (pmDocSchema.cardTones.includes(node.attrs.tone) ? node.attrs.tone : "amber") as PmDocCardTone;
  const text = String(node.attrs.text ?? "");
  let action: PmDocCalloutAction | null = null;
  if (typeof node.attrs.actionJson === "string" && node.attrs.actionJson) {
    try {
      action = JSON.parse(node.attrs.actionJson) as PmDocCalloutAction;
    } catch {
      action = null;
    }
  }

  const updateAction = (next: PmDocCalloutAction | null) => {
    updateAttributes({ actionJson: next ? JSON.stringify(next) : "" });
  };

  return (
    <NodeViewWrapper className="my-2.5" contentEditable={false}>
      <div className="pmdoc-card rounded-xl p-3 space-y-2.5" data-tone={tone}>
        <div className="flex items-center justify-between gap-2">
          <Space size={8}>
            <Typography.Text strong className="text-xs">提示卡片</Typography.Text>
            <ToneDots value={tone} disabled={disabled} onChange={(next) => updateAttributes({ tone: next })} />
          </Space>
          {!disabled && (
            <Button size="small" type="text" danger icon={<DeleteOutlined />} onClick={deleteNode}>
              删除
            </Button>
          )}
        </div>
        <Input.TextArea
          size="small"
          disabled={disabled}
          autoSize={{ minRows: 2, maxRows: 6 }}
          value={text}
          placeholder="输入提示卡片文案..."
          onChange={(e) => updateAttributes({ text: e.target.value })}
        />
        <div className="flex flex-wrap items-center gap-2 pt-1">
          <Input
            size="small"
            disabled={disabled}
            value={action?.label ?? ""}
            placeholder="卡片按钮文案（可选）"
            style={{ width: 170 }}
            onChange={(e) => {
              const label = e.target.value;
              if (!label && !action?.binding) updateAction(null);
              else updateAction({ label, binding: action?.binding ?? { default: "pm://action/open_page?page=home" } });
            }}
          />
          {!disabled && (
            <ActionBindingField
              value={action?.binding ?? null}
              onChange={(binding: ActionBinding | null) => {
                if (!binding) updateAction(null);
                else updateAction({ label: action?.label?.trim() || "查看详情", binding });
              }}
            />
          )}
        </div>
      </div>
    </NodeViewWrapper>
  );
}

export const PmCalloutNode = Node.create({
  name: "pmCallout",
  group: "block",
  atom: true,
  selectable: true,
  draggable: true,
  addAttributes() {
    return {
      tone: { default: "amber" },
      text: { default: "" },
      actionJson: { default: "" },
    };
  },
  parseHTML() {
    return [{ tag: "div[data-pm-callout]" }];
  },
  renderHTML({ HTMLAttributes }) {
    return ["div", mergeAttributes({ "data-pm-callout": "true" }, HTMLAttributes)];
  },
  addNodeView() {
    return ReactNodeViewRenderer(PmCalloutNodeView);
  },
});

function PmKvCardNodeView({ node, updateAttributes, deleteNode, editor }: NodeViewProps) {
  const disabled = !editor.isEditable;
  const tone = (pmDocSchema.cardTones.includes(node.attrs.tone) ? node.attrs.tone : "emerald") as PmDocCardTone;
  let items: PmDocKvItem[] = [];
  if (typeof node.attrs.itemsJson === "string" && node.attrs.itemsJson) {
    try {
      const parsed = JSON.parse(node.attrs.itemsJson) as PmDocKvItem[];
      if (Array.isArray(parsed)) items = parsed;
    } catch {
      items = [];
    }
  }
  if (!items.length) items = [{ label: "项目", value: "内容" }];

  const saveItems = (next: PmDocKvItem[]) => updateAttributes({ itemsJson: JSON.stringify(next) });

  return (
    <NodeViewWrapper className="my-2.5" contentEditable={false}>
      <div className="pmdoc-card rounded-xl p-3 space-y-2" data-tone={tone}>
        <div className="flex items-center justify-between gap-2">
          <Space size={8}>
            <Typography.Text strong className="text-xs">摘要信息卡</Typography.Text>
            <ToneDots value={tone} disabled={disabled} onChange={(next) => updateAttributes({ tone: next })} />
          </Space>
          <Space size={4}>
            {!disabled && items.length < pmDocSchema.limits.maxKvItems && (
              <Button
                size="small"
                icon={<PlusOutlined />}
                onClick={() => saveItems([...items, { label: "新项目", value: "新内容" }])}
              >
                加一行
              </Button>
            )}
            {!disabled && (
              <Button size="small" type="text" danger icon={<DeleteOutlined />} onClick={deleteNode}>
                删除
              </Button>
            )}
          </Space>
        </div>
        <div className="space-y-1.5">
          {items.map((item, idx) => (
            <div key={idx} className="flex flex-wrap items-center gap-2">
              <Input
                size="small"
                disabled={disabled}
                value={item.label}
                placeholder="名称"
                style={{ width: 130 }}
                onChange={(e) => saveItems(items.map((x, i) => (i === idx ? { ...x, label: e.target.value } : x)))}
              />
              <Input
                size="small"
                disabled={disabled}
                value={item.value}
                placeholder="内容"
                className="flex-1 min-w-[140px]"
                onChange={(e) => saveItems(items.map((x, i) => (i === idx ? { ...x, value: e.target.value } : x)))}
              />
              <Space size={4}>
                <Typography.Text type="secondary" className="text-[11px]">强调</Typography.Text>
                <Switch
                  size="small"
                  disabled={disabled}
                  checked={Boolean(item.accent)}
                  onChange={(checked) => saveItems(items.map((x, i) => (i === idx ? { ...x, accent: checked } : x)))}
                />
              </Space>
              {!disabled && items.length > 1 && (
                <Button
                  size="small"
                  type="text"
                  danger
                  icon={<DeleteOutlined />}
                  onClick={() => saveItems(items.filter((_, i) => i !== idx))}
                />
              )}
            </div>
          ))}
        </div>
      </div>
    </NodeViewWrapper>
  );
}

export const PmKvCardNode = Node.create({
  name: "pmKvCard",
  group: "block",
  atom: true,
  selectable: true,
  draggable: true,
  addAttributes() {
    return {
      tone: { default: "emerald" },
      itemsJson: { default: JSON.stringify([{ label: "项目", value: "内容" }]) },
    };
  },
  parseHTML() {
    return [{ tag: "div[data-pm-kv-card]" }];
  },
  renderHTML({ HTMLAttributes }) {
    return ["div", mergeAttributes({ "data-pm-kv-card": "true" }, HTMLAttributes)];
  },
  addNodeView() {
    return ReactNodeViewRenderer(PmKvCardNodeView);
  },
});

function PmActionBarNodeView({ node, updateAttributes, deleteNode, editor }: NodeViewProps) {
  const disabled = !editor.isEditable;
  let actions: PmDocActionItem[] = [];
  if (typeof node.attrs.actionsJson === "string" && node.attrs.actionsJson) {
    try {
      const parsed = JSON.parse(node.attrs.actionsJson) as PmDocActionItem[];
      if (Array.isArray(parsed)) actions = parsed;
    } catch {
      actions = [];
    }
  }
  if (!actions.length) {
    actions = [{ label: "查看详情", binding: { default: "pm://action/open_page?page=home" } }];
  }

  const saveActions = (next: PmDocActionItem[]) => updateAttributes({ actionsJson: JSON.stringify(next) });

  return (
    <NodeViewWrapper className="my-2.5" contentEditable={false}>
      <div className="rounded-xl border border-[var(--pisa-page-line)] bg-[var(--pisa-surface-subtle)] p-3 space-y-2">
        <div className="flex items-center justify-between gap-2">
          <Typography.Text strong className="text-xs">跳转按钮组</Typography.Text>
          <Space size={4}>
            {!disabled && actions.length < pmDocSchema.limits.maxActionsPerBar && (
              <Button
                size="small"
                icon={<PlusOutlined />}
                onClick={() =>
                  saveActions([...actions, { label: "更多操作", binding: { default: "pm://action/open_page?page=home" } }])
                }
              >
                加按钮
              </Button>
            )}
            {!disabled && (
              <Button size="small" type="text" danger icon={<DeleteOutlined />} onClick={deleteNode}>
                删除
              </Button>
            )}
          </Space>
        </div>
        <div className="space-y-2">
          {actions.map((act, idx) => (
            <div key={idx} className="flex flex-wrap items-center gap-2">
              <Input
                size="small"
                disabled={disabled}
                value={act.label}
                placeholder="按钮文案"
                style={{ width: 160 }}
                onChange={(e) => saveActions(actions.map((x, i) => (i === idx ? { ...x, label: e.target.value } : x)))}
              />
              {!disabled && (
                <ActionBindingField
                  allowEmpty={false}
                  value={act.binding}
                  onChange={(binding) => {
                    if (binding) saveActions(actions.map((x, i) => (i === idx ? { ...x, binding } : x)));
                  }}
                />
              )}
              {!disabled && actions.length > 1 && (
                <Button
                  size="small"
                  type="text"
                  danger
                  icon={<DeleteOutlined />}
                  onClick={() => saveActions(actions.filter((_, i) => i !== idx))}
                />
              )}
            </div>
          ))}
        </div>
      </div>
    </NodeViewWrapper>
  );
}

export const PmActionBarNode = Node.create({
  name: "pmActionBar",
  group: "block",
  atom: true,
  selectable: true,
  draggable: true,
  addAttributes() {
    return {
      actionsJson: {
        default: JSON.stringify([{ label: "查看详情", binding: { default: "pm://action/open_page?page=home" } }]),
      },
    };
  },
  parseHTML() {
    return [{ tag: "div[data-pm-action-bar]" }];
  },
  renderHTML({ HTMLAttributes }) {
    return ["div", mergeAttributes({ "data-pm-action-bar": "true" }, HTMLAttributes)];
  },
  addNodeView() {
    return ReactNodeViewRenderer(PmActionBarNodeView);
  },
});
