import { buildAction, parseBinding, type ActionBinding, type ActionParams } from "./protocol";

type Raw=Record<string,unknown>;
function record(raw:unknown):Raw {
  if(!raw||typeof raw!=="object"||Array.isArray(raw))throw new Error("Expected object");
  return raw as Raw;
}
function string(raw:unknown):string {
  if(typeof raw!=="string"||!raw.trim())throw new Error("Expected non-empty string");
  return raw;
}
function bind(uri:string):ActionBinding{return parseBinding({default:uri});}
function externalLink(raw:unknown):string{
  const u=new URL(string(raw));
  if(u.protocol!=="pisamusic:"||u.hostname!=="scan"||u.username||u.password||u.port||!["","/"].includes(u.pathname)||u.hash)
    throw new Error("Unknown external action protocol");
  const type=u.searchParams.get("type");
  if(type==="listen-together-join"){
    const id=u.searchParams.get("roomId")??"";
    if(!/^\d{4,8}$/.test(id)||u.searchParams.getAll("roomId").length!==1)throw new Error("Invalid room ID");
    return buildAction("join_room",{room_id:id});
  }
  if(type==="music-share"){
    const uuid=u.searchParams.get("uuid")??"";
    if(!/^[0-9a-fA-F-]{32,40}$/.test(uuid)||u.searchParams.getAll("uuid").length!==1)throw new Error("Invalid share ID");
    return buildAction("open_share",{uuid});
  }
  throw new Error("Unsupported external action protocol");
}
/** Only for the one-time database migration. Never call this from the new API validator. */
export function migrateAnnouncementAction(raw:unknown):ActionBinding|null{
  if(raw==null)return null;
  const a=record(raw);
  if("default" in a)return parseBinding(a);
  switch(a.type){
    case "none":return null;
    case "copy":return bind(buildAction("copy_text",{text:string(a.value)}));
    case "page":return bind(buildAction("open_page",{page:string(a.page) as ActionParams<"open_page">["page"]}));
    case "url":return bind(buildAction("open_url",{url:string(a.url),mode:a.openMode==="browser"?"browser":a.showHeaderBar===false?"no_header":"header",...(typeof a.label==="string"&&a.label?{title:a.label}:{})}));
    case "protocol":return bind(externalLink(a.value));
    default:throw new Error("Unknown announcement action");
  }
}
export function migrateAnnouncementGoto(raw:unknown,legacyUrl:unknown):ActionBinding|null{
  if(raw!=null)return migrateAnnouncementAction(raw);
  if(typeof legacyUrl!=="string"||!legacyUrl.trim())return null;
  if(legacyUrl.startsWith("pisamusic:"))return bind(externalLink(legacyUrl));
  return parseBinding({default:buildAction("open_url",{url:legacyUrl,mode:"header"}),overrides:{android:buildAction("open_url",{url:legacyUrl,mode:"browser"})}});
}
export function migrateSidebarItem(raw:unknown):Raw{
  const item=record(raw);
  const {openType,url,actionKey,...rest}=item;
  if(item.action!=null)return {...rest,action:parseBinding(item.action)};
  let action:string;
  if(openType==="app_action"){
    const key=string(actionKey);
    switch(key){
      case "check_update":case "share_app":case "scan":action=buildAction(key,{});break;
      case "login":action=buildAction("open_login",{});break;
      case "feedback":action=buildAction("open_dialog",{dialog:"feedback"});break;
      default:action=buildAction("open_page",{page:key as ActionParams<"open_page">["page"]});
    }
  }else if(openType===undefined||openType==="web"||openType==="fullscreen_web"){
    action=buildAction("open_url",{mode:openType==="fullscreen_web"?"no_header":"header",url:string(url),...(typeof item.name==="string"&&item.name?{title:item.name}:{})});
  }else throw new Error("Unknown sidebar open type");
  return {...rest,action:bind(action)};
}
export function migrateSidebarConfig(raw:unknown):Raw{
  const config=record(raw);
  const section=(value:unknown):Raw=>{
    const s=record(value);
    if(!Array.isArray(s.items))throw new Error("Invalid menu items");
    return {...s,items:s.items.map((raw,index)=>{
      try{return migrateSidebarItem(raw);}
      catch(error){const item=raw&&typeof raw==="object"?raw as Raw:{};const name=typeof item.name==="string"?item.name:"第 "+(index+1)+" 项";throw new Error("侧栏菜单「"+name+"」迁移失败："+(error instanceof Error?error.message:"动作配置无效"),{cause:error});}
    })};
  };
  return {...config,
    ...(Array.isArray(config.listSections)?{listSections:config.listSections.map(section)}:{}),
    ...(config.listSection?{listSection:section(config.listSection)}:{}),
    ...(config.gridSection?{gridSection:section(config.gridSection)}:{})
  };
}
export function migrateAnnouncementContent(raw:unknown):Raw{
  const c=record(raw);
  if(!Array.isArray(c.blocks)||![1,2].includes(Number(c.schemaVersion)))throw new Error("Unsupported announcement content");
  return {...c,schemaVersion:2,blocks:c.blocks.map(value=>{
    const b=record(value);
    if(b.type!=="highlight")return b;
    const a=b.action;
    const label=a && typeof a==="object" && "label" in a && typeof a.label==="string" ? a.label : undefined;
    return {...b,...(label ? {actionLabel:label}:{}),action:migrateAnnouncementAction(a)};
  })};
}
