import { useEffect, useState } from "react";
import { Tag, Typography } from "antd";
import {
  AppstoreOutlined,
  BulbOutlined,
  ClockCircleOutlined,
  CrownOutlined,
  DownloadOutlined,
  HistoryOutlined,
  InfoCircleOutlined,
  LinkOutlined,
  LoginOutlined,
  MessageOutlined,
  NotificationOutlined,
  PlayCircleOutlined,
  ReadOutlined,
  RightOutlined,
  RocketOutlined,
  ScanOutlined,
  SettingOutlined,
  ShareAltOutlined,
  SoundOutlined,
} from "@ant-design/icons";
import {
  DEFAULT_SIDEBAR_BADGE_RULE,
  SIDEBAR_BUILTIN_META,
  type SidebarBadgeRule,
  type SidebarBuiltinIconType,
  type SidebarBuiltinItem,
  type SidebarMenuConfig,
  type SidebarMenuItem,
} from "../../types/sidebarMenu";

const BADGE_TZ_OFFSET_MS = 8 * 3600_000;

function clampBadgeMinute(value: number, min: number, max: number): number {
  return Math.min(max, Math.max(min, value));
}

/**
 * 预览判定：按 item.badgeRule + 当前周期显示/隐藏，与入口业务内容无关。
 * always→显示；off→回退旧 badgeType；scheduled→按 UTC+8 周期窗口判定。
 * 预览不模拟客户端「点击后本周期隐藏」的消除状态，仅示意当前周期是否命中。
 */
function isSidebarBadgeVisible(item: SidebarMenuItem, nowMs: number): boolean {
  const rule: SidebarBadgeRule = item.badgeRule ?? DEFAULT_SIDEBAR_BADGE_RULE;
  if (rule.mode === "always") return true;
  if (rule.mode === "off") {
    return item.badgeType === "dot_once" || item.badgeType === "dot_always";
  }

  const shifted = new Date(nowMs + BADGE_TZ_OFFSET_MS);
  const y = shifted.getUTCFullYear();
  const m = shifted.getUTCMonth();
  const d = shifted.getUTCDate();
  const h = shifted.getUTCHours();
  const dow = shifted.getUTCDay();
  const mondayDiff = dow === 0 ? 6 : dow - 1;

  let periodStartUtcMs: number;
  let totalMinutes: number;
  switch (rule.period) {
    case "hourly":
      periodStartUtcMs = Date.UTC(y, m, d, h, 0, 0);
      totalMinutes = 60;
      break;
    case "daily":
      periodStartUtcMs = Date.UTC(y, m, d, 0, 0);
      totalMinutes = 1440;
      break;
    case "weekly":
      periodStartUtcMs = Date.UTC(y, m, d - mondayDiff, 0, 0);
      totalMinutes = 10080;
      break;
    case "monthly":
      periodStartUtcMs = Date.UTC(y, m, 1, 0, 0);
      totalMinutes = new Date(Date.UTC(y, m + 1, 0)).getUTCDate() * 1440;
      break;
    default:
      periodStartUtcMs = Date.UTC(y, m, d, 0, 0);
      totalMinutes = 1440;
  }

  const periodStartMs = periodStartUtcMs - BADGE_TZ_OFFSET_MS;
  const offsetMinute = Math.floor((nowMs - periodStartMs) / 60000);
  const start = clampBadgeMinute(rule.startMinute, 0, totalMinutes);
  const end = rule.endMinute > 0 ? clampBadgeMinute(rule.endMinute, 0, totalMinutes) : totalMinutes;
  return end > start && offsetMinute >= start && offsetMinute < end;
}

function PresetIcon({ iconKey, className }: { iconKey: string; className?: string }) {
  switch (iconKey) {
    case "login":
      return <LoginOutlined className={className} />;
    case "alarm":
      return <ClockCircleOutlined className={className} />;
    case "theme":
      return <BulbOutlined className={className} />;
    case "feedback":
      return <MessageOutlined className={className} />;
    case "announcement":
      return <NotificationOutlined className={className} />;
    case "update":
      return <RocketOutlined className={className} />;
    case "settings":
      return <SettingOutlined className={className} />;
    case "scan":
      return <ScanOutlined className={className} />;
    case "about":
      return <InfoCircleOutlined className={className} />;
    case "share":
      return <ShareAltOutlined className={className} />;
    case "crown":
      return <CrownOutlined className={className} />;
    case "download":
      return <DownloadOutlined className={className} />;
    case "audio_quality":
      return <SoundOutlined className={className} />;
    case "play":
      return <PlayCircleOutlined className={className} />;
    case "library":
      return <ReadOutlined className={className} />;
    case "history":
      return <HistoryOutlined className={className} />;
    case "link":
    default:
      return <LinkOutlined className={className} />;
  }
}

function PreviewIcon({
  iconType,
  iconValue,
  iconColor,
  iconId,
  iconUrl,
  alt,
  defaultKey,
  sizeClass,
}: {
  iconType: SidebarBuiltinIconType;
  iconValue: string;
  iconColor?: string;
  iconId: string;
  iconUrl: string;
  alt: string;
  defaultKey?: string;
  sizeClass: string;
}) {
  const palette = ["#2196F3", "#8B5CF6", "#14A68B", "#E69A24", "#D9579A", "#5275D9", "#0B9EAC", "#E47C35", "#3DA65A"];
  const fixed: Record<string, number> = { import_playlists: 2, firefly: 3, kl_auto: 3, contact_author: 0, link_import: 0, sleep_timer: 1, theme: 4 };
  const hash = iconId.split("").reduce((h, c) => (Math.imul(h, 31) + c.charCodeAt(0)) | 0, 0);
  const darkPalette = ["#64B5F6", "#B39DFF", "#4DD6B5", "#FFC46B", "#F18DBF", "#91AAFF", "#55D1DF", "#FFAB73", "#75D990"];
  const index = Object.prototype.hasOwnProperty.call(fixed, iconId) ? fixed[iconId] : ((hash % palette.length + palette.length) % palette.length);
  const color = iconColor && /^#[0-9a-f]{6}$/i.test(iconColor) ? iconColor : `light-dark(${palette[index]}, ${darkPalette[index]})`;
  if (iconType === "none") return null;
  if (iconType === "default") {
    return <span style={{ color }} className="inline-flex shrink-0"><PresetIcon iconKey={defaultKey ?? "link"} className={sizeClass} /></span>;
  }
  if (iconType === "image") {
    const src = iconUrl || iconValue;
    return src ? (
      <img src={src} alt={alt} className={`${sizeClass} rounded object-cover shrink-0`} />
    ) : (
      <AppstoreOutlined className={`${sizeClass} shrink-0`} />
    );
  }
  if (iconType === "svg") {
    const safeSvg = iconValue.replace(/<script[\s\S]*?<\/script>/gi, "");
    return (
      <span
        className={`inline-flex items-center justify-center shrink-0 ${sizeClass} [&>svg]:w-full [&>svg]:h-full`}
        style={{ color }}
        dangerouslySetInnerHTML={{ __html: safeSvg }}
      />
    );
  }
  return <span style={{ color }} className="inline-flex shrink-0"><PresetIcon iconKey={iconValue} className={sizeClass} /></span>;
}

function GridPreview({
  items,
  topMargin,
  nowMs,
}: {
  items: SidebarMenuItem[];
  topMargin?: boolean;
  nowMs: number;
}) {
  if (!items.length) return null;
  return (
    <div className={`mx-2 grid grid-cols-4 pisa-text-primary ${topMargin ? "mt-2" : ""}`}>
      {items.map((item) => {
        const hasDot = isSidebarBadgeVisible(item, nowMs);
        return (
          <div key={item.id} className="flex flex-col items-center justify-center py-2.5 px-1">
            <div className="mb-1.5 flex h-10 w-10 items-center justify-center rounded-full bg-[var(--pisa-page-surface)]">
              <PreviewIcon
                iconType={item.iconType}
                iconValue={item.iconValue}
                iconColor={item.iconColor}
                iconId={item.id}
                iconUrl={item.iconUrl}
                alt={item.name}
                sizeClass="h-6 w-6 text-xl"
              />
            </div>
            <div className="flex items-center justify-center gap-1 max-w-full">
              {hasDot && <span className="h-1.5 w-1.5 rounded-full bg-red-500 shrink-0" />}
              <span className="truncate text-[11px] leading-tight">{item.name}</span>
            </div>
          </div>
        );
      })}
    </div>
  );
}

function BuiltinRowPreview({
  item,
}: {
  item: SidebarBuiltinItem;
}) {
  const meta = SIDEBAR_BUILTIN_META.find((m) => m.key === item.key);
  const title = item.name.trim() || meta?.defaultName || item.key;
  const subText = "pisa-text-secondary";
  return (
    <div className="flex items-center min-h-[44px] px-4 py-2 text-[13px]">
      {item.iconType !== "none" && (
        <span className="mr-3.5 flex h-5 w-5 items-center justify-center">
          <PreviewIcon
            iconType={item.iconType}
            iconValue={item.iconValue}
            iconColor={item.iconColor}
            iconId={item.key}
            iconUrl={item.iconUrl}
            alt={title}
            defaultKey={meta?.defaultIconKey}
            sizeClass="h-5 w-5 text-base"
          />
        </span>
      )}
      <span className="flex-1 truncate">{title}</span>
      {item.key === "import_playlists" && (
        <span className="mr-1.5 flex items-center gap-1 text-[10px]">
          <span className="inline-flex h-4 w-4 items-center justify-center rounded bg-blue-500/15 text-blue-500 font-semibold">
            K
          </span>
          <span className="inline-flex h-4 w-4 items-center justify-center rounded bg-slate-500/15 text-slate-400 font-semibold">
            Y
          </span>
        </span>
      )}
      {item.key === "sleep_timer" && (
        <span className={`mr-1.5 text-[11px] ${subText}`}>09:42</span>
      )}
      {item.key === "theme" && (
        <BulbOutlined className={`mr-1.5 text-sm ${subText}`} />
      )}
      <RightOutlined className={`text-[10px] ${subText}`} />
    </div>
  );
}

export default function SidebarMenuPreview({ config }: { config: SidebarMenuConfig }) {
  // 每 60 秒触发一次重渲染，保证定时红点随当前时间变化。
  const [, setTick] = useState(0);
  useEffect(() => {
    const timer = window.setInterval(() => setTick((v) => v + 1), 60_000);
    return () => window.clearInterval(timer);
  }, []);
  const nowMs = Date.now();

  const visibleBuiltinItems = config.builtinItems.filter((item) => item.enabled);
  const activeListSections = config.listSections
    .filter((sec) => sec.enabled)
    .map((sec) => ({
      ...sec,
      items: sec.items.filter((i) => i.enabled),
    }))
    .filter((sec) => sec.items.length > 0);

  const activeGridItems = config.gridSection.enabled
    ? config.gridSection.items.filter((i) => i.enabled)
    : [];

  const hasVisibleDot = [
    ...activeListSections.flatMap((s) => s.items),
    ...activeGridItems,
  ].some((i) => isSidebarBadgeVisible(i, nowMs));

  const shellBg = "bg-[var(--pisa-page-subtle)] pisa-text-primary";
  const dividerBg = "bg-[var(--pisa-page-line)]";
  const subText = "pisa-text-secondary";

  return (
    <section className="pisa-panel">
      <div className="pisa-panel-head"><h2 className="pisa-panel-title">客户端侧栏实时预览</h2></div>
      <div className="pisa-panel-body">
        <div className="mb-3 flex items-center justify-between text-xs pisa-text-secondary">
          <span>外层「三条杠」按钮状态：</span>
          {hasVisibleDot ? (
            <Tag color="red">显示红点（存在命中规则的入口）</Tag>
          ) : (
            <Tag>无红点</Tag>
          )}
        </div>

        <div
          className={`mx-auto flex max-w-[300px] h-[460px] flex-col rounded-2xl border border-[var(--pisa-page-line)] overflow-hidden ${shellBg}`}
        >
          <div className="flex shrink-0 items-center px-4 pt-3.5 pb-2.5">
            <div className="h-9 w-9 rounded-full bg-[var(--pisa-shell-accent-bg)] flex items-center justify-center text-xs font-semibold text-[var(--pisa-shell-accent-text)] shrink-0">
              PM
            </div>
            <span className="ml-2.5 text-sm font-medium truncate">PisaMusic 用户</span>
            <RightOutlined className={`mx-1 shrink-0 text-[10px] ${subText}`} />
            <span className="ml-auto inline-flex shrink-0 items-center gap-1 rounded-full bg-[var(--pisa-page-surface)] px-2.5 py-1.5 text-xs">
              <ScanOutlined aria-hidden="true" />
              扫一扫
            </span>
          </div>

          <div className="min-h-0 flex-1 overflow-y-auto pb-2">
            {config.gridSection.position === "top" && (
              <GridPreview
                items={activeGridItems}
                nowMs={nowMs}
              />
            )}

            {visibleBuiltinItems.map((item) => (
              <BuiltinRowPreview key={item.key} item={item} />
            ))}

            {/* 多区块动态横栏：有标题显示标题，无标题显示分割线 */}
            {activeListSections.map((sec) => (
              <div key={sec.id}>
                {sec.title.trim() ? (
                  <div className={`px-4 py-1 text-[11px] ${subText}`}>{sec.title.trim()}</div>
                ) : (
                  <div className={`mx-4 my-1 h-px ${dividerBg}`} />
                )}
                {sec.items.map((item) => (
                  <div key={item.id} className="flex items-center min-h-[44px] px-4 py-2 text-[13px]">
                    {item.iconType !== "none" && (
                      <span className="mr-3.5 flex h-5 w-5 items-center justify-center">
                        <PreviewIcon
                          iconType={item.iconType}
                          iconValue={item.iconValue}
                          iconColor={item.iconColor}
                          iconId={item.id}
                          iconUrl={item.iconUrl}
                          alt={item.name}
                          sizeClass="h-5 w-5 text-base"
                        />
                      </span>
                    )}
                    <span className="flex-1 truncate">{item.name}</span>
                    {item.badgeType === "text" && item.subtitleText && (
                      <span className={`mr-1.5 text-[11px] truncate max-w-[90px] ${subText}`}>
                        {item.subtitleText}
                      </span>
                    )}
                    {isSidebarBadgeVisible(item, nowMs) && (
                      <span className="mr-1.5 h-1.5 w-1.5 rounded-full bg-red-500 shrink-0" />
                    )}
                    <RightOutlined className={`text-[10px] ${subText}`} />
                  </div>
                ))}
              </div>
            ))}

            {config.gridSection.position === "bottom" && (
              <GridPreview
                items={activeGridItems}
                topMargin
                nowMs={nowMs}
              />
            )}
          </div>

          <div className="flex shrink-0 items-center px-2 pt-1.5 pb-2.5">
            {[
              { label: "扫一扫", icon: <ScanOutlined /> },
              { label: "反馈", icon: <MessageOutlined /> },
              { label: "设置", icon: <SettingOutlined /> },
            ].map((btn) => (
              <div
                key={btn.label}
                className="flex w-16 flex-col items-center justify-center py-1.5"
              >
                <span className="text-[17px] leading-none">{btn.icon}</span>
                <span className="mt-1 text-[11px] leading-tight">{btn.label}</span>
              </div>
            ))}
          </div>
        </div>

        <Typography.Paragraph type="secondary" className="!mt-3 !mb-0 text-xs">
          预览已启用的内置项、区块与宫格入口。客户端处于本地模式时显示默认内置项。
        </Typography.Paragraph>
      </div>
    </section>
  );
}
