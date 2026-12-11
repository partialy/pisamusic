import type { Router, RouteLocationRaw } from "vue-router";
import { useThemeStore } from "@/store/theme";
import { useCommonStore } from "@/store/commonStore";
import { useUserStore } from "@/store/user";
import { useRedemptionDialog } from "@/composables/useRedemptionDialog";
import { useAppShareDialog } from "@/composables/useAppShareDialog";
import { useAccountLoginDialog } from "@/composables/useAccountLoginDialog";
import { useFeedbackDialog } from "@/composables/useFeedbackDialog";
import { openSharedMediaDetail } from "@/share/mediaDetailRoute";
import { useRuntimeConfigStore } from "@/store/runtimeConfig";
import { usePlaybackCommands } from "@/listenTogether/playbackCommands";
import { useListenTogetherStore } from "@/store/listenTogether";
import { useActionDialogs } from "./actionDialogs";
import { buildAction } from "./protocol";
import { ActionDispatcher, parseAction, supportsPlatform, ProtocolError, type ActionResult, type Operation } from "./protocol";

const pageRoutes: Record<string, RouteLocationRaw> = {
  discover: "/discover", settings: "/setting",
  announcements: {path:"/setting",query:{tab:"announcements"}},
  downloads: "/local-download", favorites: "/favorite",
  about: "/about", download_settings: {path:"/setting",query:{tab:"download"}},
  search: "/search", library: "/mine", local_music: "/local-download",
  credential_contribution: "/credential-contribution",
};
const supported: ReadonlySet<Operation> = new Set(["open_page","open_dialog","open_url","copy_text","show_message","open_login","share_app","check_update","join_room","open_share","set_theme","search","open_playlist","playback_control"]);

export function supportsDesktopAction(uri:string):boolean {
  try {
    const a=parseAction(uri);
    if(!supported.has(a.operation)||!supportsPlatform(a,"desktop"))return false;
    if(a.operation==="open_page")return ["player","profile","login","redemption"].includes(a.params.page)||Object.prototype.hasOwnProperty.call(pageRoutes,a.params.page);
    if(a.operation==="open_dialog")return ["feedback","sleep_timer","link_import","theme"].includes(a.params.dialog);
    return true;
  }catch{return false;}
}

/** Renderer-only entry point; never expose directly to arbitrary webviews. */
export async function executeDesktopAction(uri:string,router:Router,options?:{menuKey?:string}):Promise<ActionResult>{
  const dispatcher=new ActionDispatcher("desktop");
  const push=async(target:RouteLocationRaw)=>{if(router.resolve(target).fullPath!==router.currentRoute.value.fullPath&&await router.push(target))throw new ProtocolError("EXECUTION_FAILED","页面打开失败");};
  const login=()=>{useAccountLoginDialog().openAccountLogin();};
  dispatcher.register("open_page",async action=>{
    if(action.operation!=="open_page")return;
    const page=action.params.page;
    if(page==="redemption"){useRedemptionDialog().openRedemptionDialog();return;}
    if(page==="player"){useCommonStore().openPlayer();return;}
    if(page==="login"){login();return;}
    if(page==="profile"){if(useUserStore().isLogin)await push("/user/profile");else login();return;}
    const target=pageRoutes[page];
    if(!target)throw new ProtocolError("UNSUPPORTED_PLATFORM","当前平台不支持该页面");
    await push(target);
  });
  dispatcher.register("open_dialog",action=>{
    if(action.operation!=="open_dialog")return;
    const dialogs=useActionDialogs();
    switch(action.params.dialog){
      case "feedback":useFeedbackDialog().openFeedbackDialog("bug");break;
      case "sleep_timer":dialogs.openSleepTimer();break;
      case "link_import":dialogs.openLinkImport();break;
      case "theme":dialogs.openTheme();break;
    }
  });
  dispatcher.register("open_url",async action=>{
    if(action.operation!=="open_url")return;
    const {url,mode,title}=action.params;
    // 侧栏和宫格的内嵌网页沿用主界面路由；仅显式浏览器模式交给窗口动作。
    if(options?.menuKey&&mode!=="browser"){
      await push({path:"/web",query:{url,title:title||"PisaMusic",menuKey:options.menuKey}});return;
    }
    if(!await window.electronAPI.executeWindowAction(buildAction("open_url",action.params)))
      throw new ProtocolError("EXECUTION_FAILED","网页打开失败");
  });
  dispatcher.register("search",async action=>{
    if(action.operation!=="search")return;
    const runtime=useRuntimeConfigStore();
    const source=action.params.source;
    if(source&&!runtime.can(source,"search"))throw new ProtocolError("PERMISSION_DENIED","当前音源未开启该能力");
    let tab:string|undefined=source;
    if(source==="kw"){
      const routes=runtime.kuwoRoutes();
      if(!routes.legacySearch&&!routes.musicServiceSearch)throw new ProtocolError("PERMISSION_DENIED","当前音源不可搜索");
      tab=routes.legacySearch?"kw":"kw:ms";
    }
    await push({path:"/search",query:{key:action.params.keyword,tab,actionSearch:String(Date.now())}});
  });
  dispatcher.register("open_playlist",async action=>{
    if(action.operation!=="open_playlist")return;
    const {source,id}=action.params;
    const runtime=useRuntimeConfigStore();
    if(!runtime.can(source,source==="kg"||source==="wy"?"playlist":"playlistTracks"))throw new ProtocolError("PERMISSION_DENIED","当前音源不支持歌单详情");
    await push({path:"/playlist/detail",query:{id,origin:source}});
  });
  dispatcher.register("playback_control",action=>{
    if(action.operation!=="playback_control")return;
    const room=useListenTogetherStore();
    if(room.enabled&&(!room.socketConnected||!room.canControl))throw new ProtocolError("PERMISSION_DENIED","当前一起听房间无法控制播放");
    const playback=usePlaybackCommands();
    switch(action.params.command){
      case "play":playback.setPlaying(true);break;
      case "pause":playback.setPlaying(false);break;
      case "toggle":playback.togglePlayPause();break;
      case "next":playback.next();break;
      case "previous":playback.prev();break;
    }
  });
  dispatcher.register("copy_text",async action=>{
    if(action.operation!=="copy_text")return;
    await navigator.clipboard.writeText(action.params.text);window.$message?.success("已复制");
  });
  dispatcher.register("show_message",action=>{
    if(action.operation!=="show_message")return;
    window.$message?.[action.params.type](action.params.text);
  });
  dispatcher.register("open_login",login);
  dispatcher.register("share_app",()=>{useAppShareDialog().openAppShare();});
  dispatcher.register("check_update",()=>push({path:"/setting",query:{tab:"about",autoCheckUpdate:String(Date.now())}}));
  dispatcher.register("join_room",async action=>{
    if(action.operation!=="join_room")return;
    if(!await window.electronAPI.executeWindowAction(buildAction("join_room",action.params)))throw new ProtocolError("EXECUTION_FAILED","加入房间失败");
  });
  dispatcher.register("set_theme",async action=>{
    if(action.operation==="set_theme")await useThemeStore().setMode(action.params.theme);
  });
  dispatcher.register("open_share",async action=>{
    if(action.operation!=="open_share")return;
    openSharedMediaDetail(router,action.params.uuid);
  });
  return dispatcher.execute(uri);
}
