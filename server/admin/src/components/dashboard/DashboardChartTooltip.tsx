import "./dashboard.css";

const SERIES_NAME_MAP: Record<string, string> = {
  newUsers: "新增用户",
  totalUsers: "累计用户",
  newAndroidDevices: "Android 新增设备",
  newDesktopDevices: "PC 新增设备",
  totalDevices: "累计设备",
  activeAndroidDevices: "Android 活跃设备",
  activeDesktopDevices: "PC 活跃设备",
  activeUsers: "活跃用户 (DAU)",
  siteVisits: "官网访客 (UV)",
  sitePageViews: "页面浏览 (PV)",
  androidDownloads: "Android 下载",
  desktopDownloads: "PC 下载",
  songDownloads: "歌曲下载",
  count: "设备数",
  value: "数值",
};

interface TooltipPayloadItem {
  name?: string;
  value?: number | string;
  color?: string;
  dataKey?: string | number;
  stroke?: string;
  fill?: string;
  payload?: { fill?: string };
}

export interface DashboardChartTooltipProps {
  active?: boolean;
  payload?: TooltipPayloadItem[];
  label?: string;
}

export default function DashboardChartTooltip({
  active,
  payload,
  label,
}: DashboardChartTooltipProps) {
  if (!active || !payload || payload.length === 0) {
    return null;
  }

  return (
    <div className="pisa-dash-tooltip">
      {label ? <div className="pisa-dash-tooltip-label">{label}</div> : null}
      <div className="pisa-dash-tooltip-list">
        {payload.map((item, idx) => {
          const key = String(item.dataKey || item.name || "");
          const displayName =
            (item.name && SERIES_NAME_MAP[item.name]) ||
            SERIES_NAME_MAP[key] ||
            item.name ||
            key;
          const color = item.color || item.stroke || item.fill || item.payload?.fill || "#1677ff";
          const rawVal = item.value;
          const formattedVal =
            typeof rawVal === "number"
              ? new Intl.NumberFormat("zh-CN").format(rawVal)
              : (rawVal ?? 0);

          return (
            <div key={`${key}-${idx}`} className="pisa-dash-tooltip-row">
              <span className="pisa-dash-tooltip-name">
                <span className="pisa-dash-legend-dot" style={{ backgroundColor: color }} />
                <span>{displayName}</span>
              </span>
              <span className="pisa-dash-tooltip-value">{formattedVal}</span>
            </div>
          );
        })}
      </div>
    </div>
  );
}
