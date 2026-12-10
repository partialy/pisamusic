const PLAYBACK_DOWNLOAD_SETTINGS = new Set([
  "songPlayback.guestTotalLimit", "songPlayback.guestLimitMessage",
  "songPlayback.nonVipQualityCount", "songPlayback.lowestQualityRouteEnabled", "songPlayback.wyRealIp",
  "songPlayback.sourceFallbackPolicy",
  "songDownload.sourceFallbackPolicy", "songDownload.qualityMapping",
  "songDownload.guestDailyLimit", "songDownload.guestWeeklyLimit", "songDownload.guestMonthlyLimit", "songDownload.guestTotalLimit",
  "songDownload.standardDailyLimit", "songDownload.standardWeeklyLimit", "songDownload.standardMonthlyLimit", "songDownload.standardTotalLimit",
  "songDownload.dailyHardLimit", "songDownload.deviceQuotaLimits", "songDownload.registerGiftExtraCount", "songDownload.standardBatchLimit", "songDownload.vipBatchLimits",
]);

export function isPlaybackDownloadSetting(key: string) {
  return PLAYBACK_DOWNLOAD_SETTINGS.has(key);
}
