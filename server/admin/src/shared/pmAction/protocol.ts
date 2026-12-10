// Generated from shared/pm-action/schema.json; do not edit generated copies.
export const schema = {
  "schemaVersion": 1,
  "maxBytes": 65536,
  "actions": {
    "open_page": {
      "label": "打开页面",
      "params": {
        "page": {
          "type": "enum",
          "required": true,
          "options": {
            "player": "播放页面",
            "discover": "发现页面",
            "settings": "设置",
            "announcements": "系统公告",
            "profile": "个人资料",
            "downloads": "下载管理",
            "favorites": "我的收藏",
            "about": "关于",
            "data_management": "数据管理",
            "download_settings": "下载设置",
            "playback_settings": "播放设置",
            "login": "登录",
            "search": "搜索",
            "library": "我的音乐",
            "local_music": "本地音乐",
            "playlist_management": "歌单管理",
            "third_party_accounts": "第三方账号",
            "credential_contribution": "萤火计划",
            "redemption": "兑换码中心"
          },
          "label": "页面",
          "placeholder": "请选择页面"
        }
      },
      "platforms": [
        "android",
        "desktop"
      ],
      "requiresUserGesture": true,
      "optionPlatforms": {
        "page": {
          "data_management": [
            "android"
          ],
          "playback_settings": [
            "android"
          ],
          "playlist_management": [
            "android"
          ],
          "third_party_accounts": [
            "android"
          ],
          "credential_contribution": [
            "android",
            "desktop"
          ],
          "redemption": [
            "android",
            "desktop"
          ],
          "library": [
            "desktop"
          ]
        }
      }
    },
    "open_dialog": {
      "label": "打开弹窗",
      "params": {
        "dialog": {
          "type": "enum",
          "required": true,
          "options": {
            "sleep_timer": "定时关闭",
            "link_import": "链接导入",
            "theme": "主题",
            "feedback": "意见反馈"
          },
          "label": "弹窗",
          "placeholder": "请选择弹窗"
        }
      },
      "platforms": [
        "android",
        "desktop"
      ],
      "requiresUserGesture": true,
      "optionPlatforms": {
        "dialog": {
          "sleep_timer": [
            "android",
            "desktop"
          ],
          "link_import": [
            "android",
            "desktop"
          ],
          "theme": [
            "android",
            "desktop"
          ]
        }
      }
    },
    "open_url": {
      "label": "打开网页",
      "params": {
        "mode": {
          "type": "enum",
          "required": true,
          "options": {
            "header": "带顶栏",
            "no_header": "无顶栏",
            "browser": "浏览器"
          },
          "label": "打开方式",
          "placeholder": "请选择打开方式"
        },
        "url": {
          "type": "web_url",
          "required": true,
          "max": 2048,
          "label": "网页地址",
          "placeholder": "请输入 HTTP 或 HTTPS 网页地址"
        },
        "title": {
          "type": "string",
          "required": false,
          "max": 100,
          "label": "标题",
          "placeholder": "请输入标题"
        }
      },
      "platforms": [
        "android",
        "desktop"
      ],
      "requiresUserGesture": true
    },
    "copy_text": {
      "label": "复制文本",
      "params": {
        "text": {
          "type": "string",
          "required": true,
          "max": 10000,
          "label": "文本",
          "placeholder": "请输入文本"
        }
      },
      "platforms": [
        "android",
        "desktop"
      ],
      "requiresUserGesture": true
    },
    "show_message": {
      "label": "显示消息",
      "params": {
        "type": {
          "type": "enum",
          "required": true,
          "options": {
            "success": "成功",
            "error": "错误",
            "warning": "警告",
            "info": "信息"
          },
          "label": "类型",
          "placeholder": "请选择类型"
        },
        "text": {
          "type": "string",
          "required": true,
          "max": 1000,
          "label": "文本",
          "placeholder": "请输入文本"
        }
      },
      "platforms": [
        "android",
        "desktop"
      ],
      "requiresUserGesture": true
    },
    "open_login": {
      "label": "登录",
      "params": {},
      "platforms": [
        "android",
        "desktop"
      ],
      "requiresUserGesture": true
    },
    "share_app": {
      "label": "分享 App",
      "params": {},
      "platforms": [
        "android",
        "desktop"
      ],
      "requiresUserGesture": true
    },
    "check_update": {
      "label": "检查更新",
      "params": {},
      "platforms": [
        "android",
        "desktop"
      ],
      "requiresUserGesture": true
    },
    "scan": {
      "label": "扫码",
      "params": {},
      "platforms": [
        "android"
      ],
      "requiresUserGesture": true
    },
    "search": {
      "label": "搜索歌曲",
      "params": {
        "keyword": {
          "type": "string",
          "required": true,
          "max": 300,
          "label": "搜索关键词",
          "placeholder": "请输入搜索关键词"
        },
        "source": {
          "type": "enum",
          "required": false,
          "options": {
            "kg": "酷狗音乐",
            "wy": "网易云音乐",
            "kw": "酷我音乐",
            "qq": "QQ 音乐",
            "soda": "汽水音乐",
            "migu": "咪咕音乐",
            "qianqian": "千千音乐",
            "fivesing": "5sing 原创音乐",
            "bilibili": "哔哩哔哩",
            "apple": "Apple Music（苹果音乐）",
            "jamendo": "Jamendo 音乐",
            "joox": "JOOX 音乐"
          },
          "label": "音源",
          "placeholder": "默认使用当前可用音源"
        }
      },
      "platforms": [
        "android",
        "desktop"
      ],
      "requiresUserGesture": true
    },
    "open_playlist": {
      "label": "打开歌单",
      "params": {
        "source": {
          "type": "enum",
          "required": true,
          "options": {
            "kg": "酷狗音乐",
            "wy": "网易云音乐",
            "kw": "酷我音乐",
            "qq": "QQ 音乐",
            "soda": "汽水音乐",
            "migu": "咪咕音乐",
            "qianqian": "千千音乐",
            "fivesing": "5sing 原创音乐",
            "bilibili": "哔哩哔哩",
            "apple": "Apple Music（苹果音乐）",
            "jamendo": "Jamendo 音乐",
            "joox": "JOOX 音乐"
          },
          "label": "音源",
          "placeholder": "请选择音源"
        },
        "id": {
          "type": "string",
          "required": true,
          "max": 512,
          "label": "歌单编号",
          "placeholder": "请输入歌单编号"
        }
      },
      "platforms": [
        "android",
        "desktop"
      ],
      "requiresUserGesture": true
    },
    "playback_control": {
      "label": "播放控制",
      "params": {
        "command": {
          "type": "enum",
          "required": true,
          "options": {
            "play": "播放",
            "pause": "暂停",
            "toggle": "切换播放 / 暂停",
            "next": "下一首",
            "previous": "上一首"
          },
          "label": "播放操作",
          "placeholder": "请选择播放操作"
        }
      },
      "platforms": [
        "android",
        "desktop"
      ],
      "requiresUserGesture": true
    },
    "join_room": {
      "label": "加入一起听",
      "params": {
        "room_id": {
          "type": "string",
          "required": true,
          "max": 128,
          "pattern": "^[0-9]{4,8}$",
          "label": "房间号",
          "placeholder": "请输入房间号"
        }
      },
      "platforms": [
        "android",
        "desktop"
      ],
      "requiresUserGesture": true
    },
    "open_share": {
      "label": "打开分享",
      "params": {
        "uuid": {
          "type": "string",
          "required": true,
          "max": 128,
          "pattern": "^[0-9a-fA-F-]{32,40}$",
          "label": "分享编号",
          "placeholder": "请输入分享编号"
        }
      },
      "platforms": [
        "android",
        "desktop"
      ],
      "requiresUserGesture": true
    },
    "set_theme": {
      "label": "切换主题",
      "params": {
        "theme": {
          "type": "enum",
          "required": true,
          "options": {
            "light": "浅色",
            "dark": "深色",
            "system": "跟随系统"
          },
          "label": "主题模式",
          "placeholder": "请选择主题模式"
        }
      },
      "platforms": [
        "android",
        "desktop"
      ],
      "requiresUserGesture": true
    }
  },
  "errors": [
    "INVALID_PROTOCOL",
    "UNKNOWN_ACTION",
    "INVALID_PARAMS",
    "UNSUPPORTED_PLATFORM",
    "UNTRUSTED_SOURCE",
    "LOGIN_REQUIRED",
    "PERMISSION_DENIED",
    "CONTEXT_UNAVAILABLE",
    "USER_CANCELLED",
    "EXECUTION_FAILED",
    "BUSY",
    "TIMEOUT",
    "HOST_UNAVAILABLE"
  ]
} as const;
export type Operation = keyof typeof schema.actions;
export type Platform = "android" | "desktop";
export type ErrorCode = typeof schema.errors[number];
export type ActionResult = {success:true;code:"SUCCESS"} | {success:false;code:ErrorCode;message:string};
type Param = {label:string;placeholder:string;type:"string"|"enum"|"web_url";required:boolean;max?:number;pattern?:string;options?:Readonly<Record<string,string>>};
type Definition = {label:string;params:Readonly<Record<string,Param>>;platforms:readonly Platform[];requiresUserGesture:boolean;optionPlatforms?:Readonly<Record<string,Readonly<Record<string,readonly Platform[]>>>>};
type Params<O extends Operation> = typeof schema.actions[O]["params"];
type Value<P> = P extends {options:infer T} ? keyof T & string : string;
export type ActionParams<O extends Operation> = { [K in keyof Params<O> as Params<O>[K] extends {required:true}?K:never]:Value<Params<O>[K]> } & { [K in keyof Params<O> as Params<O>[K] extends {required:false}?K:never]?:Value<Params<O>[K]> };
export type Action = { [O in Operation]: {operation:O;params:ActionParams<O>} }[Operation];
export type ActionBinding = {default:string;overrides?:Partial<Record<Platform,string>>};
export class ProtocolError extends Error {
  readonly code:ErrorCode;
  constructor(code:ErrorCode,message:string){super(message);this.code=code;}
}
function fail(code:ErrorCode,message:string):never {throw new ProtocolError(code,message);}
const own=(obj:object,key:string)=>Object.prototype.hasOwnProperty.call(obj,key);
const record=(x:unknown):x is Record<string,unknown>=>!!x&&typeof x==="object"&&!Array.isArray(x);
export const isOperation=(x:string):x is Operation=>own(schema.actions,x);
export function definition(operation:Operation):Definition{return schema.actions[operation];}
/** Human-readable summary; wire keys and enum values remain unchanged. */
export function describeAction(action:Action):string{
  const def=definition(action.operation);
  const details=Object.entries(action.params).map(([key,value])=>{
    const p=def.params[key];return p.label+"："+(p.options?.[value]??value);
  });
  return [def.label,...details].join(" · ");
}
function encode(s:string):string{return encodeURIComponent(s).replace(/[!'()*]/g,c=>"%"+c.charCodeAt(0).toString(16).toUpperCase());}
function decode(s:string):string{try{return decodeURIComponent(s);}catch{return fail("INVALID_PROTOCOL","协议编码无效");}}
function checkSize(s:string){if(new TextEncoder().encode(s).length>schema.maxBytes)fail("INVALID_PROTOCOL","协议长度超过限制");}
function validUrl(value:string):boolean{
  if(!/^https?:\/\/[^/?#]+/i.test(value)||/[\\\u0000-\u0020\u007f]/.test(value))return false;
  try{const u=new URL(value);return (u.protocol==="https:"||u.protocol==="http:")&&!!u.hostname&&!u.username&&!u.password&&!/^https?:\/\/[^/?#]*@/i.test(value);}catch{return false;}
}
function validate(operation:Operation,params:Record<string,unknown>):void{
  const defs=definition(operation).params;
  for(const key of Object.keys(params)){
    if(!own(defs,key))fail("INVALID_PARAMS","存在未知参数");
    const value=params[key], def=defs[key];
    if(typeof value!=="string"||(!value.trim()&&def.required))fail("INVALID_PARAMS","请正确填写「"+def.label+"」");
    if(def.max!==undefined&&Array.from(value).length>def.max)fail("INVALID_PARAMS","「"+def.label+"」不能超过 "+def.max+" 个字符");
    try{encode(value);}catch{fail("INVALID_PARAMS","「"+def.label+"」包含无效字符");}
    if(def.pattern&&!new RegExp(def.pattern).test(value))fail("INVALID_PARAMS","「"+def.label+"」格式无效");
    if(def.type==="enum"&&(!def.options||!own(def.options,value)))fail("INVALID_PARAMS","请选择有效的「"+def.label+"」");
    if(def.type==="web_url"&&!validUrl(value))fail("INVALID_PARAMS","请输入有效的 HTTP 或 HTTPS 网页地址");
  }
  for(const [key,def] of Object.entries(defs))if(def.required&&!own(params,key))fail("INVALID_PARAMS","请填写「"+def.label+"」");
}
export function parseAction(uri:string):Action{
  if(typeof uri!=="string")fail("INVALID_PROTOCOL","动作协议必须为字符串");
  checkSize(uri);
  const match=/^pm:\/\/action\/([a-z][a-z0-9_]*)(?:\?([^#]+))?$/.exec(uri);
  if(!match||match[0]!==uri||/[\s\u0000-\u001f\u007f]/.test(uri))fail("INVALID_PROTOCOL","动作协议格式无效");
  const operation=match[1];
  if(!isOperation(operation))fail("UNKNOWN_ACTION","未知动作");
  const params:Record<string,string>=Object.create(null);
  if(match[2])for(const part of match[2].split("&")){
    const idx=part.indexOf("=");
    if(idx<1)fail("INVALID_PROTOCOL","动作参数无效");
    const key=part.slice(0,idx);
    if(!/^[a-z][a-z0-9_]*$/.test(key)||own(params,key))fail("INVALID_PARAMS","动作参数无效或重复");
    const raw=part.slice(idx+1);
    if(!/^(?:[A-Za-z0-9._~-]|%[0-9A-Fa-f]{2})*$/.test(raw))fail("INVALID_PROTOCOL","动作参数未正确编码");
    params[key]=decode(raw);
  }
  validate(operation,params);
  return {operation,params} as Action;
}
export function buildAction<O extends Operation>(operation:O,params:ActionParams<O>):string{
  if(!isOperation(operation))fail("UNKNOWN_ACTION","未知动作");
  if(!record(params))fail("INVALID_PARAMS","动作参数必须为对象");
  validate(operation,params);
  const query=Object.keys(definition(operation).params).filter(k=>own(params,k)).map(k=>k+"="+encode((params as Record<string,string>)[k])).join("&");
  const uri="pm://action/"+operation+(query?"?"+query:"");
  checkSize(uri);return uri;
}
export function supportsPlatform(action:Action,platform:Platform):boolean{const def=definition(action.operation); if(!def.platforms.includes(platform))return false; for(const [key,value] of Object.entries(action.params)){const choices=def.optionPlatforms?.[key];if(choices&&own(choices,value)&&!choices[value].includes(platform))return false;}return true;}
export function parseBinding(value:unknown):ActionBinding{
  if(!record(value)||Object.keys(value).some(k=>k!=="default"&&k!=="overrides")||typeof value.default!=="string")fail("INVALID_PARAMS","动作配置格式无效");
  const base=parseAction(value.default);
  const out:ActionBinding={default:value.default};
  if(value.overrides!==undefined){
    if(!record(value.overrides))fail("INVALID_PARAMS","平台独立动作配置无效");
    out.overrides={};
    for(const [platform,uri] of Object.entries(value.overrides)){
      if((platform!=="android"&&platform!=="desktop")||typeof uri!=="string")fail("INVALID_PARAMS","平台独立动作格式无效");
      if(!supportsPlatform(parseAction(uri),platform))fail("UNSUPPORTED_PLATFORM","当前平台不支持该独立动作");
      out.overrides[platform]=uri;
    }
  }
  if(!(["android","desktop"] as const).some(p=>supportsPlatform(base,p)))fail("UNSUPPORTED_PLATFORM","默认动作没有可用平台");
  return out;
}
export function selectAction(binding:ActionBinding,platform:Platform):string{return binding.overrides?.[platform]??binding.default;}
export type Handler=(action:Action)=>void|ActionResult|Promise<void|ActionResult>;
export class ActionDispatcher {
  private readonly handlers=new Map<Operation,Handler>();
  private readonly platform:Platform;
  constructor(platform:Platform){this.platform=platform;}
  register(operation:Operation,handler:Handler):void{
    if(this.handlers.has(operation))throw new Error("Duplicate action handler: "+operation);
    this.handlers.set(operation,handler);
  }
  supports(uri:string):boolean{try{const a=parseAction(uri);return supportsPlatform(a,this.platform)&&this.handlers.has(a.operation);}catch{return false;}}
  async execute(uri:string):Promise<ActionResult>{
    try{const a=parseAction(uri);const handler=this.handlers.get(a.operation);
      if(!supportsPlatform(a,this.platform)||!handler)fail("UNSUPPORTED_PLATFORM","当前平台不支持该动作");
      return (await handler(a))??{success:true,code:"SUCCESS"};
    }catch(err){return err instanceof ProtocolError?{success:false,code:err.code,message:err.message}:{success:false,code:"EXECUTION_FAILED",message:"动作执行失败"};}
  }
}
