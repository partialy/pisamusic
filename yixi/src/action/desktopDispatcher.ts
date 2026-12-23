import type { Router } from "vue-router";
import { useThemeStore } from "@/store/theme";
import { useAccountLoginDialog } from "@/composables/useAccountLoginDialog";
import { useAppShareDialog } from "@/composables/useAppShareDialog";
import { useSettingsDialog } from "@/composables/useSettingsDialog";
import { openSharedMediaDetail } from "@/share/mediaDetailRoute";
import { useRuntimeConfigStore } from "@/store/runtimeConfig";
import { usePlaybackCommands } from "@/listenTogether/playbackCommands";
import { useListenTogetherStore } from "@/store/listenTogether";
import { isDesktopActionSupportedUri } from "./desktopActionRegistry";
import { executeAppeal20028Action } from "./appeal20028Handler";
import { executeDialogAction } from "./dialogActionRouter";
import { executePageAction, pushDesktopRoute } from "./pageActionRouter";
import { executeSettingAction } from "./settingActionRouter";
import { buildAction } from "./protocol";
import { ActionDispatcher, ProtocolError, type ActionResult } from "./protocol";
import type { NotificationActionState } from "@/types/notification";
import electronAPI from "@/utils/electron";

export type DesktopActionExecutionOptions = {
  menuKey?: string;
  notificationId?: string;
  onActionStateChanged?: (state: NotificationActionState) => void;
};

export function supportsDesktopAction(uri: string): boolean {
  return isDesktopActionSupportedUri(uri);
}

/** Renderer-only entry point; never expose directly to arbitrary webviews. */
export async function executeDesktopAction(
  uri: string,
  router: Router,
  options?: DesktopActionExecutionOptions,
): Promise<ActionResult> {
  const dispatcher = new ActionDispatcher("desktop");
  const push = (target: Parameters<typeof pushDesktopRoute>[1]) => pushDesktopRoute(router, target);
  const login = () => { useAccountLoginDialog().openAccountLogin(); };
  dispatcher.register("open_page", async (action) => {
    if (action.operation !== "open_page") return;
    await executePageAction(router, action.params);
  });
  dispatcher.register("open_setting", async (action) => {
    if (action.operation !== "open_setting") return;
    await executeSettingAction(router, action.params);
  });
  dispatcher.register("open_faq", async (action) => {
    if (action.operation !== "open_faq") return;
    await push({ path: "/discover", query: { tab: "faq", qaId: action.params.id } });
  });
  dispatcher.register("open_dialog", async (action) => {
    if (action.operation !== "open_dialog") return;
    await executeDialogAction(router, action.params);
  });
  dispatcher.register("open_url",async action=>{
    if(action.operation!=="open_url")return;
    const {url,mode,title}=action.params;
    // 侧栏和宫格的内嵌网页沿用主界面路由；仅显式浏览器模式交给窗口动作。
    if(options?.menuKey&&mode!=="browser"){
      await push({path:"/web",query:{url,title:title||"PisaMusic",menuKey:options.menuKey}});return;
    }
    if(!await electronAPI.executeWindowAction(buildAction("open_url",action.params)))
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
  dispatcher.register("check_update",()=>{useSettingsDialog().openSettingsDialog({group:"about",autoCheckUpdate:String(Date.now())});});
  dispatcher.register("join_room",async action=>{
    if(action.operation!=="join_room")return;
    if(!await electronAPI.executeWindowAction(buildAction("join_room",action.params)))throw new ProtocolError("EXECUTION_FAILED","加入房间失败");
  });
  dispatcher.register("set_theme",async action=>{
    if(action.operation==="set_theme")await useThemeStore().setMode(action.params.theme);
  });
  dispatcher.register("open_share",async action=>{
    if(action.operation!=="open_share")return;
    openSharedMediaDetail(router,action.params.uuid);
  });
  dispatcher.register("appeal_20028", async (action) => {
    if (action.operation !== "appeal_20028") return;
    await executeAppeal20028Action(action.params, {
      notificationId: options?.notificationId,
      onActionStateChanged: options?.onActionStateChanged,
    });
  });
  return dispatcher.execute(uri);
}
