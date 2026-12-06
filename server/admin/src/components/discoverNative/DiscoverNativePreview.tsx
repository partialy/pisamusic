import { useEffect, useState } from "react";
import {
  CheckOutlined,
  DesktopOutlined,
  LeftOutlined,
  MobileOutlined,
  PlayCircleFilled,
  RightOutlined,
} from "@ant-design/icons";
import { Segmented, Tag } from "antd";
import {
  DISCOVER_SEMANTIC_TONE_OPTIONS,
  type DiscoverNativeLayout,
  type DiscoverNoticeTone,
  type DiscoverSemanticTone,
} from "../../types/discoverNative";
import type { SidebarBadgeRule } from "../../types/sidebarMenu";

type Props = {
  layout: DiscoverNativeLayout;
};

type PreviewPlatform = "mobile" | "desktop";
type PreviewCheckinState = "unsigned" | "signed" | "guest";

const UTC8_OFFSET_MS = 8 * 60 * 60 * 1000;

function isBadgeRuleActive(rule?: SidebarBadgeRule | null, nowMs = Date.now()): boolean {
  if (!rule || rule.mode === "off") return false;
  if (rule.mode === "always") return true;
  const d = new Date(nowMs + UTC8_OFFSET_MS);
  let minute = d.getUTCHours() * 60 + d.getUTCMinutes();
  if (rule.period === "hourly") {
    minute = d.getUTCMinutes();
  } else if (rule.period === "weekly") {
    const dayIdx = (d.getUTCDay() + 6) % 7;
    minute = dayIdx * 1440 + minute;
  } else if (rule.period === "monthly") {
    minute = (d.getUTCDate() - 1) * 1440 + minute;
  }
  const end = rule.endMinute > 0 ? rule.endMinute : Number.POSITIVE_INFINITY;
  return minute >= rule.startMinute && minute < end;
}

function toneStyle(tone: DiscoverSemanticTone) {
  return (
    DISCOVER_SEMANTIC_TONE_OPTIONS.find((o) => o.value === tone) ??
    DISCOVER_SEMANTIC_TONE_OPTIONS[0]!
  );
}

function noticeBadgeStyle(tone: DiscoverNoticeTone): { bg: string; color: string } {
  switch (tone) {
    case "amber":
      return { bg: "rgba(245,158,11,0.16)", color: "#b45309" };
    case "rose":
      return { bg: "rgba(244,63,94,0.16)", color: "#e11d48" };
    case "emerald":
      return { bg: "rgba(16,185,129,0.16)", color: "#047857" };
    case "violet":
      return { bg: "rgba(139,92,246,0.16)", color: "#6d28d9" };
    case "sky":
      return { bg: "rgba(14,165,233,0.16)", color: "#0369a1" };
    default:
      return { bg: "rgba(0,119,255,0.14)", color: "#0077ff" };
  }
}

export default function DiscoverNativePreview({ layout }: Props) {
  const [platform, setPlatform] = useState<PreviewPlatform>("mobile");
  const [checkinState, setCheckinState] = useState<PreviewCheckinState>("unsigned");
  const [bannerIndex, setBannerIndex] = useState(0);
  const [bannerHovered, setBannerHovered] = useState(false);
  const [openFaqIndex, setOpenFaqIndex] = useState(0);

  const bannerCount = layout.banner.items.length;

  useEffect(() => {
    if (bannerIndex >= bannerCount) setBannerIndex(0);
  }, [bannerCount, bannerIndex]);

  useEffect(() => {
    if (!layout.banner.autoPlay || bannerCount <= 1 || bannerHovered) return;
    const timer = window.setInterval(() => {
      setBannerIndex((prev) => (prev + 1) % bannerCount);
    }, Math.max(2000, layout.banner.intervalMs || 4000));
    return () => window.clearInterval(timer);
  }, [bannerCount, bannerHovered, layout.banner.autoPlay, layout.banner.intervalMs]);

  const activeModules = layout.modules.filter((m) => m.enabled);
  const isDesktop = platform === "desktop";

  const renderModule = (id: DiscoverNativeLayout["modules"][number]["id"]) => {
    switch (id) {
      case "checkin_quota": {
        if (checkinState === "guest") {
          return (
            <div
              key={id}
              className="flex items-center justify-between gap-2 rounded-2xl border p-3"
              style={{
                background: "linear-gradient(135deg, rgba(16,185,129,0.12), rgba(56,189,248,0.10))",
                borderColor: "rgba(16,185,129,0.24)",
              }}
            >
              <div className="min-w-0">
                <div className="text-xs font-bold">登录开启每日签到</div>
                <div className="text-[11px] opacity-75 truncate">签到领额外无损下载配额 · 云端同步歌单</div>
              </div>
              <span className="shrink-0 rounded-full bg-emerald-600 px-3 py-1 text-[11px] font-bold text-white">
                去登录
              </span>
            </div>
          );
        }
        if (checkinState === "signed") {
          return (
            <button
              key={id}
              type="button"
              onClick={() => setCheckinState("unsigned")}
              className="flex h-10 w-full items-center justify-between rounded-xl border px-3 text-left"
              style={{
                background: "linear-gradient(135deg, rgba(16,185,129,0.14), rgba(16,185,129,0.06))",
                borderColor: "rgba(16,185,129,0.26)",
              }}
            >
              <span className="flex items-center gap-2 text-xs font-bold">
                <span className="inline-flex h-4 w-4 items-center justify-center rounded-full bg-emerald-600 text-[10px] text-white">
                  <CheckOutlined />
                </span>
                已签到 5 天
              </span>
              <span className="text-[11px] font-semibold text-emerald-600">查看记录 ›</span>
            </button>
          );
        }
        return (
          <div
            key={id}
            className="flex items-center justify-between gap-2 rounded-2xl border p-3"
            style={{
              background: "linear-gradient(135deg, rgba(16,185,129,0.16), rgba(5,150,105,0.08))",
              borderColor: "rgba(16,185,129,0.26)",
            }}
          >
            <div className="min-w-0 flex-1 space-y-1">
              <div className="flex items-center gap-1.5">
                <span className="text-xs font-bold">每日签到领配额</span>
                <span className="rounded-full bg-emerald-500/15 px-1.5 py-0.5 text-[10px] font-bold text-emerald-700">
                  连签 4 天
                </span>
              </div>
              <div className="text-[11px] opacity-75">今日剩余下载额度 12 / 20 次</div>
              <div className="h-1.5 w-full overflow-hidden rounded-full bg-emerald-500/20">
                <div className="h-full w-3/5 rounded-full bg-emerald-500" />
              </div>
            </div>
            <button
              type="button"
              onClick={() => setCheckinState("signed")}
              className="shrink-0 rounded-full bg-emerald-600 px-3 py-1.5 text-[11px] font-bold text-white"
            >
              立即签到
            </button>
          </div>
        );
      }

      case "notice_strip": {
        if (!layout.notices.length) return null;
        return (
          <div key={id} className="space-y-1.5">
            {layout.notices.slice(0, 2).map((n) => {
              const badge = noticeBadgeStyle(n.tone);
              return (
                <div
                  key={n.id}
                  className="flex h-10 items-center gap-2 rounded-xl border border-[var(--pisa-page-line)] bg-[var(--pisa-surface-muted,rgba(148,163,184,0.10))] px-3"
                >
                  <span
                    className="shrink-0 rounded-full px-2 py-0.5 text-[10px] font-bold"
                    style={{ background: badge.bg, color: badge.color }}
                  >
                    {n.badge}
                  </span>
                  <span className="min-w-0 flex-1 truncate text-xs font-medium">{n.title}</span>
                  <RightOutlined className="text-[10px] opacity-40" />
                </div>
              );
            })}
          </div>
        );
      }

      case "admin_banner": {
        if (!bannerCount) return null;
        const item = layout.banner.items[bannerIndex] ?? layout.banner.items[0]!;
        const isImg = item.bgType === "image" && Boolean(item.bgImageUrl);
        const tone = toneStyle(item.bgGradient);
        return (
          <div
            key={id}
            className="space-y-2"
            onMouseEnter={() => setBannerHovered(true)}
            onMouseLeave={() => setBannerHovered(false)}
          >
            <div
              className="relative flex min-h-[116px] items-center justify-between gap-3 overflow-hidden rounded-2xl border p-4"
              style={
                isImg
                  ? {
                      backgroundImage: `linear-gradient(105deg, rgba(11,18,34,0.80) 0%, rgba(15,23,42,0.52) 60%, rgba(15,23,42,0.25) 100%), url(${item.bgImageUrl})`,
                      backgroundSize: "cover",
                      backgroundPosition: "center",
                      borderColor: "rgba(255,255,255,0.18)",
                      color: "#fff",
                    }
                  : {
                      background: tone.gradient,
                      borderColor: tone.stroke,
                      color: "#14171f",
                    }
              }
            >
              <div className="min-w-0 flex-1 space-y-1">
                {item.capsule && (
                  <span
                    className="inline-block rounded-full px-2 py-0.5 text-[10px] font-bold"
                    style={{
                      background: isImg ? "rgba(255,255,255,0.22)" : "rgba(0,0,0,0.08)",
                      color: isImg ? "#fff" : tone.accent,
                    }}
                  >
                    {item.capsule}
                  </span>
                )}
                <div className="truncate text-sm font-extrabold">{item.title}</div>
                {item.subtitle && (
                  <div className="line-clamp-2 text-[11px] opacity-85">{item.subtitle}</div>
                )}
              </div>
              {item.thumbUrl && (
                <img
                  src={item.thumbUrl}
                  alt=""
                  className="h-14 w-14 shrink-0 rounded-xl border border-white/40 object-cover shadow"
                />
              )}
              {isDesktop && bannerCount > 1 && (
                <div className="absolute right-2.5 bottom-2.5 flex items-center gap-1">
                  <button
                    type="button"
                    aria-label="上一张"
                    onClick={() => setBannerIndex((bannerIndex - 1 + bannerCount) % bannerCount)}
                    className="flex h-6 w-6 items-center justify-center rounded-full bg-black/25 text-[10px] text-white"
                  >
                    <LeftOutlined />
                  </button>
                  <button
                    type="button"
                    aria-label="下一张"
                    onClick={() => setBannerIndex((bannerIndex + 1) % bannerCount)}
                    className="flex h-6 w-6 items-center justify-center rounded-full bg-black/25 text-[10px] text-white"
                  >
                    <RightOutlined />
                  </button>
                </div>
              )}
            </div>
            {bannerCount > 1 && (
              <div className="flex justify-center gap-1.5">
                {layout.banner.items.map((b, i) => (
                  <button
                    key={b.id}
                    type="button"
                    aria-label={`轮播第 ${i + 1} 项`}
                    onClick={() => setBannerIndex(i)}
                    className={`h-1.5 rounded-full transition-all ${
                      i === bannerIndex ? "w-4 bg-blue-500" : "w-1.5 bg-slate-400/40"
                    }`}
                  />
                ))}
              </div>
            )}
          </div>
        );
      }

      case "listening_digest": {
        const violet = toneStyle("violet");
        return (
          <div
            key={id}
            className="rounded-2xl border p-3.5"
            style={{ background: violet.gradient, borderColor: violet.stroke, color: "#14171f" }}
          >
            <div className="flex items-start justify-between gap-2">
              <div>
                <div className="text-[10px] font-bold" style={{ color: violet.accent }}>
                  {checkinState === "guest" ? "听歌足迹 · 登录后记录" : "本周听歌足迹 · 双端实时汇总"}
                </div>
                <div className="mt-1 flex items-baseline gap-1">
                  <span className="text-xl font-black">{checkinState === "guest" ? "--" : "14.6"}</span>
                  <span className="text-[11px] opacity-70">小时 / 本周</span>
                </div>
              </div>
              <span className="rounded-full bg-violet-500/15 px-2.5 py-1 text-[10px] font-bold text-violet-700">
                {checkinState === "guest" ? "登录同步" : "详细报告 ›"}
              </span>
            </div>
            {checkinState !== "guest" && (
              <div className="mt-2.5 grid grid-cols-3 gap-2 border-t border-violet-500/15 pt-2 text-[11px]">
                <div>
                  <div className="font-bold">186 首</div>
                  <div className="opacity-65">累计播放</div>
                </div>
                <div>
                  <div className="truncate font-bold">出现又离开</div>
                  <div className="opacity-65">最常循环</div>
                </div>
                <div>
                  <div className="font-bold">梁博</div>
                  <div className="opacity-65">偏爱歌手</div>
                </div>
              </div>
            )}
          </div>
        );
      }

      case "listen_together": {
        const sky = toneStyle("sky");
        return (
          <div
            key={id}
            className="rounded-2xl border p-3.5"
            style={{ background: sky.gradient, borderColor: sky.stroke, color: "#14171f" }}
          >
            <div className="flex items-center justify-between gap-2">
              <div>
                <div className="flex items-center gap-1.5 text-xs font-extrabold">
                  <span>一起听</span>
                  <span className="rounded-full bg-sky-500/15 px-1.5 py-0.5 text-[10px] text-sky-700">
                    实时同步
                  </span>
                </div>
                <div className="text-[11px] opacity-75">与好友共享播放队列与毫秒级歌词进度</div>
              </div>
            </div>
            <div className="mt-2.5 grid grid-cols-3 gap-1.5 text-[11px] font-bold">
              <span className="rounded-lg bg-sky-600 py-1.5 text-center text-white">＋ 创建房间</span>
              <span className="rounded-lg bg-sky-500/15 py-1.5 text-center text-sky-800">输入房号</span>
              <span className="rounded-lg bg-sky-500/15 py-1.5 text-center text-sky-800">
                {isDesktop ? "粘贴邀请链接" : "扫码加入"}
              </span>
            </div>
          </div>
        );
      }

      case "service_grid":
        return (
          <div key={id} className="space-y-2">
            <div className="text-xs font-bold">服务与常用入口</div>
            <div className={`grid gap-2 ${isDesktop ? "grid-cols-4" : "grid-cols-2"}`}>
              {layout.serviceEntries.map((entry) => {
                const tone = toneStyle(entry.tone);
                const showDot = isBadgeRuleActive(entry.badgeRule);
                return (
                  <div
                    key={entry.id}
                    className="rounded-xl border p-2.5"
                    style={{ background: tone.gradient, borderColor: tone.stroke, color: "#14171f" }}
                  >
                    <div className="flex items-center gap-1 text-xs font-bold">
                      <span className="truncate">{entry.title}</span>
                      {showDot && <span className="h-1.5 w-1.5 shrink-0 rounded-full bg-rose-500" />}
                    </div>
                    <div className="mt-0.5 truncate text-[10px] opacity-70">{entry.subtitle}</div>
                  </div>
                );
              })}
            </div>
          </div>
        );

      case "hot_keywords":
        return (
          <div key={id} className="space-y-2">
            <div className="flex items-center justify-between">
              <span className="text-xs font-bold">大家正在搜</span>
              <span className="text-[11px] opacity-60">去搜索 ›</span>
            </div>
            <div className="flex flex-wrap gap-1.5">
              {["1. 梁博", "2. 周杰伦", "3. 告五人", "4. 深夜纯音乐", "5. 落日飞车"].map((kw, i) => (
                <span
                  key={kw}
                  className={`rounded-full border px-2.5 py-1 text-[11px] ${
                    i < 3
                      ? "border-rose-300/60 bg-rose-500/10 font-semibold text-rose-600"
                      : "border-[var(--pisa-page-line)] opacity-80"
                  }`}
                >
                  {kw}
                </span>
              ))}
            </div>
          </div>
        );

      case "new_songs":
        return (
          <div key={id} className="space-y-2">
            <div className="flex items-center justify-between">
              <span className="text-xs font-bold">跨源新歌速递</span>
              <span className="rounded-full bg-blue-500/15 px-2.5 py-0.5 text-[10px] font-bold text-blue-600">
                ▶ 播放全部
              </span>
            </div>
            <div className={`grid gap-2 ${isDesktop ? "grid-cols-2" : "grid-cols-1"}`}>
              {[
                { name: "白鸽与霓虹", artist: "落日飞车", src: "WY" },
                { name: "海风吹过旧站台", artist: "夏日入侵企画", src: "KG" },
              ].map((song) => (
                <div
                  key={song.name}
                  className="flex items-center justify-between rounded-xl border border-[var(--pisa-page-line)] px-2.5 py-2"
                >
                  <div className="min-w-0">
                    <div className="truncate text-xs font-semibold">{song.name}</div>
                    <div className="flex items-center gap-1 text-[10px] opacity-65">
                      <Tag style={{ marginInlineEnd: 0, fontSize: 9, lineHeight: "14px" }}>
                        {song.src}
                      </Tag>
                      <span>{song.artist}</span>
                    </div>
                  </div>
                  <PlayCircleFilled className="text-lg text-blue-500" />
                </div>
              ))}
            </div>
          </div>
        );

      case "faq_quick":
        if (!layout.faqs.length) return null;
        return (
          <div key={id} className="space-y-2">
            <div className="flex items-center justify-between">
              <span className="text-xs font-bold">常见问题</span>
              <span className="text-[11px] opacity-60">全部 ›</span>
            </div>
            <div className="space-y-1.5">
              {layout.faqs.map((f, idx) => {
                const open = openFaqIndex === idx;
                return (
                  <div
                    key={f.id}
                    className="overflow-hidden rounded-xl border border-[var(--pisa-page-line)]"
                  >
                    <button
                      type="button"
                      onClick={() => setOpenFaqIndex(open ? -1 : idx)}
                      className="flex w-full items-center justify-between gap-2 px-3 py-2 text-left text-xs font-semibold"
                    >
                      <span className="truncate">{f.question}</span>
                      <span className="text-[10px] opacity-50">{open ? "收起" : "展开"}</span>
                    </button>
                    {open && (
                      <div className="border-t border-[var(--pisa-page-line)] px-3 py-2 text-[11px] leading-relaxed opacity-75">
                        {f.answer}
                      </div>
                    )}
                  </div>
                );
              })}
            </div>
          </div>
        );
    }
  };

  return (
    <section className="pisa-panel">
      <div className="pisa-panel-head flex flex-wrap items-center justify-between gap-2">
        <h3 className="pisa-panel-title">双端实时预览</h3>
        <Segmented
          size="small"
          value={platform}
          onChange={(v) => setPlatform(v as PreviewPlatform)}
          options={[
            { label: "手机端 (PM)", value: "mobile", icon: <MobileOutlined /> },
            { label: "桌面端 (Yixi)", value: "desktop", icon: <DesktopOutlined /> },
          ]}
        />
      </div>
      <div className="pisa-panel-body space-y-3">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <span className="text-xs pisa-text-secondary">模拟签到态</span>
          <Segmented
            size="small"
            value={checkinState}
            onChange={(v) => setCheckinState(v as PreviewCheckinState)}
            options={[
              { label: "未签到", value: "unsigned" },
              { label: "已签到 40px", value: "signed" },
              { label: "游客", value: "guest" },
            ]}
          />
        </div>

        <div
          className={`mx-auto rounded-2xl border border-[var(--pisa-page-line)] p-3.5 space-y-3 ${
            isDesktop ? "w-full" : "max-w-[360px]"
          }`}
        >
          <div className="flex items-center justify-between pb-1">
            <span className="text-base font-extrabold">发现</span>
            <Tag color="blue" style={{ marginInlineEnd: 0 }}>
              {activeModules.length} 个模块启用
            </Tag>
          </div>

          {activeModules.length ? (
            activeModules.map((mod) => renderModule(mod.id))
          ) : (
            <div className="py-10 text-center text-xs pisa-text-secondary">
              请在左侧至少启用一个积木模块
            </div>
          )}
        </div>
      </div>
    </section>
  );
}
