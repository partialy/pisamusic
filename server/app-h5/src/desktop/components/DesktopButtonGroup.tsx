import type { ReactNode } from "react";

export type DesktopButtonGroupItem = {
  key: string;
  label: string;
  icon?: ReactNode;
  active?: boolean;
  disabled?: boolean;
  title?: string;
};

type DesktopButtonGroupProps = {
  items: DesktopButtonGroupItem[];
  onSelect: (key: string) => void;
  ariaLabel?: string;
  className?: string;
};

/** 复刻 yixi BatchSegmentedActions.vue 的胶囊分段按钮组 */
export default function DesktopButtonGroup({
  items,
  onSelect,
  ariaLabel = "操作分组",
  className = "",
}: DesktopButtonGroupProps) {
  if (items.length === 0) return null;

  return (
    <div role="group" aria-label={ariaLabel} className={`yixi-btn-group ${className}`}>
      {items.map((item) => (
        <button
          key={item.key}
          type="button"
          disabled={item.disabled}
          title={item.title || item.label}
          aria-pressed={item.active}
          onClick={() => onSelect(item.key)}
          className={`yixi-btn-group__item ${item.active ? "is-active" : ""}`}
        >
          {item.icon ? <span className="inline-flex shrink-0 items-center">{item.icon}</span> : null}
          <span>{item.label}</span>
        </button>
      ))}
    </div>
  );
}
