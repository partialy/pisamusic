import { useEffect, useState } from "react";
import {
  CrownFilled,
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
      case "firefly_top3": {
        const podium = [
          { rank: 2, name: "星***火", lv: "Lv.8", score: "2,480", h: "h-16", bg: "linear-gradient(180deg,rgba(148,163,184,0.22),transparent)" },
          { rank: 1, name: "雾***声", lv: "Lv.9", score: "3,920", h: "h-20", bg: "linear-gradient(180deg,rgba(251,191,36,0.28),transparent)" },
          { rank: 3, name: "夏***风", lv: "Lv.7", score: "1,860", h: "h-14", bg: "linear-gradient(180deg,rgba(217,119,6,0.20),transparent)" },
        ];
        return (
          <div
            key={id}
            className="rounded-2xl border p-3"
            style={{
              background: "linear-gradient(135deg, #fffbf0 0%, #fff2d6 55%, #ffe8ba 100%)",
              borderColor: "rgba(245,158,11,0.24)",
              color: "#14171f",
            }}
          >
            <div className="mb-2 flex items-center justify-between">
              <div className="flex items-center gap-1.5">
                <span className="text-xs font-extrabold">萤火计划</span>
                <span className="rounded-full bg-amber-500/15 px-1.5 py-0.5 text-[10px] font-bold text-amber-800">
                  贡献榜 TOP 3
                </span>
              </div>
              <span className="text-[11px] font-bold text-amber-800">完整榜单 ›</span>
            </div>
            <div className="grid grid-cols-3 items-end gap-1.5 text-center">
              {podium.map((p) => (
                <div key={p.rank} className="flex flex-col items-center">
                  {p.rank === 1 && <CrownFilled className="mb-0.5 text-xs text-amber-500" />}
                  <div
                    className={`flex w-full flex-col items-center justify-center rounded-t-xl px-1 py-1.5 ${p.h}`}
                    style={{ background: p.bg }}
                  >
                    <div className="truncate text-[11px] font-extrabold">{p.name}</div>
                    <div className="text-[9px] font-bold text-amber-800">{p.lv}</div>
                    <div className="text-xs font-black text-amber-900">{p.score}</div>
                  </div>
                </div>
              ))}
            </div>
            <div className="mt-2 flex items-center justify-between border-t border-amber-500/20 pt-2 text-[10.5px]">
              <span className="opacity-80">游客可见脱敏榜 · 点击进萤火计划</span>
              <span className="rounded-full bg-amber-500 px-2.5 py-0.5 font-bold text-white">参与贡献</span>
            </div>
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
                  本周听歌足迹 · 双端实时汇总
                </div>
                <div className="mt-1 flex items-baseline gap-1">
                  <span className="text-xl font-black">14.6</span>
                  <span className="text-[11px] opacity-70">小时 / 本周</span>
                </div>
              </div>
              <span className="rounded-full bg-violet-500/15 px-2.5 py-1 text-[10px] font-bold text-violet-700">
                详细报告 ›
              </span>
            </div>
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
            { label: "Pisa Music手机端", value: "mobile", icon: <MobileOutlined /> },
            { label: "Pisa Music桌面端", value: "desktop", icon: <DesktopOutlined /> },
          ]}
        />
      </div>
      <div className="pisa-panel-body space-y-3">
        <div
          className={`mx-auto rounded-2xl border border-[var(--pisa-page-line)] p-3.5 space-y-3 ${
            isDesktop ? "w-full" : "max-w-[360px]"
          }`}
        >
          <div className="flex items-center justify-between pb-1">
            <div className="flex items-baseline gap-3">
              <span className="text-base font-extrabold">发现</span>
              {!isDesktop && <span className="text-xs font-semibold opacity-55">签到</span>}
            </div>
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
