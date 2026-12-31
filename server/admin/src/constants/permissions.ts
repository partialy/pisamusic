import type {
  PermissionFeatureKey,
  PermissionPageKey,
  UserPermissionTargetKey,
  VipAccessPolicy,
} from "../types/permissions";

export type PermissionOptionMeta<K extends string = string> = {
  key: K;
  label: string;
  hint?: string;
};

export const PAGE_PERMISSION_ITEMS: readonly PermissionOptionMeta<PermissionPageKey>[] = [
  { key: "cloud_music", label: "云盘页面", hint: "隐藏云盘模块，已收藏曲目仍可播放" },
  { key: "song_recognition", label: "听歌识曲" },
  { key: "firefly", label: "萤火计划", hint: "含侧栏与发现页入口" },
  { key: "kl_auto", label: "KLAUTO", hint: "需登录；无权时清理本地账号与自动任务" },
  { key: "contact_author", label: "联系作者" },
  { key: "custom_source", label: "自定义音源", hint: "无权时同步暂停已导入脚本" },
  { key: "listen_together", label: "一起听", hint: "隐藏按钮与卡片，扫码无权时提示" },
];

export const FEATURE_PERMISSION_ITEMS: readonly PermissionOptionMeta<PermissionFeatureKey>[] = [
  { key: "checkin", label: "签到" },
  { key: "redemption", label: "兑换码" },
  { key: "feedback", label: "意见反馈" },
  { key: "qa_interaction", label: "问答互动", hint: "提问与评论，不影响查看文档" },
  { key: "music_share", label: "音乐分享" },
  { key: "cloud_sync", label: "数据云同步" },
];

export const VIP_PRIVILEGE_ITEMS: readonly PermissionOptionMeta<
  keyof Omit<VipAccessPolicy, "schemaVersion" | "revision">
>[] = [
  { key: "allowUnrestrictedPlaybackQuality", label: "允许自由选择播放音质", hint: "不受最低档播放路由限制" },
  { key: "allowBypassPlaybackFallback", label: "允许跳过播放自动换源" },
  { key: "allowBypassDownloadFallback", label: "允许跳过下载自动换源" },
  { key: "allowBypassDailyHardLimit", label: "允许突破单日下载硬上限", hint: "仍计入账号与设备累计" },
  { key: "allowBypassDeviceQuota", label: "允许突破设备周期配额", hint: "仍计入设备共享累计" },
  { key: "allowOverrideUserPlaybackDownloadDeny", label: "允许豁免播放 / 下载禁用", hint: "不绕过封禁与页面限制" },
];

export const ALL_USER_TARGET_OPTIONS: readonly { value: UserPermissionTargetKey; label: string }[] = [
  { value: "play", label: "允许播放" },
  { value: "download", label: "允许下载" },
  ...PAGE_PERMISSION_ITEMS.map((item) => ({ value: item.key, label: item.label })),
  ...FEATURE_PERMISSION_ITEMS.map((item) => ({ value: item.key, label: item.label })),
];

export const USER_TARGET_LABEL_MAP = new Map<string, string>(
  ALL_USER_TARGET_OPTIONS.map((item) => [item.value, item.label]),
);
