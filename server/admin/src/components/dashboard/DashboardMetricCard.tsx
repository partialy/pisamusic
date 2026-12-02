import { Tag } from "antd";
import "./dashboard.css";

export interface DashboardMetricCardProps {
  label: string;
  value: number | string;
  hint?: string;
  accentColor?: string;
  badge?: string;
  badgeColor?: string;
  isBytes?: boolean;
  onClick?: () => void;
}

export function formatBytes(bytes: number): string {
  if (!Number.isFinite(bytes) || bytes <= 0) return "0 B";
  const units = ["B", "KB", "MB", "GB", "TB"];
  const i = Math.floor(Math.log(bytes) / Math.log(1024));
  const idx = Math.min(i, units.length - 1);
  const formatted = (bytes / Math.pow(1024, idx)).toFixed(idx === 0 ? 0 : 1);
  return `${formatted} ${units[idx]}`;
}

export default function DashboardMetricCard({
  label,
  value,
  hint,
  badge,
  badgeColor,
  isBytes,
  onClick,
}: DashboardMetricCardProps) {
  let displayValue = typeof value === "number" ? new Intl.NumberFormat("zh-CN").format(value) : value;
  if (isBytes && typeof value === "number") {
    displayValue = formatBytes(value);
  }

  const content = (
    <>
      <div className="pisa-dash-kpi-head">
        <span className="pisa-dash-kpi-label">{label}</span>
        {badge ? (
          <Tag color={badgeColor} bordered style={{ marginInlineEnd: 0 }}>
            {badge}
          </Tag>
        ) : null}
      </div>
      <div className="pisa-dash-kpi-value" title={String(displayValue)}>
        {displayValue}
      </div>
      {hint ? (
        <p className="pisa-dash-kpi-sub" title={hint}>
          {hint}
        </p>
      ) : null}
    </>
  );

  if (onClick) {
    return (
      <button
        type="button"
        className="pisa-dash-kpi pisa-dash-kpi--clickable"
        onClick={onClick}
      >
        {content}
      </button>
    );
  }

  return <div className="pisa-dash-kpi">{content}</div>;
}
