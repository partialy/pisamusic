import { createHash } from "node:crypto";
import { crc32 } from "node:zlib";
import { fromBuffer, type Entry, type ZipFile } from "yauzl";
import { imageSize } from "image-size";
import { TextDecoder } from "node:util";
import { Parser } from "htmlparser2";

export const MAX_THEME_ZIP_BYTES = 12 * 1024 * 1024;
export const MAX_THEME_UNCOMPRESSED_BYTES = 24 * 1024 * 1024;
export const MAX_THEME_ENTRIES = 128;
const allowed = new Set(["json","svg","png","webp","jpg","jpeg"]);
const bg = new Set(["classic","flowing","blur","black","gradient","image","custom-photo","underwater","cosmic","winter","cover-flow","cover-blur"]);
const progress = new Set(["classic","stylized","water","planet","winter"]);
export const safeThemeId = (v: unknown): v is string => typeof v === "string" && /^[a-z0-9][a-z0-9_-]{0,47}$/.test(v);
export class ThemeValidationError extends Error {}
function check(condition: unknown, message: string): asserts condition {
  if (!condition) throw new ThemeValidationError(message);
}
type JsonObject = Record<string, unknown>;
function object(value: unknown, label: string): JsonObject {
  check(value && typeof value === "object" && !Array.isArray(value), label + "必须为对象");
  return value as JsonObject;
}
function string(value: unknown, label: string, max: number): string {
  check(typeof value === "string" && value.trim().length > 0 && value.length <= max, label + "非法");
  return value;
}
function positive(value: unknown, label: string): number {
  check(typeof value === "number" && Number.isSafeInteger(value) && value >= 1 && value <= 2147483647, label + "非法");
  return value;
}
function safePath(name: string): boolean {
  return !!name && name.length <= 240 && !name.startsWith("/") && !name.includes("..") &&
    !/[:\\\x00-\x1f]/.test(name) && name.replace(/\/$/,"").split("/").every(s => !!s && s !== "." && !/[. ]$/.test(s));
}
function decode(data: Buffer): string { return new TextDecoder("utf-8",{fatal:true}).decode(data); }
function json(data: Buffer, name: string): JsonObject {
  try { return object(JSON.parse(decode(data)),name); } catch { throw new ThemeValidationError(name + " JSON 非法"); }
}
function open(data: Buffer): Promise<ZipFile> {
  return new Promise((resolve,reject)=>fromBuffer(data,{lazyEntries:true,autoClose:false,validateEntrySizes:true,strictFileNames:true},(err,zip)=>err?reject(err):resolve(zip)));
}
function stream(zip: ZipFile, entry: Entry): Promise<NodeJS.ReadableStream> {
  return new Promise((resolve,reject)=>zip.openReadStream(entry,(err,s)=>err?reject(err):resolve(s)));
}
async function unpack(data: Buffer): Promise<Map<string, Buffer>> {
  check(data.length > 0 && data.length <= MAX_THEME_ZIP_BYTES,"ZIP 大小超限");
  const zip=await open(data);
  try {
    check(zip.entryCount <= MAX_THEME_ENTRIES,"ZIP 条目数量超限");
    const files=new Map<string,Buffer>(), seen=new Set<string>();
    let total=0, count=0;
    return await new Promise((resolve,reject)=>{
      zip.on("error",reject);
      zip.on("end",()=>resolve(files));
      zip.on("entry",(entry:Entry)=>{
        void (async()=>{
          check(++count <= MAX_THEME_ENTRIES,"ZIP 条目数量超限");
          const path=entry.fileName, key=path.replace(/\/$/,"").toLowerCase();
          check(safePath(path) && !seen.has(key),"ZIP 路径非法或重复");
          seen.add(key);
          const kind=(entry.externalFileAttributes >>> 16)&0o170000;
          check(kind===0 || kind===0o100000 || kind===0o040000,"不允许符号链接或特殊文件");
          check((entry.generalPurposeBitFlag&1)===0,"不允许加密 ZIP");
          if(path.endsWith("/")){check(entry.uncompressedSize===0,"目录条目包含数据");zip.readEntry();return;}
          const ext=path.split(".").pop()?.toLowerCase()??"";
          check(allowed.has(ext),"不支持的资源格式: "+path);
          check(entry.uncompressedSize <= MAX_THEME_UNCOMPRESSED_BYTES-total,"解压总量超限");
          const chunks:Buffer[]=[];let length=0;
          for await(const chunk of await stream(zip,entry)){
            const b=Buffer.isBuffer(chunk)?chunk:Buffer.from(chunk);
            length+=b.length; total+=b.length;
            check(total<=MAX_THEME_UNCOMPRESSED_BYTES && length<=entry.uncompressedSize,"解压数据超限");
            chunks.push(b);
          }
          const buffer=Buffer.concat(chunks,length);
          check(length===entry.uncompressedSize && crc32(buffer)===entry.crc32,"ZIP 完整性校验失败");
          files.set(path,buffer);zip.readEntry();
        })().catch(reject);
      });
      zip.readEntry();
    });
  } finally { zip.close(); }
}
function checkAsset(files: Map<string,Buffer>, value: unknown, field: string) {
  if(value===undefined || value===null) return;
  check(typeof value==="string" && safePath(value) && files.has(value),field+" 引用的资产不存在或路径非法");
}
const svgElements=new Set(["svg","g","defs","path","circle","ellipse","rect","line","polyline","polygon","linearGradient","radialGradient","stop","clipPath","mask","symbol","use","title","desc","pattern"]);
function validateSvg(bytes:Buffer) {
  const svg=decode(bytes);
  check(!/<!DOCTYPE|<!ENTITY/i.test(svg),"SVG 包含 DTD 或实体声明");
  let root=false;
  const parser=new Parser({onopentag(name,attrs){
    check(svgElements.has(name),"SVG 包含不受支持的元素: "+name);
    if(!root){check(name==="svg","SVG 根元素非法");root=true;}
    for(const [key,value] of Object.entries(attrs)){
      check(!/^on/i.test(key)&&key!=="style"&&key!=="xml:base","SVG 包含不安全属性");
      if(key==="xmlns"||key==="xmlns:xlink"){check(value==="http://www.w3.org/2000/svg"||value==="http://www.w3.org/1999/xlink","SVG 命名空间非法");continue;}
      if(key==="href"||key==="xlink:href"){check(/^#[a-zA-Z0-9_.:-]+$/.test(value),"SVG 不允许外部链接");continue;}
      check(!/javascript:|data:|@import|https?:|file:/i.test(value)&&(!/url\s*\(/i.test(value)||/^url\(#[a-zA-Z0-9_.:-]+\)$/.test(value)),"SVG 包含不安全引用");
    }
  },onprocessinginstruction(name){check(name==="?xml","SVG 不允许处理指令");}},{xmlMode:true,decodeEntities:true});
  parser.end(svg);check(root,"SVG 格式非法");
}
function fields(o:JsonObject,strings:string[],nums:string[],arrays:string[]=[]) {
  for(const k of strings)if(o[k]!==undefined)check(typeof o[k]==="string"&&(o[k] as string).length<=4096,k+" 类型非法");
  for(const k of nums)if(o[k]!==undefined)check(typeof o[k]==="number"&&Number.isFinite(o[k])&&Math.abs(o[k] as number)<=2147483647,k+" 数值非法");
  for(const k of arrays)if(o[k]!==undefined)check(Array.isArray(o[k])&&(o[k] as unknown[]).every(v=>typeof v==="string"),k+" 列表非法");
}
function validatePreset(raw:unknown,files:Map<string,Buffer>){
  const p=object(raw,"preset");string(p.id,"预设 ID",100);string(p.name,"预设名称",100);fields(p,["tag"],[]);
  if(p.parameters!==undefined)for(const v of Object.values(object(p.parameters,"parameters")))check(["string","boolean","number"].includes(typeof v),"预设参数非法");
  validateConfig({progress:p.progressOverride??{},particles:p.particlesOverride??{},coverStage:p.coverStageOverride??{},buttons:p.buttonsOverride??{}},files);
}
function validateConfig(config: JsonObject, files: Map<string,Buffer>) {
  const background=object(config.background??{},"background"), p=object(config.progress??{},"progress");
  const particles=object(config.particles??{},"particles"), cover=object(config.coverStage??{},"coverStage"), buttons=object(config.buttons??{},"buttons");
  fields(background,["rendererId"],["scrimAlpha"],["colors","cosmicColors"]);
  fields(p,["rendererId","planetShape","bodyTint","particleColor","particleSubColor","orbColor"],["sizeDp","glow","haloScale","shockwave"]);
  fields(particles,["preset"],["density","speed","wind"]);if(particles.density!==undefined)check(Number.isInteger(particles.density),"粒子密度非法");
  fields(cover,["type","vinylFrame"],[]);fields(buttons,["shell","scope","iconPack","iconTint","shellTint"],[]);fields(config,["surfaceTone"],[]);
  check(bg.has(String(background.rendererId??"winter")),"不受信任的背景渲染器");
  check(progress.has(String(p.rendererId??"classic")),"不受信任的进度条渲染器");
  check(!background.imageUri,"不允许本地或外部图片 URI");
  checkAsset(files,background.imageAsset,"背景");checkAsset(files,particles.spriteAsset,"粒子");
  checkAsset(files,cover.frameAsset,"封面");checkAsset(files,p.thumbAsset,"滑块");
  for(const value of Object.values(object(buttons.iconAssets??{},"iconAssets")))checkAsset(files,value,"图标");
}
export interface ValidatedThemePackage {
  id:string; version:number; minEngineVersion:number; minAppVersionCode:number;
  manifest:JsonObject; sha256:string; sizeBytes:number; thumbnail?:{data:Buffer;mimeType:string};
}
export async function validateThemePackage(data:Buffer):Promise<ValidatedThemePackage>{
  let files:Map<string,Buffer>;
  try{files=await unpack(data);}catch(e){throw new ThemeValidationError(e instanceof Error?e.message:"ZIP 格式非法");}
  const root=files.get("theme.json");check(root,"缺少根目录 theme.json");
  const manifest=json(root,"theme.json"), id=manifest.id;
  check(safeThemeId(id),"主题 ID 非法");
  check(manifest.schemaVersion===1,"不支持的主题 Schema");
  string(manifest.name,"主题名称",100);
  const version=positive(manifest.version,"版本号");
  const minEngineVersion=positive(manifest.minEngineVersion??1,"最低引擎版本");
  const minAppVersionCode=positive(manifest.minAppVersionCode??1,"最低 App 版本");
  const config=object(manifest.config,"config");validateConfig(config,files);
  fields(manifest,["description","categoryId","badgeText","metaNote","surfaceTone","source"],[]);
  check(manifest.assetRootPath===undefined||manifest.assetRootPath===null,"禁止主题包声明本地根目录");
  checkAsset(files,manifest.thumbnailAsset,"缩略图");
  if(manifest.presets!==undefined){check(Array.isArray(manifest.presets),"预设列表非法");for(const preset of manifest.presets)validatePreset(preset,files);}
  if(manifest.parameterSchema!==undefined){
    const schema=object(manifest.parameterSchema,"parameterSchema"),params=schema.parameters??[];
    check(Array.isArray(params),"参数列表非法");
    for(const raw of params){const p=object(raw,"parameter");string(p.key,"参数 key",100);fields(p,["type","label"],[],["options"]);check(["number","string","boolean"].includes(typeof p.defaultValue),"参数默认值非法");
      for(const k of ["min","max","step"])if(p[k]!==undefined&&p[k]!==null)check(typeof p[k]==="number"&&Number.isFinite(p[k]),"参数范围非法");}
  }
  for(const [name,bytes] of files){
    const ext=name.split(".").pop()!.toLowerCase();
    if(ext==="json") { const parsed=json(bytes,name);if(/^presets\/[^/]+\.json$/i.test(name))validatePreset(parsed,files);continue; }
    if(ext==="svg"){validateSvg(bytes);continue;}
    let info:ReturnType<typeof imageSize>;try{info=imageSize(bytes);}catch{throw new ThemeValidationError("图片格式非法: "+name);}
    const format=info.type==="jpg"?"jpeg":info.type, expected=ext==="jpg"?"jpeg":ext;
    check(format===expected && info.width && info.height && info.width<=8192 && info.height<=8192 && info.width*info.height<=32000000,"图片格式或尺寸非法");
  }
  const thumb=typeof manifest.thumbnailAsset==="string"?manifest.thumbnailAsset:files.has("assets/preview.webp")?"assets/preview.webp":undefined;
  let thumbnail:ValidatedThemePackage["thumbnail"];
  if(thumb){const ext=thumb.split(".").pop()!.toLowerCase();check(["jpg","jpeg","png","webp"].includes(ext),"缩略图仅支持位图");thumbnail={data:files.get(thumb)!,mimeType:"image/"+(ext==="jpg"?"jpeg":ext)};}
  return {id,version,minEngineVersion,minAppVersionCode,manifest:{...manifest,source:"remote"},sha256:createHash("sha256").update(data).digest("hex"),sizeBytes:data.length,thumbnail};
}
