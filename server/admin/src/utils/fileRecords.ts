import type { FileRecordInfo } from "../types/config";

export function formatFileSize(size: number): string {
  if (!Number.isFinite(size) || size <= 0) return "-";
  if (size < 1024) return `${size} B`;
  const mb = size / 1024 / 1024;
  return mb >= 1 ? `${mb.toFixed(mb >= 10 ? 1 : 2)} MB` : `${(size / 1024).toFixed(1)} KB`;
}

export function isImageCompressionBackup(file: FileRecordInfo): boolean {
  return typeof file.ownerSnapshot?.compressionReplacedBy === "string" &&
    Number.isSafeInteger(file.ownerSnapshot.compressionReplacedAt);
}

export function canCompressFile(file: FileRecordInfo): boolean {
  const mime = file.mimeType.toLowerCase();
  const isLegacyImage = (!mime || mime === "application/octet-stream") &&
    /\.(?:avif|bmp|cur|gif|heic|heif|ico|jpe?g|jxl|jp2|png|svg|tiff?|webp)$/i.test(file.fileName);
  return file.status === "uploaded" && !isImageCompressionBackup(file) && (mime.startsWith("image/") || isLegacyImage);
}

export function fileProviderName(provider: FileRecordInfo["provider"]): string {
  return provider === "qiniu" ? "七牛" : "Cloudflare R2";
}

export function fileUsageText(file: FileRecordInfo): string {
  if (file.usageType === "im-attachment") {
    const isImage = file.assetType === "im-image" || file.ownerSnapshot?.kind === "image";
    const kindLabel = isImage ? "聊天图片" : "聊天文件";
    const uid = String(file.ownerUserId || file.fileOwner?.id || "").trim();
    return uid ? `${kindLabel}-${uid.slice(0, 6)}` : kindLabel;
  }
  if (file.usageType === "account-avatar") return "用户头像";
  if (file.usageType === "feedback-image") return "用户反馈图片";
  if (file.usageType === "playlist-cover") return "歌单封面";
  if (file.usageType === "app-share-icon") return "App分享图标";
  if (file.usageType === "sidebar-menu-icon") return "侧栏菜单图标";
  if (file.usageType === "discover-image") return "发现页图片";
  if (file.usageType === "desktop-update") return "PC 自动更新文件";
  if (file.usageType === "cloud-music") return "网盘音乐";
  if (file.usageType === "announcement-image") return "公告图片";
  if (file.usageType === "player-theme") return "播放器主题";
  if (file.usageType === "lyric-font") return "歌词字体";
  if (file.usageType === "faq-image") return "常见问题图片";
  if (file.usageType === "feedback-reply-image") return "反馈回复图片";
  if (file.usageType === "update-icon") return "更新弹窗图标";
  if (file.usageType === "update-preview") return "更新功能截图";
  return "发布安装包";
}

export function fileAssetTypeText(file: FileRecordInfo): string {
  if (file.assetType === "icon") return "应用图标";
  if (file.assetType === "preview") return "功能截图";
  if (file.assetType === "im-image") return "聊天图片";
  if (file.assetType === "im-file") return "聊天文件";
  if (file.assetType === "theme-package") return "主题包";
  if (file.assetType === "theme-thumbnail") return "主题缩略图";
  if (file.assetType === "lyric-font-regular") return "歌词字体(常规)";
  if (file.assetType === "lyric-font-bold") return "歌词字体(粗体)";
  if (file.assetType === "image") return "图片";
  if (file.assetType === "installer") return "安装包";
  if (file.assetType === "latest-yml") return "latest.yml";
  if (file.assetType === "blockmap") return "blockmap";
  if (file.assetType === "audio") return "音频";
  if (file.assetType === "cover-uploaded") return "手动封面";
  if (file.assetType === "cover-extracted") return "内嵌封面";
  if (file.assetType === "lyrics") return "歌词";
  if (file.assetType === "banner-bg") return "轮播背景图";
  if (file.assetType === "banner-thumb") return "轮播小图";
  return file.assetType || "-";
}
