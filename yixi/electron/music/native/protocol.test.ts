import {describe,it,expect,vi,afterEach} from "vitest";
import {setDiagnosticSink} from "../../clientLogs/capture";
import {recordAppLog,resetAppLogThrottleForTest} from "../../clientLogs/appLog";
import {setAppLogFileOptionsForTest} from "../../clientLogs/appLogFile";
import type {ClientLogEvent} from "../../../src/types/clientLogs";
import {kgSign,wyEapi,wyWeapi,kgCloudEncrypt,kgCloudDecrypt,decodeKrc} from "./protocol";
import {decryptQrcHex} from "./qq/qqCrypto";
import {nativeQqPlaylistDetailPage,nativeQqPlaylistCategories,nativeQqCategoryPlaylists,nativeQqRecommendedPlaylists,nativeQqPlaylistSearch,nativeQqPublicArtistRead} from "./qq/qqClient";
import {saveQqQimei,saveQqSession} from "./qq/qqSession";
import {mapQqNativeCommentPage} from "../songCommentMappers";
import {parseDynamicQualityOption} from "../../../src/musicQuality/musicQualityPolicy";
import {queryDownloadQualityOptions} from "../../../src/musicQuality/songDownloadQualities";
import {nativeSearchRaw,nativeCloudRequest,nativeKgSuggest,parseKgSuggest,nativeKgHotSearch,parseKgHotSearch,nativeKgDownloadQualities,nativePlaylistSearch,nativePlaylistCategories,nativeKgMixMetadata,nativeKgArtistMetadata,nativePublicPlaylistDetail,nativePublicPlaylistTracks,nativePublicPlaylistList,nativeKgPublicNewSongs,nativePublicArtistRead} from "./client";
import {musicApiRouteTicket,resolveMusicApiRoute,resolveMusicApiRouteDecision,protocolMusicSource,routeCacheSuffix,canFallbackSearch,requireMusicApiRouteCurrent} from "./routePolicy";
const sample={a:1,keyword:"Pisa",z:{x:"x"}};
describe("KG/WY native protocol",()=>{
 afterEach(()=>{
  vi.unstubAllGlobals();
  setDiagnosticSink(undefined);
  setAppLogFileOptionsForTest({disabled:false});
  resetAppLogThrottleForTest();
 });
 it("validates QQ anonymous playlist pages, category and recommendation fields",async()=>{
  const envelope=(data:unknown)=>({code:0,req_0:{code:0,data}});
  const fetchMock=vi.fn(async(url:string,options?:RequestInit)=>{
    const u=new URL(url);
    if(u.pathname.endsWith("fcg_get_diss_tag_conf.fcg"))return new Response(JSON.stringify({code:0,data:{categories:[{categoryGroupName:"language",items:[{categoryId:165,categoryName:"Chinese",usable:1},{categoryId:0,categoryName:"invalid",usable:1}]}]}}));
    if(u.pathname.endsWith("fcg_get_diss_by_tag.fcg")){expect(u.searchParams.get("sin")).toBe("20");return new Response(JSON.stringify({code:0,data:{list:[{dissid:"123",dissname:"list",imgurl:"http://example.org/a.jpg"}]}}));}
    const req=JSON.parse(String(options?.body)).req_0;
    if(req.method==="GetRecommendFeed")return new Response(JSON.stringify(envelope({List:[{Playlist:{basic:{tid:123,title:"recommended",cover:{default_url:"https://example.org/a.jpg"},song_cnt:20}}}]})));
    if(req.method==="DoSearchForQQMusicMobile"){expect(req.param.search_type).toBe(3);return new Response(JSON.stringify(envelope({meta:{sum:1},body:{item_songlist:[{dissid:"123",dissname:"search"}]}})));}
    return new Response(JSON.stringify(envelope({dirinfo:{id:123},total_song_num:101,songlist_size:1,songlist:[{mid:"a"}],hasmore:0})));
  });
  vi.stubGlobal("fetch",fetchMock);
  saveQqQimei("q16","q36");saveQqSession("uid","sid");
  expect(await nativeQqPlaylistCategories()).toEqual([{source:"qq",id:"165",name:"Chinese",group:"language"}]);
  expect((await nativeQqCategoryPlaylists("165",2,20))[0]).toMatchObject({id:"123",cover:"https://example.org/a.jpg"});
  expect((await nativeQqRecommendedPlaylists())[0]).toMatchObject({id:"123",track_count:20});
  expect((await nativeQqPlaylistSearch("test",1,20))[0]).toMatchObject({id:"123"});
  expect(await nativeQqPlaylistDetailPage("123",2,100)).toMatchObject({total:101,hasmore:0,songs:[{mid:"a"}]});
  await expect(nativeQqPlaylistDetailPage("124",2,100)).rejects.toThrow();
  await expect(nativeQqPlaylistDetailPage("123",1,100)).rejects.toThrow();
 });
 it("matches shared Kotlin protocol vectors",()=>{
  expect(kgSign(sample)).toBe("a0038ef29665541297d1ac032db58f64");
  expect(wyEapi("/api/search/get",sample).params).toBe("1AF0E93B0E3EA03CE4E7F1B6AD7BD32BF17699956A99C1B1A9C1433FF5EC273B8D2E0A00D87977239D5EF893704746A9DD026B75F38307D0339D4BC87C4B217B11D21F307ECE77963603DFAB40867B7FCC7634DF2085A46AEF0291C8BDC30FF691ACF5A904B49A8284E9517CE26347F4");
  expect(wyWeapi(sample,"1234567890abcdef")).toEqual({params:"IB0ectLV+Tg4RZJxjfXOEiO77wPPQ8HB7BpbKXirGIv1W5qxKFbGNtgsKq4W0rlWKnIWioZXMTvJSOY2Jst6JYpu1/H8vuNNR/SBNlA/S7s=",encSecKey:"bc05a756cb87b1a2674efda9e90a27d641dcbbe2e6b7be3b61193e47315c298183d409578ac80502bd441d82bf1611d6d9238bcaf64794d096417b726373fdd8cf4a9e9d31d198d6d785ffa3d0a2e8c621b4d6c019fabe0ca6f3a815d9f2a4875a0bcab968f331f394566e1162603ed1dd002aa89b47fd8dcbc77d2c6976efed"});
  const c=kgCloudEncrypt(sample,"abcdef");
  expect(c.body.toString("hex")).toBe("9b22c89f0fba0665ffbe484821a39d27929bf20e3ec98cf251a722a08289a91d4d99bfd9103c6eb09be3e4b718fe4074");
  expect(kgCloudDecrypt(c.body,c.key)).toEqual(sample);
  expect(decodeKrc("a3JjMTjb6kFqAqR2ZQa5mM+BVG82YsiyezJM7lS8")).toBe("[100,100]<0,100,0>test");
  expect(()=>decodeKrc("AAAA")).toThrow();
 });
 it("requests only source endpoints for native search and rejects failures",async()=>{
  const fetch=vi.fn(async (_url:URL)=>new Response(JSON.stringify({status:1,error_code:0,data:{lists:[],total:0}}),{status:200}));
  vi.stubGlobal("fetch",fetch);
  expect(await nativeSearchRaw("kg","test",1,20)).toMatchObject({data:{lists:[]}});
  const target=new URL(String(fetch.mock.calls[0]?.[0]));
  expect(target.hostname).toBe("gateway.kugou.com");expect(target.pathname).toBe("/v2/search/song");
  fetch.mockImplementationOnce(async()=>new Response("",{status:429}));
  await expect(nativeSearchRaw("kg","test",1,20)).rejects.toThrow();
  expect(fetch).toHaveBeenCalledTimes(2);
 });
 it("requests KG official search tips only and never retries via proxy",async()=>{
  const fetch=vi.fn(async (_url:URL,_options:RequestInit)=>new Response(JSON.stringify({status:1,error_code:0,data:[{LableName:"",RecordDatas:[{HintInfo:"晴天"},{HintInfo:" 晴天 "},{HintInfo:"晴天 周杰伦"}]},{LableName:"专辑",RecordDatas:[{HintInfo:"ignored"}]}]}),{status:200}));
  vi.stubGlobal("fetch",fetch);
  expect(await nativeKgSuggest("晴")).toEqual(["晴天","晴天 周杰伦"]);
  const [url,options]=fetch.mock.calls[0];
  expect(url.origin).toBe("https://gateway.kugou.com");
  expect(url.pathname).toBe("/v2/getSearchTip");
  expect(url.searchParams.get("keyword")).toBe("晴");
  expect(url.searchParams.has("signature")).toBe(true);
  expect(new Headers(options.headers).get("x-router")).toBe("searchtip.kugou.com");
  fetch.mockImplementationOnce(async()=>new Response("",{status:429}));
  await expect(nativeKgSuggest("晴")).rejects.toThrow();
  expect(fetch).toHaveBeenCalledTimes(2);
 });
 it("requests official KG hot_tab, parses errcode, never retries through a proxy",async()=>{
  const body={status:1,errcode:0,data:{timestamp:1796541635,list:[{name:"热搜榜",keywords:[{keyword:" 白日梦醒 ",reason:" 推荐 "},{keyword:"一眼万年"},{keyword:" "}]}]}};
  const fetch=vi.fn(async (_url:URL,_options:RequestInit)=>new Response(JSON.stringify(body),{status:200}));
  vi.stubGlobal("fetch",fetch);
  const result=await nativeKgHotSearch();
  expect(result.data).toEqual({timestamp:1796541635,list:[{name:"热搜榜",keywords:[{keyword:"白日梦醒",reason:"推荐"},{keyword:"一眼万年",reason:""}]}]});
  const [url,options]=fetch.mock.calls[0];
  expect(url.origin).toBe("https://gateway.kugou.com");
  expect(url.pathname).toBe("/api/v3/search/hot_tab");
  expect(url.searchParams.get("navid")).toBe("1");
  expect(url.searchParams.get("plat")).toBe("2");
  expect(url.searchParams.has("signature")).toBe(true);
  expect(new Headers(options.headers).get("x-router")).toBe("msearch.kugou.com");
  expect(new Headers(options.headers).has("cookie")).toBe(false);
  fetch.mockImplementationOnce(async()=>new Response("",{status:429}));
  await expect(nativeKgHotSearch()).rejects.toThrow();
  expect(fetch).toHaveBeenCalledTimes(2);
  expect(parseKgHotSearch({status:1,error_code:0,data:{info:[{keyword:"晴天"}]}}).data.list[0].keywords[0].keyword).toBe("晴天");
  expect(parseKgHotSearch({status:1,errcode:0,data:{list:[]}}).data.list).toEqual([]);
  expect(()=>parseKgHotSearch({status:1,errcode:0,data:{}})).toThrow();
  expect(()=>parseKgHotSearch({status:0,errcode:403,data:{list:[]}})).toThrow();
 });
 it("queries KG/WY official playlist search and categories and validates structure",async()=>{
  const replies=[{status:1,error_code:0,data:{page:2,total:3,lists:[{gid:"collection_1"}]}},{status:1,error_code:0,data:[{tag_id:"1"}]},{code:200,result:{playlistCount:3,playlists:[{id:3}]}},{code:200,sub:[{name:"test"}]}];
  const fetch=vi.fn(async (_url:URL,_options:RequestInit)=>new Response(JSON.stringify(replies.shift()),{status:200}));
  vi.stubGlobal("fetch",fetch);
  await nativePlaylistSearch("kg","test",2,2);
  await nativePlaylistCategories("kg");
  await nativePlaylistSearch("wy","test",2,2);
  await nativePlaylistCategories("wy");
  expect(fetch.mock.calls.map(([url])=>url.origin+url.pathname)).toEqual(["https://gateway.kugou.com/v1/search/special","https://gateway.kugou.com/pubsongs/v1/get_tags_by_type","https://interfacepc.music.163.com/eapi/cloudsearch/pc","https://interfacepc.music.163.com/eapi/playlist/catalogue"]);
  expect(fetch.mock.calls[0][0].searchParams.get("page")).toBe("2");
  expect(new Headers(fetch.mock.calls[0][1].headers).has("cookie")).toBe(false);
  fetch.mockImplementationOnce(async()=>new Response(JSON.stringify({status:1,error_code:0,data:{page:1,lists:[]}}),{status:200}));
  await expect(nativePlaylistSearch("kg","test",2,2)).rejects.toThrow();
 });
 it("queries KG metadata using official paths and rejects mismatched identities",async()=>{
  const replies=[{status:1,error_code:0,data:[{__status:1,base:{album_audio_id:32042828}}]},{status:1,error_code:0,data:{author_id:"3520"}},{status:1,error_code:0,data:[{__status:1,base:{album_audio_id:42}}]}];
  const fetch=vi.fn(async (_url:URL,_options:RequestInit)=>new Response(JSON.stringify(replies.shift()),{status:200}));
  vi.stubGlobal("fetch",fetch);
  await nativeKgMixMetadata("32042828"); await nativeKgArtistMetadata("3520");
  expect(fetch.mock.calls.map(([url])=>url.origin+url.pathname)).toEqual(["https://gateway.kugou.com/kmr/v2/audio","https://gateway.kugou.com/kmr/v3/author"]);
  expect(new Headers(fetch.mock.calls[0][1].headers).get("kg-tid")).toBe("238");
  expect(new Headers(fetch.mock.calls[1][1].headers).get("kg-tid")).toBe("36");
  await expect(nativeKgMixMetadata("32042828")).rejects.toThrow();
 });
 it("validates public playlist identity, KG offsets, and WY exact page order",async()=>{
  const kgProof={status:1,error_code:0,data:[{global_collection_id:"test",is_pri:0,is_publish:1,is_drop:0}]};
  const wyProof={code:200,playlist:{id:42,privacy:0,cloudTrackCount:0,trackCount:3,trackIds:[{id:1},{id:2},{id:3}]}};
  const replies=[kgProof,{status:1,error_code:0,data:{begin_idx:2,songs:[{hash:"a"}],list_info:{}}},wyProof,{code:200,songs:[{id:2},{id:3}]},wyProof,{code:200,songs:[{id:3},{id:2}]},{...wyProof,playlist:{...wyProof.playlist,privacy:10}}];
  const fetch=vi.fn(async (_url:URL,_options:RequestInit)=>new Response(JSON.stringify(replies.shift()),{status:200}));vi.stubGlobal("fetch",fetch);
  await expect(nativePublicPlaylistTracks("kg","test",2,2)).resolves.toMatchObject({data:{begin_idx:2,list_info:{}}});
  await expect(nativePublicPlaylistTracks("wy","42",1,2)).resolves.toMatchObject({songs:[{id:2},{id:3}]});
  await expect(nativePublicPlaylistTracks("wy","42",1,2)).rejects.toThrow();
  await expect(nativePublicPlaylistDetail("wy","42")).rejects.toThrow();
  expect(fetch.mock.calls[1][0].searchParams.get("begin_idx")).toBe("2");
  expect(fetch.mock.calls[1][0].searchParams.has("extend_fields")).toBe(false);

  fetch.mockClear();
  fetch.mockImplementationOnce(async()=>new Response(JSON.stringify({status:1,error_code:0,data:{begin_idx:50,songs:[{hash:"b"}],list_info:{}}}),{status:200}));
  await expect(nativePublicPlaylistTracks("kg","test",50,100,kgProof)).resolves.toMatchObject({data:{begin_idx:50}});
  expect(fetch).toHaveBeenCalledTimes(1);
  expect(fetch.mock.calls[0][0].pathname).toBe("/pubsongs/v2/get_other_list_file_nofilt");
 });
 it("requests official KG/WY public list and KG new songs",async()=>{
  const replies=[{status:1,error_code:0,data:{special_list:[]}},{code:200,playlists:[]},{status:1,error_code:0,data:[]}];
  const fetch=vi.fn(async (_url:URL,_options:RequestInit)=>new Response(JSON.stringify(replies.shift()),{status:200}));vi.stubGlobal("fetch",fetch);
  await nativePublicPlaylistList("kg","11292",2,5);await nativePublicPlaylistList("wy","华语",2,5);await nativeKgPublicNewSongs();
  expect(fetch.mock.calls.map(([url])=>url.pathname)).toEqual(["/v2/special_recommend","/weapi/playlist/list","/musicadservice/container/v1/newsong_publish"]);
 });
 it("routes migrated operations only and retains server and personal-cloud boundaries",()=>{
  const normal=musicApiRouteTicket();
  const proxy=musicApiRouteTicket({apiRouteMode:"proxy",apiRouteRevision:1});
  expect(resolveMusicApiRoute(normal,"kg","suggest")).toBe("direct");
  expect(resolveMusicApiRoute(proxy,"kg","suggest")).toBe("proxy");
  expect(resolveMusicApiRoute(normal,"kg","hotSearch")).toBe("direct");
  expect(resolveMusicApiRoute(proxy,"kg","hotSearch")).toBe("proxy");
  expect(resolveMusicApiRoute(normal,"wy","hotSearch")).toBe("legacy");
  expect(resolveMusicApiRoute(normal,"kg","hotRank")).toBe("legacy");
  expect(resolveMusicApiRoute(normal,"wy","songSearch")).toBe("direct-with-search-fallback");
  expect(resolveMusicApiRoute(proxy,"wy","songSearch")).toBe("proxy");
  expect(resolveMusicApiRoute(proxy,"kg","songSearch",true)).toBe("direct");
  expect(resolveMusicApiRoute(normal,"qq","songSearch")).toBe("direct-with-search-fallback");
  expect(resolveMusicApiRoute(normal,"kg-lite","songSearch")).toBe("direct-with-search-fallback");
  expect(resolveMusicApiRoute(normal,"kg","comments")).toBe("direct");
  expect(resolveMusicApiRoute(normal,"kg-lite","comments")).toBe("direct");
  expect(resolveMusicApiRoute(normal,"qq","lyrics")).toBe("direct");
  expect(resolveMusicApiRoute(normal,"wy","qualityInfo")).toBe("direct");
  expect(protocolMusicSource("kg-lite","comments")).toBe("kg");
  expect(protocolMusicSource("kg-lite","lyrics")).toBe("kg");
  expect(protocolMusicSource("kg-lite","songSearch")).toBe("kg-lite");
  expect(protocolMusicSource("kg-lite","qualityInfo")).toBe("kg-lite");
  expect(resolveMusicApiRouteDecision(normal,"kg-lite","comments")).toMatchObject({protocolSource:"kg",route:"direct",allowFallback:false,cacheNamespace:"kg-lite|kg|direct|direct|0"});
  expect(resolveMusicApiRoute(proxy,"qq","match")).toBe("direct");
  expect(resolveMusicApiRoute(proxy,"kg","personalCloud")).toBe("direct");
  expect(resolveMusicApiRoute(proxy,"wy","match")).toBe("direct");
  expect(resolveMusicApiRoute(proxy,"kg","playbackLink")).toBe("server");
  expect(resolveMusicApiRoute(normal,"qq","downloadLink")).toBe("server");
  expect(routeCacheSuffix(normal)).not.toBe(routeCacheSuffix(proxy));
  expect(routeCacheSuffix(normal)).not.toBe(routeCacheSuffix(musicApiRouteTicket({apiRouteMode:"direct",apiRouteRevision:2})));
  expect([401,403,429,400].every(status=>!canFallbackSearch({status}))).toBe(true);
  expect(canFallbackSearch({status:502})).toBe(true);
  expect(canFallbackSearch(new Error("unknown business error"))).toBe(false);
  for(const operation of ["playlistDetail","playlistTracks","playlistList","home"] as const){for(const source of ["kg","wy"]){expect(resolveMusicApiRoute(normal,source,operation)).toBe("direct");expect(resolveMusicApiRoute(proxy,source,operation)).toBe("proxy");}expect(resolveMusicApiRoute(normal,"kw",operation)).toBe("legacy");}
  for (const source of ["wy","qq"]) {
    expect(resolveMusicApiRoute(normal,source,"metadata")).toBe("direct");
    expect(resolveMusicApiRoute(proxy,source,"metadata")).toBe("proxy");
  }
  expect(resolveMusicApiRoute(normal,"kg","metadata")).toBe("legacy");
  expect(resolveMusicApiRoute(normal,"kg-lite","metadata")).toBe("legacy");
  expect(resolveMusicApiRoute(normal,"kg","metadataAux")).toBe("direct");
  expect(resolveMusicApiRoute(proxy,"kg","metadataAux")).toBe("proxy");
  expect(resolveMusicApiRoute(normal,"kw","metadataAux")).toBe("legacy");
  for (const source of ["kg","wy"] as const) {
    for (const operation of ["playlistSearch","playlistCategories"] as const) {
      expect(resolveMusicApiRoute(normal,source,operation)).toBe("direct");
      expect(resolveMusicApiRoute(proxy,source,operation)).toBe("proxy");
      expect(resolveMusicApiRouteDecision(normal,source,operation).allowFallback).toBe(false);
    }
  }
  for(const op of ["playlistSearch","playlistTracks","playlistList","playlistCategories"] as const){expect(resolveMusicApiRoute(normal,"qq",op)).toBe("direct");expect(resolveMusicApiRoute(proxy,"qq",op)).toBe("proxy");expect(resolveMusicApiRoute(normal,"kw",op)).toBe("legacy");}
  expect(()=>requireMusicApiRouteCurrent(normal,{mode:"direct",revision:0})).not.toThrow();
  expect(()=>requireMusicApiRouteCurrent(normal,{mode:"direct",revision:1})).toThrow("音乐接口路由已切换");
  expect(()=>requireMusicApiRouteCurrent(normal,proxy)).toThrow("音乐接口路由已切换");
  for (const mode of ["direct", "proxy"] as const) {
    for (const operation of ["metadata", "playlist", "playlistSearch", "playlistCategories", "hotRank", "artist", "album", "home", "songSearch"] as const) {
      expect(resolveMusicApiRoute({mode,revision:1},"kw",operation)).toBe("legacy");
    }
  }
  expect(canFallbackSearch({name:"AbortError"})).toBe(false);
  expect(parseKgSuggest({status:1,error_code:0,data:{lists:[{SongName:"晴天"}]}})).toEqual(["晴天"]);
 });
 it("routes verified public artist and album operations and validates response identities",async()=>{
  const id="0024bjiL2aocxT", singer="0025NhlN2yWrP4";
  const mock=vi.fn(async(url:string,options?:RequestInit)=>{
    const u=new URL(url);
    if(u.hostname==="gateway.kugou.com"){
      if(u.pathname==="/kmr/v3/author")return new Response(JSON.stringify({status:1,error_code:0,data:{author_id:"3520",author_name:"test"}}));
      return new Response(JSON.stringify({status:1,error_code:0,data:[{album_id:"179652761"}]}));
    }
    if(u.hostname.includes("163.com"))return new Response(JSON.stringify({code:200,album:{id:403900711},songs:[]}));
    const req=JSON.parse(String(options?.body)).req_0;
    let data:any;
    if(req.method==="DoSearchForQQMusicMobile")data={meta:{sum:1,nextpage:-1},body:{singer:[{singerMID:singer,singerName:"test",songNum:1}]}};
    else if(req.method==="GetHomepageHeader")data={Status:0,Info:{Singer:{SingerMid:singer,Name:"test"},BaseInfo:{Avatar:""}}};
    else if(req.method==="GetHomepageTabDetail")data={TabID:req.param.TabID,HasMore:0,SongTab:{List:[{mid:"song-mid"}]},AlbumTab:{AlbumList:[{albumMid:id,albumName:"test",totalNum:1}]}};
    else if(req.method==="GetAlbumDetail")data={basicInfo:{albumMid:id,albumID:60671,albumName:"test",recordNum:1},singer:{singerList:[]}};
    else if(req.method==="GetAlbumSongList")data={albumMid:id,totalNum:1,songList:[{songInfo:{mid:"song-mid"}}]};
    else throw Error("unexpected request");
    return new Response(JSON.stringify({code:0,req_0:{code:0,data}}));
  });
  vi.stubGlobal("fetch",mock);
  saveQqQimei("q16","q36");saveQqSession("uid","sid");
  expect(await nativePublicArtistRead("kg","artist/detail",{id:"3520"})).toMatchObject({data:{author_id:"3520"}});
  await expect(nativePublicArtistRead("kg","album/detail",{id:"42"})).rejects.toThrow();
  expect(await nativePublicArtistRead("wy","album",{id:"403900711"})).toMatchObject({album:{id:403900711}});
  expect(await nativeQqPublicArtistRead("search/search_by_type",{keyword:"test",search_type:1})).toMatchObject({data:{singer:[{mid:singer}],total_num:1}});
  expect(await nativeQqPublicArtistRead("singer/"+singer+"/info",{})).toMatchObject({data:{singer:{mid:singer}}});
  expect(await nativeQqPublicArtistRead("singer/"+singer+"/tabs/composer",{num:3})).toMatchObject({data:{song_tab:{songs:[{mid:"song-mid"}]},has_more:false}});
  expect(await nativeQqPublicArtistRead("singer/"+singer+"/tabs/album",{num:3})).toMatchObject({data:{album_tab:{albums:[{mid:id}]}}});
  expect(await nativeQqPublicArtistRead("album/"+id+"/songs",{num:3})).toMatchObject({data:{total_num:1,song_list:[{mid:"song-mid"}]}});
  await expect(nativeQqPublicArtistRead("album/invalidmid/songs",{num:3})).rejects.toThrow();
  expect(await nativeQqPublicArtistRead("album/60671/detail",{})).toMatchObject({data:{album:{mid:"60671",albumMid:id,albumID:60671}}});
  expect(await nativeQqPublicArtistRead("album/60671/songs",{num:3})).toMatchObject({data:{total_num:1,song_list:[{mid:"song-mid"}]}});
  await expect(nativeQqPublicArtistRead("album/60672/songs",{num:3})).rejects.toThrow();
  for(const source of ["kg","wy","qq"])for(const op of ["artist","album"] as const){
    expect(resolveMusicApiRoute({mode:"direct",revision:0},source,op)).toBe("direct");
    expect(resolveMusicApiRoute({mode:"proxy",revision:0},source,op)).toBe("proxy");
  }
 });
 it("requires personal session for cloud list",async()=>{
  const fetch=vi.fn();vi.stubGlobal("fetch",fetch);
  await expect(nativeCloudRequest("kg","/user/cloud",{page:1,pagesize:10},"")).rejects.toThrow();
  await expect(nativeCloudRequest("wy","/user/cloud",{limit:10,offset:0},"")).rejects.toThrow();
  expect(fetch).not.toHaveBeenCalled();
 });
 it("decrypts QQ QRC custom 3DES vector and rejects invalid lengths",()=>{
  const hex="EE7BEFB746F93831D42DCDF2E21F0D5D924943E250C9B32F6D731CE7C8A4CD01ECA6EB73C8A868B2B0D55993D353DC65E414447F971EB3E8D481632AF23AD36192C8CEC8CA08B485";
  expect(decryptQrcHex(hex)).toBe('<QrcInfos><Lyric_1 LyricContent="[0,1000]稻(0,500)香(500,500)"/></QrcInfos>');
  expect(decryptQrcHex(" ")).toBe("");
  expect(()=>decryptQrcHex("ABCD")).toThrow();
 });
 it("maps QQ native comments and threads with pagination cursor",()=>{
  const page=mapQqNativeCommentPage({
   TotalCmNum:42,
   CommentList:{
    HasMore:1,
    Comments:[{
     CmId:"c1",
     Content:"很好听",
     PubTime:1700000000,
     PraiseNum:99,
     Avatar:"http://q.qlogo.cn/1",
     Nick:"听众A",
     EncryptUin:"u1",
     ReplyCnt:3,
     SeqNo:"100",
    }],
   },
  });
  expect(page.total).toBe(42);
  expect(page.hasMore).toBe(true);
  expect(page.cursor).toBe("100");
  expect(page.items[0]).toMatchObject({id:"c1",author:"听众A",replyCount:3});

  const thread=mapQqNativeCommentPage({
   CommentList:{
    HasMore:0,
    Total:1,
    Comments:[{
     CmId:"r1",
     Content:"同意",
     PubTime:1700000100,
     PraiseNum:5,
     Nick:"听众B",
     EncryptUin:"u2",
     SeqNo:"200",
     RepliedComments:[{Nick:"听众A",EncryptUin:"u1"}],
    }],
   },
  },undefined,true);
  expect(thread.total).toBe(1);
  expect(thread.hasMore).toBe(false);
  expect(thread.items[0]).toMatchObject({id:"r1",replyTo:"听众A"});
 });
 it("merges dynamic download quality options with valid MusicQualityOption kinds",async()=>{
  const qqParsed=parseDynamicQualityOption("qq:ogg_320",{label:"OGG 320K"});
  const wyParsed=parseDynamicQualityOption("wy-level:vivid",{label:"臻音全景声"});
  expect(qqParsed).toMatchObject({kind:"ms",source:"qq",quality:"ogg_320"});
  expect(wyParsed).toMatchObject({kind:"wy-level",source:"wy",level:"vivid"});
  vi.stubGlobal("window",{
   electronAPI:{
    getDownloadSongQualities:async({source}: {source: string})=>({
     qualities:source==="qq"
      ?[{quality:"ogg_320",exists:true,size:10485760}]
      :[{quality:"vivid",exists:true,size:20971520}],
    }),
   },
  });
  const qqOpts=await queryDownloadQualityOptions([{id:"m1",source:"qq",name:"n",singer:"s"} as any],[]);
  expect(qqOpts[0]).toMatchObject({key:"qq:ogg_320",kind:"ms",quality:"ogg_320",enabled:true});
  const wyOpts=await queryDownloadQualityOptions([{id:"1",source:"wy",name:"n",singer:"s"} as any],[]);
  expect(wyOpts[0]).toMatchObject({key:"wy-level:vivid",kind:"wy-level",level:"vivid",enabled:true});
 });
 it("queries KG/KL privilege endpoint with full 12 qualities and merges extended tiers",async()=>{
  const fetchMock=vi.fn(async()=>new Response(JSON.stringify({
   status:1,
   error_code:0,
   data:[{relate_goods:[
    {quality:"128",info:{filesize:3576668,bitrate:128,extname:"mp3"}},
    {quality:"viper_clear",info:{filesize:99849591,bitrate:3574,extname:""}},
    {quality:"viper_tape",info:{filesize:8940938,bitrate:320,extname:""}},
   ]}],
  }),{status:200}));
  vi.stubGlobal("fetch",fetchMock);
  const res=await nativeKgDownloadQualities("8909e1809908cd8e3bf6cf85d98b93f0");
  const reqBody=JSON.parse(String((fetchMock.mock.calls[0] as any[])[1]?.body));
  expect(reqBody.qualities).toEqual(["128","320","flac","high","viper_atmos","viper_clear","viper_tape","viper_hifi","dolby","multichannel","acappella","super"]);
  expect(res.map(x=>x.quality)).toEqual(["128","viper_clear","viper_tape"]);
 });
 it("captures sanitized HTTP 200 response body when playlist structure validation fails",async()=>{
  const rows:ClientLogEvent[]=[];
  setDiagnosticSink({scope:()=>"guest",write:(_scope,row)=>rows.push(row)});
  setAppLogFileOptionsForTest({disabled:true});
  const body=JSON.stringify({status:1,error_code:0,msg:"special_list removed",token:"tk_secret",data:{special_list:null}});
  vi.stubGlobal("fetch",vi.fn(async()=>new Response(body,{status:200,headers:{"content-type":"application/json"}})));
  let caught:any;
  try{await nativePublicPlaylistList("kg","0",1,30);}catch(e){caught=e;}
  expect(caught?.message).toBe("歌单推荐分页响应未确认");
  expect(caught?.responseBody).toContain("special_list removed");
  expect(caught?.responseBody).not.toContain("tk_secret");
  expect(Object.keys(caught)).not.toContain("responseBody");
  recordAppLog({level:"ERROR",process:"main",event:"main_ipc_error",message:`[IPC music:top-playlists] Error: ${caught.message}`,error:caught,ipcChannel:"music:top-playlists"});
  const crash=rows.find(row=>row.eventName==="main_ipc_error");
  expect(crash).toBeTruthy();
  const payload=JSON.parse(crash!.payloadJson);
  expect(payload.response_body).toContain("special_list removed");
  expect(payload.response_body).not.toContain("tk_secret");
  expect(payload.ipcChannel).toBe("music:top-playlists");
  expect(Buffer.byteLength(payload.response_body,"utf8")).toBeLessThanOrEqual(8192);
 });
 it("captures and bounds business-code failure response body",async()=>{
  const rows:ClientLogEvent[]=[];
  setDiagnosticSink({scope:()=>"guest",write:(_scope,row)=>rows.push(row)});
  setAppLogFileOptionsForTest({disabled:true});
  const body=JSON.stringify({status:0,error_code:20017,msg:"risk control",cookie:"MUSIC_U=abc",detail:"x".repeat(12000)});
  vi.stubGlobal("fetch",vi.fn(async()=>new Response(body,{status:200,headers:{"content-type":"application/json"}})));
  let caught:any;
  try{await nativePublicPlaylistList("kg","0",1,30);}catch(e){caught=e;}
  expect(caught?.message).toContain("酷狗请求失败");
  expect(caught?.responseBody).toContain("20017");
  expect(caught?.responseBody).not.toContain("MUSIC_U=abc");
  expect(Buffer.byteLength(caught.responseBody,"utf8")).toBeLessThanOrEqual(8192);
  recordAppLog({level:"ERROR",process:"main",event:"main_ipc_error",message:`[IPC music:top-playlists] Error: ${caught.message}`,error:caught,ipcChannel:"music:top-playlists"});
  const crash=rows.find(row=>row.eventName==="main_ipc_error");
  const payload=JSON.parse(crash!.payloadJson);
  expect(payload.response_body).toContain("20017");
  expect(payload.response_body).not.toContain("MUSIC_U=abc");
  expect(Buffer.byteLength(payload.response_body,"utf8")).toBeLessThanOrEqual(8192);
 });
});
