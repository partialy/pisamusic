/** Only QQ Music credentials from the user's explicit official-site login. */
export const QQ_WEB_LOGIN_URL = "https://y.qq.com/";
const hosts = new Set(["y.qq.com", "c.y.qq.com", "u.y.qq.com", "i.y.qq.com", "graph.qq.com", "open.weixin.qq.com", "accounts.qq.com", "ptlogin2.qq.com"]);
const musicCookieNames = new Set(["uin", "wxuin", "euin", "musicid", "userid", "qqmusic_key", "qm_keyst", "musickey", "music_key", "login_type", "loginType", "tmeLoginType", "psrf_qqopenid", "psrf_qqaccess_token", "psrf_qqrefresh_token", "psrf_qqunionid", "psrf_access_token_expiresAt", "psrf_musickey_createtime", "psrf_musickey_refresh"]);
export function isQqLoginNavigation(value: string): boolean {
  try {
    const url = new URL(value);
    return url.protocol === "https:" && !url.username && !url.password && !url.port &&
      (hosts.has(url.hostname) || url.hostname.endsWith(".ptlogin2.qq.com") || url.hostname.endsWith(".y.qq.com"));
  } catch { return false; }
}
type MusicCookie = { name: string; value: string };
export function pickQqMusicSession(cookies: readonly MusicCookie[]): { cookie: string; userId: string } | null {
  const picked = new Map<string, string>();
  for (const item of cookies) {
    if (!musicCookieNames.has(item.name) || !item.value || item.value.length > 8192 ||
      !/^[\x21\x23-\x2B\x2D-\x3A\x3C-\x5B\x5D-\x7E]+$/.test(item.value)) continue;
    if (!picked.has(item.name)) picked.set(item.name, item.value);
  }
  const userId = ["wxuin", "uin", "musicid", "userid"].map(k => picked.get(k) || "")
    .map(v => v.replace(/^o?0*/i, "")).find(v => /^\d{1,30}$/.test(v));
  const key = ["qm_keyst", "qqmusic_key", "musickey", "music_key"].some(k => Boolean(picked.get(k)));
  if (!userId || !key) return null;
  const cookie = [...picked].map(([k, v]) => k + "=" + v).join("; ");
  return cookie.length <= 16384 ? { cookie, userId } : null;
}
