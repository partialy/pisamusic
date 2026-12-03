export const STORAGE_SECTIONS = [
  { id: "provider", title: "存储供应商", saveLabel: "保存供应商", fields: [
    { key: "storage.largeFileProvider", label: "大文件存储", description: "安装包公开下载，云盘音频始终私有。" },
    { key: "storage.smallFileProvider", label: "小文件存储", description: "头像、图片、封面、歌词和反馈附件公开读取。" },
  ] },
  { id: "links", title: "签名链接有效期", saveLabel: "保存链接有效期", fields: [
    { key: "storage.releaseDownloadUrlTtlSeconds", label: "私有安装包下载链接", description: "历史私有安装包和 PC 更新资源的签名链接。" },
    { key: "storage.cloudMusicAssetUrlTtlSeconds", label: "云盘私有资源链接", description: "云盘音频和历史私有歌词的签名链接。" },
  ] },
  { id: "limits", title: "上传大小限制", saveLabel: "保存上传限制", fields: [
    { key: "storage.accountAvatarMaxBytes", label: "用户头像", description: "单张头像允许上传的最大体积。" },
    { key: "storage.cloudMusicAudioMaxBytes", label: "云盘音频", description: "单首歌曲音频允许上传的最大体积。" },
    { key: "storage.cloudMusicCoverMaxBytes", label: "云盘封面", description: "单张歌曲封面允许上传的最大体积。" },
  ] },
] as const;

export type StorageSection = typeof STORAGE_SECTIONS[number];
const STORAGE_SETTING_KEYS = new Set<string>(STORAGE_SECTIONS.flatMap(({ fields }) => fields.map(({ key }) => key)));
export const isStorageSetting = (key: string) => STORAGE_SETTING_KEYS.has(key);
