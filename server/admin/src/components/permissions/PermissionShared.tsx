import { Segmented, Switch, Tag } from "antd";
import type { PermissionEffectiveState, PermissionMode } from "../../types/permissions";

export function PermissionSwitchRow({
  label,
  hint,
  checked,
  disabled,
  onChange,
}: {
  label: string;
  hint?: string;
  checked: boolean;
  disabled?: boolean;
  onChange: (checked: boolean) => void;
}) {
  return (
    <div className="flex items-center justify-between gap-4 rounded-lg border border-[var(--pisa-page-line)] bg-[var(--pisa-page-subtle)] px-3.5 py-2.5">
      <div className="min-w-0">
        <div className="text-sm font-medium pisa-text-primary">{label}</div>
        {hint ? <div className="mt-0.5 text-xs pisa-text-tertiary">{hint}</div> : null}
      </div>
      <Switch
        checked={checked}
        disabled={disabled}
        checkedChildren="开"
        unCheckedChildren="关"
        onChange={onChange}
      />
    </div>
  );
}

export function PermissionEffectiveTag({ state }: { state: PermissionEffectiveState }) {
  if (state.source === "banned") {
    return <Tag color="error" style={{ marginInlineEnd: 0 }}>封禁</Tag>;
  }
  if (state.source === "vip") {
    return <Tag color="gold" style={{ marginInlineEnd: 0 }}>允许 · VIP</Tag>;
  }
  return state.allowed ? (
    <Tag color="success" style={{ marginInlineEnd: 0 }}>允许</Tag>
  ) : (
    <Tag color="error" style={{ marginInlineEnd: 0 }}>禁止</Tag>
  );
}

export function PermissionModeSegmented({
  value,
  disabled,
  block,
  size = "small",
  onChange,
}: {
  value: PermissionMode;
  disabled?: boolean;
  block?: boolean;
  size?: "small" | "middle" | "large";
  onChange: (next: PermissionMode) => void;
}) {
  return (
    <Segmented<PermissionMode>
      size={size}
      block={block}
      disabled={disabled}
      value={value}
      onChange={onChange}
      options={[
        {
          label: (
            <span className={value === "deny" ? "font-medium text-[#cf1322] dark:text-[#ff7875]" : undefined}>
              关
            </span>
          ),
          value: "deny",
        },
        {
          label: <span className={value === "inherit" ? "font-medium" : undefined}>全局</span>,
          value: "inherit",
        },
        {
          label: (
            <span className={value === "allow" ? "font-medium text-[#389e0d] dark:text-[#73d13d]" : undefined}>
              开
            </span>
          ),
          value: "allow",
        },
      ]}
    />
  );
}
