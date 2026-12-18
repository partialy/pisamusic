import { buildAction, parseAction, parseBinding, type ActionBinding } from "../shared/pmAction/protocol";
import { readAnnouncements, type Announcement } from "../db/announcements/announcementStore";
import { readAppConfig, saveAppConfigSections } from "../db/configStore";
import { listDynamicConfigs, saveDynamicConfig, type DynamicConfigItem } from "../db/dynamicConfigStore";
import { normalizeAnnouncementDraft } from "./announcementDraft";
import { saveManagedAnnouncement } from "./announcementService";
import {
  BusinessPagesValidationError,
  normalizeBusinessDomainOrigin,
  saveBusinessDomain,
} from "./businessPagesService";
import { readAdminSidebarMenu, saveManagedSidebarMenu } from "./sidebarMenuService";
import {
  hasStoredDiscoverNativeLayout,
  readAdminDiscoverNativeLayout,
  saveManagedDiscoverNativeLayout,
} from "./discoverNativeService";

export type BusinessDomainReplaceTarget = "sidebar" | "announcements" | "dynamic_configs" | "discover";

export type BusinessDomainReplaceDiffItem = {
  module: BusinessDomainReplaceTarget;
  location: string;
  itemId: string;
  title: string;
  beforeUrl: string;
  afterUrl: string;
  blockedReason?: string;
};

export type BusinessDomainReplaceRequest = {
  oldDomain: string;
  newDomain: string;
  targets?: BusinessDomainReplaceTarget[];
  h5PathOnly?: boolean;
  alsoSaveDomain?: boolean;
};

export type BusinessDomainReplaceResult = {
  dryRun: boolean;
  oldDomain: string;
  newDomain: string;
  h5PathOnly: boolean;
  targets: BusinessDomainReplaceTarget[];
  totalMatched: number;
  blockedCount: number;
  updatedCounts: Record<BusinessDomainReplaceTarget, number>;
  savedDomain?: string;
  items: BusinessDomainReplaceDiffItem[];
};

const ALL_TARGETS: readonly BusinessDomainReplaceTarget[] = [
  "sidebar",
  "announcements",
  "dynamic_configs",
  "discover",
];

function normalizeTargets(raw: unknown): BusinessDomainReplaceTarget[] {
  if (!Array.isArray(raw) || raw.length === 0) {
    return [...ALL_TARGETS];
  }
  const picked: BusinessDomainReplaceTarget[] = [];
  for (const item of raw) {
    if (typeof item === "string" && ALL_TARGETS.includes(item as BusinessDomainReplaceTarget)) {
      if (!picked.includes(item as BusinessDomainReplaceTarget)) {
        picked.push(item as BusinessDomainReplaceTarget);
      }
    }
  }
  if (picked.length === 0) {
    throw new BusinessPagesValidationError("请至少选择一个替换范围");
  }
  return picked;
}

function replaceUrlOrigin(
  rawUrl: string,
  oldOrigin: string,
  newOrigin: string,
  h5PathOnly: boolean,
): { changed: boolean; nextUrl: string } {
  const trimmed = rawUrl.trim();
  if (!trimmed || trimmed === "USE_LOCAL_FILE") {
    return { changed: false, nextUrl: rawUrl };
  }
  let parsed: URL;
  try {
    parsed = new URL(trimmed);
  } catch {
    return { changed: false, nextUrl: rawUrl };
  }
  if (parsed.protocol !== "http:" && parsed.protocol !== "https:") {
    return { changed: false, nextUrl: rawUrl };
  }
  if (parsed.origin.toLowerCase() !== oldOrigin.toLowerCase()) {
    return { changed: false, nextUrl: rawUrl };
  }
  if (h5PathOnly && parsed.pathname !== "/h5" && !parsed.pathname.startsWith("/h5/")) {
    return { changed: false, nextUrl: rawUrl };
  }
  return {
    changed: true,
    nextUrl: `${newOrigin}${parsed.pathname}${parsed.search}${parsed.hash}`,
  };
}

export async function runBusinessDomainReplace(
  rawBody: unknown,
  dryRun: boolean,
): Promise<BusinessDomainReplaceResult> {
  const body = (rawBody && typeof rawBody === "object" && !Array.isArray(rawBody) ? rawBody : {}) as Record<
    string,
    unknown
  >;
  const oldOrigin = normalizeBusinessDomainOrigin(body.oldDomain, false);
  const newOrigin = normalizeBusinessDomainOrigin(body.newDomain, false);
  if (oldOrigin.toLowerCase() === newOrigin.toLowerCase()) {
    throw new BusinessPagesValidationError("新旧业务域名相同，无需替换");
  }
  const targets = normalizeTargets(body.targets);
  const h5PathOnly = body.h5PathOnly !== false;
  const alsoSaveDomain = body.alsoSaveDomain !== false;

  const items: BusinessDomainReplaceDiffItem[] = [];
  const updatedCounts: Record<BusinessDomainReplaceTarget, number> = {
    sidebar: 0,
    announcements: 0,
    dynamic_configs: 0,
    discover: 0,
  };

  // 1. 准备侧栏与九宫格变更
  let nextSidebarPayload: Parameters<typeof saveManagedSidebarMenu>[0] | null = null;
  if (targets.includes("sidebar")) {
    const sidebarCfg = await readAdminSidebarMenu();
    let sidebarTouched = false;

    const mapItems = (sectionLabel: string, list: typeof sidebarCfg.gridSection.items) =>
      list.map((item) => {
        const replaceActionUrl = (uri: string, branch: string): string => {
          const action = parseAction(uri);
          if (action.operation !== "open_url") return uri;
          const replaced = replaceUrlOrigin(action.params.url, oldOrigin, newOrigin, h5PathOnly);
          if (!replaced.changed) return uri;
          sidebarTouched = true;
          updatedCounts.sidebar += 1;
          items.push({
            module: "sidebar", location: sectionLabel + " / " + branch,
            itemId: item.id, title: item.name || item.id,
            beforeUrl: action.params.url, afterUrl: replaced.nextUrl,
          });
          return buildAction("open_url", { ...action.params, url: replaced.nextUrl });
        };
        const binding: ActionBinding = parseBinding(item.action);
        const action = parseBinding({
          default: replaceActionUrl(binding.default, "default"),
          overrides: Object.fromEntries(Object.entries(binding.overrides ?? {}).map(([platform, uri]) => [platform, replaceActionUrl(uri, platform)])),
        });
        return { ...item, action };
      });

    const nextListSections = sidebarCfg.listSections.map((sec) => ({
      ...sec,
      items: mapItems(`侧栏分组 · ${sec.title || sec.id}`, sec.items),
    }));
    const nextGridItems = mapItems("九宫格快捷入口", sidebarCfg.gridSection.items);
    if (sidebarTouched) {
      nextSidebarPayload = {
        builtinItems: sidebarCfg.builtinItems,
        listSections: nextListSections,
        gridSection: {
          ...sidebarCfg.gridSection,
          items: nextGridItems,
        },
      };
    }
  }

  // 2. 准备公告变更并预先通过校验（公告强校验 https://）
  const pendingAnnouncements: Array<{ normalized: Announcement; expectedVersion: number }> = [];
  if (targets.includes("announcements")) {
    const allAnnouncements = await readAnnouncements();
    for (const ann of allAnnouncements) {
      let annChanged = false;
      const annTitle = ann.publisher ? `${ann.publisher}（${ann.id}）` : ann.id;
      const annItemsStart = items.length;

      const replaceBindingUrls = (binding: ActionBinding | null, location: string, title: string): ActionBinding | null => {
        if (!binding) return null;
        const replace = (uri: string, branch: string) => {
          const action = parseAction(uri);
          if (action.operation !== "open_url") return uri;
          const res = replaceUrlOrigin(action.params.url, oldOrigin, newOrigin, h5PathOnly);
          if (!res.changed) return uri;
          annChanged = true;
          items.push({module:"announcements", location:location+" / "+branch, itemId:ann.id, title, beforeUrl:action.params.url, afterUrl:res.nextUrl});
          return buildAction("open_url",{...action.params,url:res.nextUrl});
        };
        return parseBinding({default:replace(binding.default,"default"),overrides:Object.fromEntries(Object.entries(binding.overrides??{}).map(([platform,uri])=>[platform,replace(uri,platform)]))});
      };
      const nextGotoAction = replaceBindingUrls(ann.gotoAction,"公告前往动作",annTitle);
      const replaceExternalUrl = (url: string, location: string): string => {
        const res = replaceUrlOrigin(url, oldOrigin, newOrigin, h5PathOnly);
        if (!res.changed) return url;
        annChanged = true;
        items.push({ module: "announcements", location, itemId: ann.id, title: annTitle, beforeUrl: url, afterUrl: res.nextUrl });
        return res.nextUrl;
      };
      const mapInlines = (inlines: import("./pmDocService").PmDocInline[], location: string) =>
        inlines.map((inline) => {
          if (inline.type !== "link") return inline;
          if (inline.target.kind === "action") {
            const nextBinding = replaceBindingUrls(inline.target.binding, location, annTitle) ?? inline.target.binding;
            return { ...inline, target: { kind: "action" as const, binding: nextBinding } };
          }
          return { ...inline, target: { kind: "external" as const, url: replaceExternalUrl(inline.target.url, location) } };
        });
      const nextBlocks = ann.content.blocks.map((block, idx) => {
        const loc = `公告正文第 ${idx + 1} 块`;
        if (block.type === "paragraph") {
          return { ...block, inlines: mapInlines(block.inlines, loc) };
        }
        if (block.type === "list") {
          return { ...block, items: block.items.map((item) => mapInlines(item, loc)) };
        }
        if (block.type === "callout" && block.action) {
          const nextBinding = replaceBindingUrls(block.action.binding, loc, annTitle) ?? block.action.binding;
          return { ...block, action: { ...block.action, binding: nextBinding } };
        }
        if (block.type === "action_bar") {
          return {
            ...block,
            actions: block.actions.map((a) => ({
              ...a,
              binding: replaceBindingUrls(a.binding, loc, annTitle) ?? a.binding,
            })),
          };
        }
        return block;
      });

      if (!annChanged) continue;
      updatedCounts.announcements += 1;

      const candidate = {
        ...ann,
        gotoAction: nextGotoAction,
        content: {
          ...ann.content,
          blocks: nextBlocks,
        },
      };
      const normalized = await normalizeAnnouncementDraft(candidate, ann);
      if (!normalized.ok) {
        for (let i = annItemsStart; i < items.length; i += 1) {
          items[i]!.blockedReason = normalized.msg;
        }
      } else {
        pendingAnnouncements.push({
          normalized: normalized.value,
          expectedVersion: ann.announcementVersion,
        });
      }
    }
  }

  // 3. 准备动态配置变更
  const pendingDynamicConfigs: DynamicConfigItem[] = [];
  if (targets.includes("dynamic_configs")) {
    const allDynamic = await listDynamicConfigs();
    for (const item of allDynamic) {
      if (item.type !== "url") continue;
      const res = replaceUrlOrigin(item.content, oldOrigin, newOrigin, h5PathOnly);
      if (!res.changed) continue;
      updatedCounts.dynamic_configs += 1;
      items.push({
        module: "dynamic_configs",
        location: "动态配置（url）",
        itemId: item.id,
        title: item.id,
        beforeUrl: item.content,
        afterUrl: res.nextUrl,
      });
      pendingDynamicConfigs.push({
        ...item,
        content: res.nextUrl,
      });
    }
  }

  // 4. 准备发现页配置变更（含旧 WebView URL 与已持久化的原生布局动作）
  let nextDiscoverUrl: string | null = null;
  let nextDiscoverNativePayload: Awaited<ReturnType<typeof readAdminDiscoverNativeLayout>> | null = null;
  if (targets.includes("discover")) {
    const appCfg = await readAppConfig();
    const res = replaceUrlOrigin(appCfg.discover.url, oldOrigin, newOrigin, h5PathOnly);
    if (res.changed) {
      updatedCounts.discover += 1;
      nextDiscoverUrl = res.nextUrl;
      items.push({
        module: "discover",
        location: "系统配置 · 发现页",
        itemId: "discover.url",
        title: "发现页链接",
        beforeUrl: appCfg.discover.url,
        afterUrl: res.nextUrl,
      });
    }

    if (await hasStoredDiscoverNativeLayout()) {
      const discoverCfg = await readAdminDiscoverNativeLayout();
      let nativeTouched = false;
      const replaceDiscoverBinding = (
        binding: ActionBinding,
        location: string,
        itemId: string,
        title: string,
      ): ActionBinding => {
        const replaceUri = (uri: string, branch: string): string => {
          const action = parseAction(uri);
          if (action.operation !== "open_url") return uri;
          const replaced = replaceUrlOrigin(action.params.url, oldOrigin, newOrigin, h5PathOnly);
          if (!replaced.changed) return uri;
          nativeTouched = true;
          updatedCounts.discover += 1;
          items.push({
            module: "discover",
            location: `${location} / ${branch}`,
            itemId,
            title,
            beforeUrl: action.params.url,
            afterUrl: replaced.nextUrl,
          });
          return buildAction("open_url", { ...action.params, url: replaced.nextUrl });
        };
        const parsed = parseBinding(binding);
        return parseBinding({
          default: replaceUri(parsed.default, "default"),
          overrides: Object.fromEntries(
            Object.entries(parsed.overrides ?? {}).map(([platform, uri]) => [
              platform,
              replaceUri(uri, platform),
            ]),
          ),
        });
      };

      const notices = discoverCfg.notices.map((n) => ({
        ...n,
        action: replaceDiscoverBinding(n.action, "原生发现页 · 公告", n.id, n.title || n.id),
      }));
      const bannerItems = discoverCfg.banner.items.map((b) => ({
        ...b,
        action: replaceDiscoverBinding(b.action, "原生发现页 · 运营轮播", b.id, b.title || b.id),
      }));
      const serviceEntries = discoverCfg.serviceEntries.map((s) => ({
        ...s,
        action: replaceDiscoverBinding(s.action, "原生发现页 · 服务入口", s.id, s.title || s.id),
      }));
      const faqMoreAction = discoverCfg.faqMoreAction
        ? replaceDiscoverBinding(discoverCfg.faqMoreAction, "原生发现页 · 常见问题全部", "faqMoreAction", "常见问题全部")
        : null;

      if (nativeTouched) {
        nextDiscoverNativePayload = {
          ...discoverCfg,
          notices,
          banner: { ...discoverCfg.banner, items: bannerItems },
          serviceEntries,
          faqMoreAction,
        };
      }
    }
  }

  const blockedCount = items.filter((item) => Boolean(item.blockedReason)).length;

  if (!dryRun) {
    if (blockedCount > 0) {
      const firstBlocked = items.find((item) => item.blockedReason);
      throw new BusinessPagesValidationError(firstBlocked?.blockedReason || "存在不满足校验规则的目标链接，已取消批量替换");
    }

    if (nextSidebarPayload) {
      await saveManagedSidebarMenu(nextSidebarPayload);
    }
    for (const entry of pendingAnnouncements) {
      await saveManagedAnnouncement(entry.normalized, entry.expectedVersion);
    }
    for (const cfg of pendingDynamicConfigs) {
      await saveDynamicConfig({ id: cfg.id, type: cfg.type, content: cfg.content });
    }
    if (nextDiscoverUrl !== null) {
      await saveAppConfigSections({
        discover: {
          url: nextDiscoverUrl,
          updatedAt: Date.now(),
        },
      });
    }
    if (nextDiscoverNativePayload) {
      await saveManagedDiscoverNativeLayout(nextDiscoverNativePayload);
    }
    if (alsoSaveDomain) {
      await saveBusinessDomain(newOrigin);
    }
  }

  return {
    dryRun,
    oldDomain: oldOrigin,
    newDomain: newOrigin,
    h5PathOnly,
    targets,
    totalMatched: items.length,
    blockedCount,
    updatedCounts,
    ...(!dryRun && alsoSaveDomain ? { savedDomain: newOrigin } : {}),
    items,
  };
}
