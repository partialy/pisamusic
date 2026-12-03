import { useState } from "react";
import { Input, Segmented } from "antd";
import { CodeOutlined, EyeOutlined } from "@ant-design/icons";

type Props = {
  value: string;
  onChange: (value: string) => void;
  label: string;
  id?: string;
};

export function PlainTextEditor({ value, onChange, label, id }: Props) {
  const [mode, setMode] = useState<"code" | "preview">("code");

  return (
    <div className="space-y-2">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <label htmlFor={id} className="text-xs font-medium pisa-text-primary">
          {label}
        </label>
        <Segmented
          size="small"
          aria-label={`${label}视图切换`}
          value={mode}
          onChange={(next) => setMode(next as "code" | "preview")}
          options={[
            { label: "纯文本编辑", value: "code", icon: <CodeOutlined /> },
            { label: "实时预览", value: "preview", icon: <EyeOutlined /> },
          ]}
        />
      </div>

      {mode === "preview" ? (
        <div
          className="min-h-[240px] max-h-96 w-full overflow-y-auto whitespace-pre-wrap break-words rounded-lg border p-4 text-sm leading-relaxed pisa-text-primary"
          style={{
            borderColor: "var(--pisa-page-line)",
            background: "var(--pisa-page-subtle)",
          }}
        >
          {value || <span className="pisa-text-tertiary">暂无内容</span>}
        </div>
      ) : (
        <Input.TextArea
          id={id}
          value={value}
          onChange={(event) => onChange(event.target.value)}
          rows={12}
          placeholder="请输入纯文本内容，支持换行..."
          className="pisa-mono"
        />
      )}
    </div>
  );
}
