import type { AppUpdatePayload, UpdateFormDraft, UpdateHistoryItem } from "../types/config";
import { RELEASE_PLATFORM_LABELS, supportsMinimumReleaseVersion } from "./releaseFormHelpers";

export const DEFAULT_UPDATE_APP_NAME = "Pisa Music";

export function historyItemToDraft(item: UpdateHistoryItem): UpdateFormDraft {
  return {
    platform: item.platform ?? "android",
    version: item.version,
    updateTime: item.updateTime,
    forceUpdate: item.forceUpdate,
    ...(supportsMinimumReleaseVersion(item.platform)
      ? { minSupportedVersion: item.minSupportedVersion ?? (item.forceUpdate ? item.version : null) } : {}),
    downloadUrl: item.downloadUrl,
    officialUrl: item.officialUrl,
    updateContent: item.updateContent,
    appName: item.appName?.trim() || DEFAULT_UPDATE_APP_NAME,
    appIconUrl: item.appIconUrl?.trim() || "",
    previewImages: Array.isArray(item.previewImages) ? [...item.previewImages] : [],
    skipButtonText: item.skipButtonText?.trim() || "",
    skipButtonColor: item.skipButtonColor?.trim() || "",
    updateButtonText: item.updateButtonText?.trim() || "",
    updateButtonColor: item.updateButtonColor?.trim() || "",
    backupButtonText: item.backupButtonText?.trim() || "",
    backupButtonColor: item.backupButtonColor?.trim() || "",
    platformLabel: RELEASE_PLATFORM_LABELS[item.platform ?? "android"],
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
    ...(supportsMinimumReleaseVersion(u.platform ?? "android")
      ? { minSupportedVersion: u.minSupportedVersion ?? (u.forceUpdate ? u.latestVersion : null) } : {}),
    downloadUrl: u.downloadUrl,
    officialUrl: u.officialUrl,
    updateContent: u.updateContent,
    appName: u.appName?.trim() || DEFAULT_UPDATE_APP_NAME,
    appIconUrl: u.appIconUrl?.trim() || "",
    previewImages: Array.isArray(u.previewImages) ? [...u.previewImages] : [],
    skipButtonText: u.skipButtonText?.trim() || "",
    skipButtonColor: u.skipButtonColor?.trim() || "",
    updateButtonText: u.updateButtonText?.trim() || "",
    updateButtonColor: u.updateButtonColor?.trim() || "",
    backupButtonText: u.backupButtonText?.trim() || "",
    backupButtonColor: u.backupButtonColor?.trim() || "",
    platformLabel: u.platformLabel ?? RELEASE_PLATFORM_LABELS[u.platform ?? "android"],
    fileSizeText: u.fileSizeText ?? "",
    available: u.available ?? Boolean(u.downloadUrl),
    releaseFileId: u.releaseFileId,
  };
}

export function draftToPayload(d: UpdateFormDraft): AppUpdatePayload {
  const supportsMinimum = supportsMinimumReleaseVersion(d.platform);
  const appName = d.appName.trim();
  const appIconUrl = d.appIconUrl.trim();
  const skipButtonText = d.skipButtonText.trim();
  const skipButtonColor = d.skipButtonColor.trim();
  const updateButtonText = d.updateButtonText.trim();
  const updateButtonColor = d.updateButtonColor.trim();
  const backupButtonText = d.backupButtonText.trim();
  const backupButtonColor = d.backupButtonColor.trim();
  return {
    platform: d.platform,
    latestVersion: d.version.trim(),
    updateTime: d.updateTime.trim(),
    forceUpdate: supportsMinimum ? false : d.forceUpdate,
    ...(supportsMinimum && d.minSupportedVersion !== undefined
      ? { minSupportedVersion: d.minSupportedVersion?.trim() ?? null } : {}),
    downloadUrl: d.downloadUrl.trim(),
    officialUrl: d.officialUrl.trim(),
    updateContent: d.updateContent.trim(),
    ...(appName ? { appName } : {}),
    ...(appIconUrl ? { appIconUrl } : {}),
    previewImages: d.previewImages.map((item) => item.trim()).filter(Boolean),
    ...(skipButtonText ? { skipButtonText } : {}),
    ...(skipButtonColor ? { skipButtonColor } : {}),
    ...(updateButtonText ? { updateButtonText } : {}),
    ...(updateButtonColor ? { updateButtonColor } : {}),
    ...(backupButtonText ? { backupButtonText } : {}),
    ...(backupButtonColor ? { backupButtonColor } : {}),
    platformLabel: d.platformLabel.trim(),
    fileSizeText: d.fileSizeText.trim(),
    available: d.available,
    releaseFileId: d.releaseFileId,
  };
}
