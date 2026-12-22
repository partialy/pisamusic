import type { AppUpdatePayload, UpdateFormDraft, UpdateHistoryItem } from "../types/config";

export const DEFAULT_UPDATE_APP_NAME = "Pisa Music";

export function historyItemToDraft(item: UpdateHistoryItem): UpdateFormDraft {
  return {
    platform: item.platform ?? "android",
    version: item.version,
    updateTime: item.updateTime,
    forceUpdate: item.forceUpdate,
    downloadUrl: item.downloadUrl,
    officialUrl: item.officialUrl,
    updateContent: item.updateContent,
    appName: item.appName?.trim() || DEFAULT_UPDATE_APP_NAME,
    appIconUrl: item.appIconUrl?.trim() || "",
    previewImages: Array.isArray(item.previewImages) ? [...item.previewImages] : [],
    platformLabel: item.platform === "desktop" ? "PC 版" : "Android",
    fileSizeText: "",
    available: Boolean(item.downloadUrl),
    releaseFileId: item.releaseFileId ?? undefined,
  };
}

export function appUpdateToDraft(u: AppUpdatePayload): UpdateFormDraft {
  return {
    platform: u.platform ?? "android",
    version: u.latestVersion,
    updateTime: u.updateTime,
    forceUpdate: u.forceUpdate,
    downloadUrl: u.downloadUrl,
    officialUrl: u.officialUrl,
    updateContent: u.updateContent,
    appName: u.appName?.trim() || DEFAULT_UPDATE_APP_NAME,
    appIconUrl: u.appIconUrl?.trim() || "",
    previewImages: Array.isArray(u.previewImages) ? [...u.previewImages] : [],
    platformLabel: u.platformLabel ?? (u.platform === "desktop" ? "PC 版" : "Android"),
    fileSizeText: u.fileSizeText ?? "",
    available: u.available ?? Boolean(u.downloadUrl),
    releaseFileId: u.releaseFileId,
  };
}

export function draftToPayload(d: UpdateFormDraft): AppUpdatePayload {
  const appName = d.appName.trim();
  const appIconUrl = d.appIconUrl.trim();
  return {
    platform: d.platform,
    latestVersion: d.version.trim(),
    updateTime: d.updateTime.trim(),
    forceUpdate: d.forceUpdate,
    downloadUrl: d.downloadUrl.trim(),
    officialUrl: d.officialUrl.trim(),
    updateContent: d.updateContent.trim(),
    ...(appName ? { appName } : {}),
    ...(appIconUrl ? { appIconUrl } : {}),
    previewImages: d.previewImages.map((item) => item.trim()).filter(Boolean),
    platformLabel: d.platformLabel.trim(),
    fileSizeText: d.fileSizeText.trim(),
    available: d.available,
    releaseFileId: d.releaseFileId,
  };
}
