const MEDIA_CACHE_PROTOCOL = "pisacache://";

export const MAX_CONSECUTIVE_PLAYBACK_FAILURES = 3;
const MAX_CONSECUTIVE_PLAY_URL_SKIPS = 3;

/** 取链失败连续跳过三次，第四次失败停止，成功取链后重新计数。 */
export class PlayUrlFailureCounter {
  private consecutiveFailures = 0;

  recordFailure(): boolean {
    this.consecutiveFailures = Math.min(this.consecutiveFailures + 1, MAX_CONSECUTIVE_PLAY_URL_SKIPS + 1);
    return this.consecutiveFailures <= MAX_CONSECUTIVE_PLAY_URL_SKIPS;
  }

  reset(): void {
    this.consecutiveFailures = 0;
  }
}

const KNOWN_AUDIO_EXTENSIONS = /\.(mp3|m4a|mp4|flac|aac|ogg|opus|wav|webm|wma|aiff)$/i;

/**
 * Howler 会先按 URL 扩展名判断是否支持播放。自定义缓存 URL 及无后缀在线流媒体需要显式给格式提示。
 */
export function getHowlerFormatHint(url: string): string[] | undefined {
  if (url.startsWith(MEDIA_CACHE_PROTOCOL)) {
    return ["mp3"];
  }
  try {
    const parsed = new URL(url);
    if (parsed.protocol !== "http:" && parsed.protocol !== "https:") {
      return undefined;
    }
    const pathname = parsed.pathname.toLowerCase();
    const host = parsed.hostname.toLowerCase();
    if (
      pathname.endsWith(".m4s")
      || host.endsWith(".bilivideo.com")
      || host.endsWith(".bilivideo.cn")
      || host.endsWith(".bilivideo.net")
    ) {
      return ["m4a", "mp4"];
    }
    if (!KNOWN_AUDIO_EXTENSIONS.test(pathname)) {
      return ["mp3", "m4a", "flac", "aac", "ogg", "wav"];
    }
  } catch {
    return undefined;
  }
  return undefined;
}

/** failureCount 包含当前这次失败。 */
export function shouldAutoSkipPlaybackFailure(
  failureCount: number,
  playlistLength: number,
): boolean {
  const maxAttempts = Math.min(
    MAX_CONSECUTIVE_PLAYBACK_FAILURES,
    Math.max(0, playlistLength),
  );
  return playlistLength > 1 && failureCount < maxAttempts;
}
