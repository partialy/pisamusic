import { useState, type ReactNode } from "react";
import { Input, InputNumber, Segmented, Space, Switch } from "antd";
import type { FaqDraft } from "../../types/faq";
import { FaqContentPreview } from "./FaqContentPreview";

type Fields = Pick<FaqDraft, "title" | "sortOrder" | "visible">;

export function FaqBasicFields({
  draft,
  disabled,
  onChange,
  extra,
}: {
  draft: Fields;
  disabled: boolean;
  onChange: (patch: Partial<Fields>) => void;
  extra?: ReactNode;
}) {
  return (
    <div className="space-y-3">
      <div className="space-y-1.5">
        <label className="block text-xs font-medium pisa-text-primary">问题标题</label>
        <Input
          value={draft.title}
          maxLength={200}
          showCount
          disabled={disabled}
          onChange={(e) => onChange({ title: e.target.value })}
          placeholder="请输入问题标题"
        />
      </div>
      <Space wrap size="large">
        {extra}
        <Space size={8}>
          <span className="text-xs pisa-text-secondary">排序</span>
          <InputNumber
            aria-label="问题排序"
            value={draft.sortOrder}
            precision={0}
            disabled={disabled}
            onChange={(value) => onChange({ sortOrder: value ?? 0 })}
          />
        </Space>
        <Space size={8}>
          <span className="text-xs pisa-text-secondary">客户端显示</span>
          <Switch
            aria-label="客户端显示"
            checked={draft.visible}
            disabled={disabled}
            onChange={(visible) => onChange({ visible })}
          />
        </Space>
      </Space>
    </div>
  );
}

export function FaqTextEditor({
  draft,
  disabled,
  onChange,
  showPreview = true,
}: {
  draft: Pick<FaqDraft, "title" | "answerHtml">;
  disabled: boolean;
  onChange: (html: string) => void;
  showPreview?: boolean;
}) {
  const [view, setView] = useState<"edit" | "preview">("edit");

  if (!showPreview) {
    return (
      <div className="space-y-2">
        <label className="block text-xs font-medium pisa-text-primary">正文内容（HTML）</label>
        <Input.TextArea
          rows={14}
          value={draft.answerHtml}
          disabled={disabled}
          maxLength={10000}
          showCount
          placeholder="输入 HTML 片段，仅支持安全排版标签"
          className="pisa-mono"
          onChange={(e) => onChange(e.target.value)}
        />
      </div>
    );
  }

  return (
    <div className="space-y-2">
      <div className="lg:hidden">
        <Segmented<"edit" | "preview">
          aria-label="问答正文视图"
          value={view}
          onChange={setView}
          options={[
            { label: "内容编辑", value: "edit" },
            { label: "实时预览", value: "preview" },
          ]}
        />
      </div>
      <div className="grid min-w-0 gap-4 lg:grid-cols-[minmax(0,14fr)_minmax(0,10fr)]">
        <div className={`min-w-0 space-y-2 ${view === "edit" ? "" : "hidden lg:block"}`}>
          <div className="hidden text-xs font-semibold pisa-text-primary lg:block">内容编辑</div>
          <Input.TextArea
            rows={14}
            value={draft.answerHtml}
            disabled={disabled}
            maxLength={10000}
            showCount
            placeholder="输入 HTML 片段，仅支持安全排版标签"
            className="pisa-mono"
            onChange={(e) => onChange(e.target.value)}
          />
        </div>
        <div className={`min-w-0 space-y-2 ${view === "preview" ? "" : "hidden lg:block"}`}>
          <div className="hidden text-xs font-semibold pisa-text-primary lg:block">实时预览</div>
          <div
            className="min-h-[240px] rounded-lg border p-3"
            style={{
              borderColor: "var(--pisa-page-line)",
              background: "var(--pisa-page-subtle)",
            }}
          >
            <div className="mb-2 text-sm font-semibold pisa-text-primary break-words">
              {draft.title || "问题标题"}
            </div>
            <FaqContentPreview type="text" answerHtml={draft.answerHtml} blocks={[]} />
          </div>
        </div>
      </div>
    </div>
  );
}
