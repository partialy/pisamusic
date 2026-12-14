import {
  QIMEI_APP_KEY,
  QIMEI_EXTRA,
  QIMEI_SECRET,
  QIMEI_SIGN_KEY,
  aesCbcBase64,
  calcDeviceToken,
  decryptQrcHex,
  getSearchId,
  md5Hex,
  randomHex,
  rsaEncryptQimei,
  zzcSign,
} from "./qqCrypto";
import { mapQqSearchTrack, type CanonicalMusicServiceTrack } from "../../qqSearchAdapter";
import { normalizeQqLyricXml } from "../../qqLyricXml";
import { parseQQStructured, parseQQLegacy } from "../../../../src/utils/common/QQLyricParser";
import {
  getOrCreateQqIdentity,
  getValidQqQimei,
  getValidQqSession,
  saveQqQimei,
  saveQqSession,
  type QqAndroidSession,
  type QqDeviceIdentity,
  type QqQimei,
} from "./qqSession";

const UNSIGNED_CGI = "https://u.y.qq.com/cgi-bin/musicu.fcg";
const SIGNED_CGI = "https://u.y.qq.com/cgi-bin/musics.fcg";
const QIMEI_URL = "https://api.tencentmusic.com/tme/trpc/proxy";
const ANDROID_UA = "QQMusic 20090008(android 15)";
const WEB_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";

export type QqPlatform = "web" | "android";

let qimeiInFlight: Promise<QqQimei> | null = null;
let sessionInFlight: Promise<QqAndroidSession> | null = null;

function qqApiError(message: string, status?: number) {
  return Object.assign(new Error(message), { status });
}

function mapQqCodeError(message: string, code: number): Error {
  const status = code === 2001 ? 429 : (code === 1000 || code === 104400 || code === 104401) ? 401 : code === 2000 ? 403 : code === 40000 ? 400 : undefined;
  return qqApiError(message, status);
}

async function postJson(url: string, body: string, headers: Record<string, string>): Promise<Record<string, any>> {
  let resp: Response;
  try {
    resp = await fetch(url, {
      method: "POST",
      headers: { "Content-Type": "application/json", ...headers },
      body,
      redirect: "error",
      signal: AbortSignal.timeout(12_000),
    });
  } catch {
    throw qqApiError("QQ 网络请求失败", 502);
  }
  if (!resp.ok) throw qqApiError(`QQ 请求失败 (${resp.status})`, resp.status);
  const text = await resp.text();
  if (text.length > 8 * 1024 * 1024) throw qqApiError("QQ 响应过大");
  try {
    return JSON.parse(text) as Record<string, any>;
  } catch {
    throw qqApiError("QQ 响应无效");
  }
}

async function ensureQimei(id: QqDeviceIdentity): Promise<QqQimei> {
  const cached = getValidQqQimei();
  if (cached) return cached;
  if (qimeiInFlight) return qimeiInFlight;
  qimeiInFlight = (async () => {
    const ts = Math.floor(Date.now() / 1000);
    const cryptKey = randomHex(8);
    const nonce = randomHex(8);
    const digest = md5Hex(id.androidId);
    const ip = `192.168.${parseInt(digest.slice(0, 2), 16)}.${(parseInt(digest.slice(2, 4), 16) % 253) + 2}`;
    const uptimes = new Date(Date.now() - 3600_000).toISOString().replace("T", " ").slice(0, 19);
    const reserved = {
      harmony: "0", clone: "0", containe: "",
      oz: calcDeviceToken(id.androidId), oo: calcDeviceToken("V2408A"),
      kelong: "0", ip, uptimes, multiUser: "0", bod: "sun", brd: "vivo", dv: "PD2408",
      firstLevel: "35", manufact: "vivo", name: "PD2408", host: "build", kernel: "Linux 6.6",
      pre: "0", av: "20.9.0.8", ch: "",
    };
    const payload = {
      androidId: id.androidId, platformId: 1, appKey: QIMEI_APP_KEY, appVersion: "20.9.0.8",
      beaconIdSrc: `k1:2026-12-01123456.123456789;k3:0000000000000000;k4:${id.androidId};`,
      brand: "vivo", channelId: "10003505", cid: "", imei: "419345377157700", imsi: "", mac: "",
      model: "V2408A", networkType: "wifi", oaid: "", osVersion: "Android 15,level 35",
      qimei: "", qimei36: "", sdkVersion: "1.2.13.6", targetSdkVersion: "30", audit: "",
      userId: "{}", packageId: "com.tencent.qqmusic", deviceType: "Phone", sdkName: "",
      reserved: JSON.stringify(reserved),
    };
    const keyEnc = rsaEncryptQimei(Buffer.from(cryptKey, "utf8"));
    const keyBytes = Buffer.from(cryptKey, "utf8");
    const paramsEnc = aesCbcBase64(JSON.stringify(payload), keyBytes, keyBytes);
    const sign = md5Hex(keyEnc + paramsEnc + String(ts * 1000) + nonce + QIMEI_SECRET + QIMEI_EXTRA);
    const resp = await postJson(
      QIMEI_URL,
      JSON.stringify({ app: 0, os: 1, qimeiParams: { key: keyEnc, params: paramsEnc, time: String(ts), nonce, sign, extra: QIMEI_EXTRA } }),
      {
        method: "GetQimei",
        service: "trpc.tme_datasvr.qimeiproxy.QimeiProxy",
        appid: "qimei_qq_android",
        sign: md5Hex(QIMEI_SIGN_KEY + String(ts)),
        "User-Agent": "QQMusic",
        timestamp: String(ts),
      },
    );
    const inner = JSON.parse(String(resp.data || "{}")).data as { q16?: string; q36?: string } | undefined;
    if (!inner?.q36) throw qqApiError("QQ QIMEI 获取失败");
    return saveQqQimei(inner.q16 || "", inner.q36, ts);
  })().finally(() => { qimeiInFlight = null; });
  return qimeiInFlight;
}

async function ensureSession(id: QqDeviceIdentity, q36: string): Promise<QqAndroidSession> {
  const cached = getValidQqSession();
  if (cached) return cached;
  if (sessionInFlight) return sessionInFlight;
  sessionInFlight = (async () => {
    const ts = Math.floor(Date.now() / 1000);
    const comm = {
      ct: "11", cv: "20090008", v: "20090008", chid: "10003505", tmeAppID: "qqmusic", QIMEI36: q36,
      traceid: `10002_${id.guid}_${ts}`, OpenUDID: id.guid, udid: id.guid, OpenUDID2: id.guid2,
      aid: id.androidId, os_ver: "15", phonetype: "V2408A",
    };
    const root = await postJson(
      UNSIGNED_CGI,
      JSON.stringify({ comm, req_0: { module: "music.getSession.session", method: "GetSession", param: { uid: "", vkey: 0, caller: 2 } } }),
      { "User-Agent": ANDROID_UA },
    );
    const sess = root.req_0?.data?.session as { uid?: unknown; sid?: string } | undefined;
    const uid = sess?.uid !== undefined && sess?.uid !== null ? String(sess.uid) : "";
    const sid = typeof sess?.sid === "string" ? sess.sid : "";
    if (!uid || !sid) throw qqApiError("QQ 会话初始化失败");
    return saveQqSession(uid, sid, ts);
  })().finally(() => { sessionInFlight = null; });
  return sessionInFlight;
}

export async function callQqMusicu(
  module: string,
  method: string,
  param: Record<string, unknown>,
  platform: QqPlatform = "web",
  signed = false,
  personalCookie = "",
): Promise<Record<string, any>> {
  let comm: Record<string, string>;
  if (platform === "web") {
    comm = {
      ct: "24", cv: "4747474", platform: "yqq.json", chid: "0", uin: "0",
      g_tk: "5381", g_tk_new_20200303: "5381", format: "json",
      inCharset: "utf-8", outCharset: "utf-8", notice: "0", need_new_code: "1",
    };
  } else {
    const id = getOrCreateQqIdentity();
    const qimei = await ensureQimei(id);
    const sess = await ensureSession(id, qimei.q36);
    const ts = Math.floor(Date.now() / 1000);
    comm = {
      ct: "11", cv: "20090008", v: "20090008", chid: "10003505", tmeAppID: "qqmusic",
      QIMEI36: qimei.q36, traceid: `10002_${id.guid}_${ts}`,
      OpenUDID: id.guid, udid: id.guid, OpenUDID2: id.guid2, aid: id.androidId,
      uid: sess.uid, sid: sess.sid, os_ver: "15", phonetype: "V2408A",
    };
  }
  const authHeaders: Record<string,string> = {};
  if (personalCookie) {
    if (platform !== "web" || /[\r\n]/.test(personalCookie)) throw qqApiError("QQ 账号无效");
    const c = Object.fromEntries(personalCookie.split(";").flatMap(part=>{const i=part.indexOf("=");return i>0?[[part.slice(0,i).trim(),part.slice(i+1).trim()]]:[];}));
    const uid=(c.musicid||c.str_musicid||c.uin||c.wxuin||"").replace(/^[oO]?0*/,"");
    const key=c.musickey||c.qm_keyst||c.qqmusic_key||c.music_key;
    if(!/^[1-9][0-9]{0,29}$/.test(uid)||!key||/[;\s]/.test(key))throw qqApiError("QQ 账号无效");
    let hash=5381;for(let i=0;i<key.length;i++)hash=(hash*33+key.charCodeAt(i))|0;
    comm.uin=uid;comm.g_tk=comm.g_tk_new_20200303=String(hash&0x7fffffff);
    authHeaders.Cookie="uin="+uid+"; qqmusic_uin="+uid+"; qm_keyst="+key+"; qqmusic_key="+key;
  }
  const body = JSON.stringify({ comm, req_0: { module, method, param } });
  const url = signed ? `${SIGNED_CGI}?_=${Date.now()}&sign=${zzcSign(body)}` : UNSIGNED_CGI;
  const root = await postJson(url, body, { "User-Agent": platform === "android" ? ANDROID_UA : WEB_UA, ...authHeaders });
  const topCode = Number(root.code ?? -1);
  if (topCode !== 0) throw mapQqCodeError(`QQ 请求失败 (${topCode})`, topCode);
  const req0 = root.req_0 as { code?: number; data?: Record<string, any> } | undefined;
  if (!req0) throw qqApiError("QQ 响应缺少 req_0");
  const subCode = Number(req0.code ?? -1);
  if (subCode !== 0) throw mapQqCodeError(`QQ 接口失败 (${subCode})`, subCode);
  return req0.data ?? {};
}

export async function nativeSearchQq(
  keyword: string,
  page: number,
  limit: number,
): Promise<{ route: "music-service"; items: CanonicalMusicServiceTrack[]; nextPage: number; hasMore: boolean; total: number }> {
  const data = await callQqMusicu(
    "music.search.SearchCgiService",
    "DoSearchForQQMusicMobile",
    {
      searchid: getSearchId(),
      query: keyword,
      search_type: 0,
      num_per_page: limit,
      page_num: page,
      highlight: 0,
      grp: 1,
      selectors: {},
      vec_selectors: [],
    },
    "android",
    false,
  );
  const rawSongs = Array.isArray(data.body?.item_song) ? (data.body.item_song as unknown[]) : [];
  const items = rawSongs.map(mapQqSearchTrack).filter((row): row is CanonicalMusicServiceTrack => row !== null);
  const nextpage = Number(data.meta?.nextpage ?? -1);
  const totalRaw = Number(data.meta?.sum ?? items.length);
  const total = Number.isFinite(totalRaw) && totalRaw >= 0 ? Math.trunc(totalRaw) : items.length;
  return {
    route: "music-service",
    items,
    nextPage: page,
    hasMore: items.length > 0 && nextpage > 0,
    total,
  };
}

export async function nativeQqDetail(idOrMid: string): Promise<Record<string, any> | null> {
  const clean = idOrMid.trim();
  if (!clean) return null;
  const param = /^\d+$/.test(clean) ? { song_id: Number(clean) } : { song_mid: clean };
  const data = await callQqMusicu("music.pf_song_detail_svr", "get_song_detail_yqq", param, "web", false);
  return data.track_info && typeof data.track_info === "object" ? (data.track_info as Record<string, any>) : null;
}

export async function nativeQqDownloadQualities(idOrMid: string) {
  const track = await nativeQqDetail(idOrMid);
  const f = track?.file as Record<string, any> | undefined;
  if (!f) return [];
  const sn = Array.isArray(f.size_new) ? f.size_new : [];
  const tiers: Array<[string, unknown]> = [
    ["aac_48", f.size_48aac],
    ["aac_96", f.size_96aac],
    ["ogg_96", f.size_96ogg],
    ["standard", f.size_128mp3],
    ["aac_192", f.size_192aac],
    ["ogg_192", f.size_192ogg],
    ["high", f.size_320mp3],
    ["ogg_320", sn[3]],
    ["ultra", sn[5]],
    ["lossless", f.size_flac],
    ["master", sn[0]],
    ["dts_x", sn[9]],
    ["atmos", sn[1]],
    ["atmos_51", sn[2]],
    ["atmos_71", sn[6]],
    ["dolby", f.size_dolby],
    ["nac", sn[7]],
  ];
  return tiers.flatMap(([quality, rawSize]) => {
    const size = Number(rawSize ?? 0);
    return Number.isFinite(size) && size > 0 ? [{ quality, exists: true, size }] : [];
  });
}

export async function nativeQqLyrics(idOrMid: string) {
  const clean = idOrMid.trim();
  if (!clean) return { krc: "", lrc: "" };
  const param: Record<string, unknown> = {
    crypt: 1,
    lrc_t: 0,
    qrc: 1,
    qrc_t: 0,
    roma: 1,
    roma_t: 0,
    trans: 1,
    trans_t: 0,
    needSingingAnnotations: false,
    type: 1,
    ...(/^\d+$/.test(clean) ? { songId: Number(clean) } : { songMid: clean }),
  };
  const data = await callQqMusicu("music.musichallSong.PlayLyricInfo", "GetPlayLyricInfo", param, "web", false);
  const decodeField = async (hex: unknown): Promise<string> => {
    const raw = typeof hex === "string" ? hex.trim() : "";
    if (!raw) return "";
    let decrypted = "";
    try {
      decrypted = decryptQrcHex(raw);
    } catch {
      return "";
    }
    if (!decrypted.trim()) return "";
    return normalizeQqLyricXml(decrypted);
  };
  const [orig, trans, roma] = await Promise.all([
    decodeField(data.lyric),
    decodeField(data.trans),
    decodeField(data.roma),
  ]);
  if (!orig) return { krc: "", lrc: "" };
  const isQrc = /\[\d+,\d+]/.test(orig);
  const parsed = parseQQStructured({
    format: isQrc ? "qrc" : "lrc",
    original: orig,
    translation: trans,
    romanization: roma,
  });
  return parsed.krc || parsed.lrc ? parsed : parseQQLegacy(orig);
}

export async function nativeQqComments(
  songId: string,
  isHot: boolean,
  page: number,
  pageSize: number,
  cursor?: string,
  parentId?: string,
  cookie = "",
): Promise<Record<string, any>> {
  const param: Record<string, unknown> = {
    BizType: 1,
    BizId: songId,
    LastCommentSeqNo: cursor ?? "",
    PageSize: pageSize,
    PageNum: Math.max(0, page - 1),
    PicEnable: 1,
  };
  let method: string;
  if (parentId) {
    method = "GetReplyCommentList";
    param.RootCmId = parentId;
    param.AudioEnable = 1;
  } else if (isHot) {
    method = "GetHotCommentList";
    param.HotType = 1;
    param.WithAirborne = 0;
  } else {
    method = "GetNewCommentList";
    param.HashTagID = "";
    param.SelfSeeEnable = 1;
    param.AudioEnable = 1;
  }
  return callQqMusicu("music.globalComment.CommentRead", method, param, "web", false, cookie);
}
