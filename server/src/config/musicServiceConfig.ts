export const MUSIC_SERVICE_SOURCES = ["kw", "qq", "soda", "migu"] as const;

export type MusicServiceConfig = {
  enabledSources: (typeof MUSIC_SERVICE_SOURCES)[number][];
};

export class MusicServiceConfigError extends Error {}

export function parseMusicServiceEnabledSources(value: unknown): MusicServiceConfig["enabledSources"] | undefined {
  if (!Array.isArray(value) || value.some((source) => !MUSIC_SERVICE_SOURCES.some((supported) => supported === source))) return undefined;
  return MUSIC_SERVICE_SOURCES.filter((source) => value.includes(source));
}

export function isMusicServiceBaseUrl(value: string): boolean {
  const authority = /^https:\/\/([^/]+)/i.exec(value)?.[1];
  if (!authority || authority.includes("@") || /[\s\\?#]/.test(value)) return false;
  try {
    return Boolean(new URL(value).hostname);
  } catch {
    return false;
  }
}

export function validateMusicServiceConfig(baseUrl: string | undefined, config: MusicServiceConfig): void {
  if (baseUrl && !isMusicServiceBaseUrl(baseUrl)) {
    throw new MusicServiceConfigError("music-service 地址必须使用有效的 HTTPS URL，且不能包含认证信息、查询串或片段");
  }
  if (config.enabledSources.length && !baseUrl) {
    throw new MusicServiceConfigError("启用 music-service 音源前，请先填写服务地址");
  }
}
