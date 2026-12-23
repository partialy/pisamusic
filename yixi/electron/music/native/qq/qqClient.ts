import { diagnosticFetch } from "../../../clientLogs/diagnosticFetch";
import { nativePersonalAccount, requireNativeAccountCurrent } from "../personalAccounts";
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
import { mapQqSearchTrack, mapQqSearchPlaylist } from "../../qqSearchAdapter";
import type { CanonicalMusicServiceTrack } from "../../musicServiceClient";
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
    resp = await diagnosticFetch(url, {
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
  personalCookie?: string,
): Promise<Record<string, any>> {
  const session=personalCookie===undefined?nativePersonalAccount("qq"):null;
  const effectiveCookie=personalCookie??session?.cookie??"";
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
  if (effectiveCookie) {
    if (/[\r\n]/.test(effectiveCookie)) throw qqApiError("QQ 账号无效");
    const c = Object.fromEntries(effectiveCookie.split(";").flatMap(part=>{const i=part.indexOf("=");return i>0?[[part.slice(0,i).trim(),part.slice(i+1).trim()]]:[];}));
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
  if(session)requireNativeAccountCurrent(session);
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

export async function nativeQqPlaylistSearch(keyword: string, page: number, limit: number) {
  if (!keyword.trim() || !Number.isInteger(page) || page<1 || !Number.isInteger(limit) || limit<1 || limit>200) throw new Error("QQ 歌单查询参数无效");
  const data = await callQqMusicu("music.search.SearchCgiService","DoSearchForQQMusicMobile",{
    searchid:getSearchId(),query:keyword,search_type:3,num_per_page:limit,page_num:page,highlight:0,grp:1,selectors:{},vec_selectors:[],
  },"android",false);
  const rows=data.body?.item_songlist;
  if(!Array.isArray(rows)){if(data.meta?.sum===0)return [];throw new Error("QQ 歌单搜索响应无效");}
  return rows.map(row=>{const item=mapQqSearchPlaylist(row);if(!item)throw new Error("QQ 歌单身份无效");return item;});
}

async function qqPublicPlaylistGet(path:string,params:Record<string,string>){
  const session=nativePersonalAccount("qq");
  const response=await diagnosticFetch("https://c.y.qq.com/splcloud/fcgi-bin/"+path+"?"+new URLSearchParams(params),{headers:{"User-Agent":WEB_UA,Referer:"https://y.qq.com/",...(session?{Cookie:session.cookie}:{})},redirect:"error",signal:AbortSignal.timeout(12000)});
  if(!response.ok)throw qqApiError("QQ 分类请求失败",response.status);
  const text=await response.text();if(text.length>8*1024*1024)throw new Error("QQ 分类响应过大");
  if(session)requireNativeAccountCurrent(session);const root=JSON.parse(text);if(root.code!==0||!root.data)throw new Error("QQ 分类接口失败");return root.data;
}

export async function nativeQqPlaylistCategories(){
  const data=await qqPublicPlaylistGet("fcg_get_diss_tag_conf.fcg",{format:"json",inCharset:"utf8",outCharset:"utf-8"});
  if(!Array.isArray(data.categories))throw new Error("QQ 分类响应无效");
  const rows=data.categories.flatMap((group:any)=>{
    if(!Array.isArray(group.items))throw new Error("QQ 分类组响应无效");
    return group.items.filter((item:any)=>item.usable&&Number.isSafeInteger(item.categoryId)&&item.categoryId>0&&item.categoryId!==10000000&&typeof item.categoryName==="string"&&item.categoryName.trim()).map((item:any)=>({source:"qq",id:String(item.categoryId),name:item.categoryName,group:String(group.categoryGroupName??"")}));
  }) as Array<{source:string;id:string;name:string;group:string}>;
  return Array.from(new Map(rows.map(row=>[row.id,row])).values());
}

export async function nativeQqCategoryPlaylists(categoryId:string,page:number,limit:number){
  if(!/^[1-9][0-9]{0,9}$/.test(categoryId)||!Number.isInteger(page)||page<1||page>10000||!Number.isInteger(limit)||limit<1||limit>200)throw new Error("QQ 分类分页参数无效");
  const offset=(page-1)*limit;
  const data=await qqPublicPlaylistGet("fcg_get_diss_by_tag.fcg",{picmid:"1",rnd:"0.1",g_tk:"5381",loginUin:"0",hostUin:"0",format:"json",inCharset:"utf8",outCharset:"utf-8",notice:"0",platform:"yqq.json",needNewCode:"0",categoryId,sortId:"5",sin:String(offset),ein:String(offset+limit-1)});
  if(!Array.isArray(data.list))throw new Error("QQ 分类歌单响应无效");
  return data.list.map((row:any)=>{const item=mapQqSearchPlaylist(row);if(!item)throw new Error("QQ 分类歌单身份无效");return item;}) as import("../../musicServiceClient").MusicServicePlaylist[];
}

export async function nativeQqRecommendedPlaylists() {
  const data=await callQqMusicu("music.playlist.PlaylistSquare","GetRecommendFeed",{From:0,Size:20},"web",false);
  if(!Array.isArray(data.List))throw new Error("QQ 推荐歌单响应无效");
  return data.List.map(row=>{const item=mapQqSearchPlaylist(row?.Playlist?.basic);if(!item)throw new Error("QQ 推荐歌单身份无效");return item;});
}

export async function nativeQqPublicArtistRead(path: string, params: Record<string,string|number|undefined>) {
  if(path==="search/search_by_type"){
    const page=Number(params.page??1),size=Number(params.num??30),keyword=String(params.keyword??"");
    if(!keyword.trim()||Number(params.search_type)!==1||!Number.isInteger(page)||page<1||page>100000||!Number.isInteger(size)||size<1||size>100)throw new Error("无效QQ歌手搜索");
    const raw=await callQqMusicu("music.search.SearchCgiService","DoSearchForQQMusicMobile",{searchid:getSearchId(),query:keyword,search_type:1,num_per_page:size,page_num:page,highlight:0,grp:1,selectors:{},vec_selectors:[]},"android",false);
    const rows=raw.body?.singer??(raw.meta?.sum===0?[]:undefined);
    if(!Array.isArray(rows)||!Number.isSafeInteger(raw.meta?.sum))throw new Error("QQ歌手搜索响应无效");
    return {code:0,data:{singer:rows.map((row:any)=>({mid:row.mid??row.singerMID??row.singerMid,name:row.name??row.singerName,pic:row.singerPic,song_num:row.songNum,album_num:row.albumNum})),total_num:raw.meta.sum,nextpage:raw.meta.nextpage}};
  }
  const [kind,id,op,...rest] = path.split("/");
  const numericAlbumId=kind==="album"&&/^[1-9][0-9]{0,9}$/.test(id)?Number(id):undefined;
  if(rest.length>1||!id||(numericAlbumId===undefined&&(!/^[a-zA-Z0-9]{5,30}$/.test(id)||/^\d+$/.test(id))))throw new Error("无效QQ资源MID");
  const call=(module:string,method:string,body:Record<string,unknown>)=>callQqMusicu(module,method,body,"web",false);
  const albumInfo=async()=>{
    const raw=await call("music.musichallAlbum.AlbumInfoServer","GetAlbumDetail",numericAlbumId===undefined?{albumMId:id}:{albumId:numericAlbumId});
    const info=raw.basicInfo,mid=info?.albumMid;
    if(typeof mid!=="string"||!/^[a-zA-Z0-9]{5,30}$/.test(mid)||/^\d+$/.test(mid)||(numericAlbumId===undefined?mid!==id:Number(info.albumID)!==numericAlbumId))throw new Error("QQ专辑身份不一致");
    return raw;
  };
  let data: any;
  const android=(module:string,method:string,body:Record<string,unknown>)=>callQqMusicu(module,method,body,"android",false);
  if(kind==="singer"&&op==="info"&&!rest.length){
    const raw=await android("music.UnifiedHomepage.UnifiedHomepageSrv","GetHomepageHeader",{SingerMid:id});
    const singer=raw.Info?.Singer,base=raw.Info?.BaseInfo;
    if(raw.Status!==0||(singer?.SingerMid??singer?.singerMid??singer?.singer_mid)!==id||!base)throw new Error("QQ歌手身份不一致");
    data={singer:{mid:id,name:singer.Name??singer.name??singer.singerName,singer_pic:singer.SingerPic},base_info:{avatar:base.Avatar,background_image:base.BackgroundImage}};
  }else if(kind==="singer"&&op==="desc"&&!rest.length){
    const raw=await android("music.musichallSinger.SingerInfoInter","GetSingerDetail",{singer_mids:[id],group_singer:true,wiki_singer:true,ex_singer:true,pic:true,photos:true});
    const rows=raw.singer_list;
    if(!Array.isArray(rows))throw new Error("QQ歌手简介响应无效");
    const matched=rows.filter((row:any)=>row.basic_info?.singer_mid===id);
    if(matched.length!==1)throw new Error("QQ歌手简介身份不一致");
    data={singer_list:matched.map((row:any)=>({...row,basic_info:{...row.basic_info,mid:id}}))};
  }else if(kind==="singer"&&(op==="songs"||op==="tabs")){
    const role=op==="songs"?"song":rest[0];
    const tab=({song:"song_sing",composer:"song_composing",lyricist:"song_lyric",arranger:"arranger",producer:"producer",musician:"musician",album:"album",wiki:"wiki"} as Record<string,string>)[role];
    const page=Number(params.page??1),size=Number(params.num??30),order=Number(params.order??(["album","wiki"].includes(role)?0:1));
    if(!tab||!Number.isInteger(page)||page<1||page>100000||!Number.isInteger(size)||size<1||size>100||![0,1].includes(order))throw new Error("无效QQ歌手分页");
    const raw=await android("music.UnifiedHomepage.UnifiedHomepageSrv","GetHomepageTabDetail",{SingerMid:id,IsQueryTabDetail:1,TabID:tab,PageNum:page-1,PageSize:size,Order:order});
    if(raw.TabID!==tab||![0,1].includes(raw.HasMore))throw new Error("QQ歌手标签响应异常");
    if(role==="album"){
      const rows=raw.AlbumTab?.AlbumList;
      if(!Array.isArray(rows)||rows.length>size)throw new Error("QQ歌手专辑分页异常");
      data={album_tab:{albums:rows.map((row:any)=>({...row,mid:row.albumMid,name:row.albumName,total_num:row.totalNum}))},has_more:raw.HasMore===1};
    }else if(role==="wiki"){
      if(!Array.isArray(raw.IntroductionTab?.List))throw new Error("QQ歌手百科响应无效");
      data={introduction_tab:raw.IntroductionTab.List};
    }else{
      const rows=raw.SongTab?.List;
      if(!Array.isArray(rows)||rows.length>size||(raw.HasMore===1&&!rows.length))throw new Error("QQ歌手歌曲分页异常");
      const songs=rows.map((row:any)=>row.songInfo??row);
      data=role==="song"?{song_list:songs,has_more:raw.HasMore===1}:{song_tab:{songs},has_more:raw.HasMore===1};
    }
  }else if(kind==="singer"&&op==="similar"){
    const raw=await call("music.SimilarSingerSvr","GetSimilarSingerList",{singerMid:id,number:10});
    if(!Array.isArray(raw.singerlist))throw new Error("相似歌手响应无效");
    data={singerlist:raw.singerlist.map((row:any)=>({mid:row.singerMid,name:row.singerName,singer_pic:row.singerPic}))};
  }else if(kind==="album"&&op==="detail"){
    const raw=await albumInfo();
    data={album:{...raw.basicInfo,mid:id,name:raw.basicInfo.albumName,song_count:raw.basicInfo.recordNum,artists:raw.singer?.singerList??[],pic:"https://y.gtimg.cn/music/photo_new/T002R300x300M000"+raw.basicInfo.albumMid+".jpg"}};
  }else if(kind==="album"&&op==="songs"){
    const page=Number(params.page??1),size=Number(params.num??30),offset=(page-1)*size;
    if(!Number.isInteger(page)||page<1||page>100000||!Number.isInteger(size)||size<1||size>100)throw new Error("无效QQ专辑分页");
    const mid=numericAlbumId===undefined?id:(await albumInfo()).basicInfo.albumMid;
    const raw=await call("music.musichallAlbum.AlbumSongList","GetAlbumSongList",{albumMid:mid,begin:offset,num:size});
    const total=raw.totalNum,rows=raw.songList;
    if(raw.albumMid!==mid||!Number.isSafeInteger(total)||total<0||!Array.isArray(rows)||rows.length!==Math.min(size,Math.max(0,total-offset))||rows.some((row:any)=>!row?.songInfo))throw new Error("专辑身份或分页异常");
    data={song_list:rows.map((row:any)=>row.songInfo),total_num:total,has_more:offset+rows.length<total};
  }else throw new Error("未验证的QQ歌手接口");
  return {code:0,data};
}

export async function nativeQqPlaylistDetailPage(id:string,page:number,size:number,cookie?:string) {
  const numeric=Number(id), offset=(page-1)*size;
  if(!Number.isSafeInteger(numeric)||numeric<=0||String(numeric)!==id||!Number.isInteger(page)||page<1||page>200||!Number.isInteger(size)||size<1||size>100)throw new Error("QQ 歌单分页参数无效");
  const data=await callQqMusicu("music.srfDissInfo.DissInfo","CgiGetDiss",{disstid:numeric,dirid:0,tag:true,song_begin:offset,song_num:size,userinfo:true,orderlist:true,onlysonglist:false},"web",false,cookie);
  const rows=data.songlist,total=data.total_song_num,more=data.hasmore;
  if(String(data.dirinfo?.id)!==id||!Number.isSafeInteger(total)||total<0||!Array.isArray(rows)||rows.length!==data.songlist_size||rows.length!==Math.max(0,Math.min(size,total-offset))||![0,1].includes(more)||(more===1)!==(offset+rows.length<total))throw new Error("QQ 歌单分页身份或数量异常");
  return {info:data.dirinfo,songs:rows,total,hasmore:more};
}

export async function nativeQqDetail(idOrMid: string): Promise<Record<string, any> | null> {
  const clean = idOrMid.trim();
  if (!clean) return null;
  const numeric = /^\d+$/.test(clean);
  if (numeric && (!Number.isSafeInteger(Number(clean)) || Number(clean) <= 0 || String(Number(clean)) !== clean)) return null;
  if (!numeric && !/^[A-Za-z0-9]{1,32}$/.test(clean)) return null;
  const param = numeric ? { song_id: Number(clean) } : { song_mid: clean };
  const data = await callQqMusicu("music.pf_song_detail_svr", "get_song_detail_yqq", param, "web", false);
  const track = data.track_info;
  return track && typeof track === "object" && String(numeric ? track.id : track.mid) === clean ? track as Record<string, any> : null;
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
