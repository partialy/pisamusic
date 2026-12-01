import { normalizeTrustedActionOrigins, TRUSTED_ACTION_ORIGINS_ID } from "../shared/pmAction/trustedOrigins";
import {
  DYNAMIC_CONFIG_TYPES,
  isDynamicConfigType,
  readDynamicConfigById,
  type DynamicConfigItem,
  type DynamicConfigType,
} from "../db/dynamicConfigStore";

type ConfigValue = Pick<DynamicConfigItem, "id" | "type" | "content">;
type Validation<T> = { ok: true; value: T } | { ok: false; msg: string };

const DYNAMIC_CONFIG_ID_RE = /^[A-Za-z0-9._-]{1,120}$/;
const GAIN_METHOD_ID = "gain_method";
const GAIN_METHOD_ICONS = ["checkin", "redeem", "contact", "link"];
const DEFAULT_GAIN_METHOD: ConfigValue = {
  id: GAIN_METHOD_ID,
  type: "object_array",
  content: JSON.stringify([
    { title: "签到", icon: "checkin", target: "/checkin", enable: "1" },
    { title: "兑换码", icon: "redeem", target: "/redeem", enable: "1" },
    { title: "联系作者", icon: "contact", target: "/contact", enable: "1" },
  ]),
};

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

export function normalizeDynamicConfigId(value: unknown): Validation<string> {
  const id = typeof value === "string" ? value.trim() : "";
  if (!id) return { ok: false, msg: "id 不能为空" };
  if (!DYNAMIC_CONFIG_ID_RE.test(id)) {
    return { ok: false, msg: "id 仅支持字母、数字、点号、下划线和短横线，长度不能超过 120" };
  }
  return { ok: true, value: id };
}

function normalizeArrayContent(value: string, type: DynamicConfigType, id: string): Validation<string> {
  let items: unknown;
  try {
    items = JSON.parse(value);
  } catch {
    return { ok: false, msg: "数组类型的 content 必须是有效的 JSON" };
  }
  if (!Array.isArray(items)) return { ok: false, msg: "content 必须是 JSON 数组" };
  if (type === "string_array") {
    if (items.some((item) => typeof item !== "string")) {
      return { ok: false, msg: "字符串数组的每一项必须是字符串" };
    }
  } else {
    for (const [index, item] of items.entries()) {
      if (!isRecord(item)) {
        return { ok: false, msg: `第 ${index + 1} 项必须是由非空键和字符串值组成的对象` };
      }
      if (id === GAIN_METHOD_ID) {
        const { title, icon, target } = item;
        const enable = typeof item.enable === "number"
          ? String(item.enable)
          : (item.enable === undefined ? "1" : item.enable);
        if (enable !== "0" && enable !== "1" && enable !== "2") {
          return { ok: false, msg: `第 ${index + 1} 项的 enable 仅支持 0、1、2` };
        }
        if (typeof title !== "string" || !title.trim() || typeof icon !== "string" || !GAIN_METHOD_ICONS.includes(icon)) {
          return { ok: false, msg: `第 ${index + 1} 项需填写 title，icon 支持 checkin、redeem、contact、link` };
        }
        if (typeof target !== "string" || !/^\/(?:[a-z0-9-]+\/)*[a-z0-9-]*$/.test(target)) {
          return { ok: false, msg: `第 ${index + 1} 项的 target 必须是 H5 页面路径` };
        }
        item.enable = enable;
      }
      if (Object.entries(item).some(([key, value]) => !key.trim() || typeof value !== "string")) {
        return { ok: false, msg: `第 ${index + 1} 项必须是由非空键和字符串值组成的对象` };
      }
    }
  }
  return { ok: true, value: JSON.stringify(items) };
}

function normalizeContent(value: unknown, type: DynamicConfigType, id: string): Validation<string> {
  if (typeof value !== "string") return { ok: false, msg: "content 必须是字符串" };
  if (value.length > 50000) return { ok: false, msg: "content 长度不能超过 50000" };
  if (id === TRUSTED_ACTION_ORIGINS_ID) {
    if(type!=="string_array")return {ok:false,msg:"可信动作来源必须使用字符串数组"};
    try { return {ok:true,value:JSON.stringify(normalizeTrustedActionOrigins(JSON.parse(value)))}; }
    catch { return {ok:false,msg:"可信动作来源仅支持精确 HTTPS 域名（可带端口），禁止路径、通配符及凭证，最多 32 项"}; }
  }
  if (type === "object_array" || type === "string_array") return normalizeArrayContent(value, type, id);
  if (type === "number" && !Number.isFinite(Number(value.trim()))) {
    return { ok: false, msg: "number 类型的 content 必须是有效数字" };
  }
  if (type === "url") {
    try {
      const url = new URL(value.trim());
      if (url.protocol !== "http:" && url.protocol !== "https:") {
        return { ok: false, msg: "url 类型仅支持 http/https 链接" };
      }
    } catch {
      return { ok: false, msg: "url 类型的 content 必须是有效完整链接" };
    }
  }
  return { ok: true, value };
}

export function normalizeDynamicConfigPayload(body: unknown, fixedId?: string): Validation<ConfigValue> {
  if (!isRecord(body)) return { ok: false, msg: "请求体必须是对象" };
  const id = normalizeDynamicConfigId(fixedId ?? body.id);
  if (!id.ok) return id;
  const { type } = body;
  if (!isDynamicConfigType(type)) return { ok: false, msg: `type 仅支持 ${DYNAMIC_CONFIG_TYPES.join("、")}` };
  if (id.value === GAIN_METHOD_ID && type !== "object_array") {
    return { ok: false, msg: "gain_method 必须使用对象数组类型" };
  }
  const content = normalizeContent(body.content, type, id.value);
  if (!content.ok) return content;
  return { ok: true, value: { id: id.value, type, content: content.value } };
}

export async function readPublicDynamicConfig(id: string): Promise<ConfigValue | null> {
  const item = await readDynamicConfigById(id);
  if(id===TRUSTED_ACTION_ORIGINS_ID){
    let origins:string[]=[];
    if(item?.type==="string_array"){try{origins=normalizeTrustedActionOrigins(JSON.parse(item.content));}catch{/* fail closed */}}
    return {id,type:"string_array",content:JSON.stringify(origins)};
  }
  if (item) return { id: item.id, type: item.type, content: item.content };
  return id === GAIN_METHOD_ID ? DEFAULT_GAIN_METHOD : null;
}
