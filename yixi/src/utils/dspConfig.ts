/** 唯一 DSP V2 持久值模型；运行态 A/B 不属于磁盘 DTO。 */
export const EQUALIZER_FREQUENCIES = [31,62,125,250,500,1000,2000,4000,8000,16000] as const;
export const DSP_STORAGE_KEY = "pisa_dsp_settings_v2";
export const LEGACY_EQ_KEY = "pisa_equalizer_settings";
export const BAND_COUNT = EQUALIZER_FREQUENCIES.length;
export const PEQ_SLOTS = ["A","B","C"] as const;
export type PeqSlot = typeof PEQ_SLOTS[number];
export const REVERB_MODES = ["none","hall","room","church","stage","studio","car"] as const;
export type ReverbMode = typeof REVERB_MODES[number];
export const BAND_TYPES = ["peaking","lowshelf","highshelf","notch","bandpass"] as const;
export type BandType = typeof BAND_TYPES[number];
export type PeqBand = Readonly<{ frequencyHz:number; gainDb:number; q:number; enabled:boolean; type:BandType }>;
export type PeqConfig = Readonly<{ bands:readonly PeqBand[]; hpfEnabled:boolean; hpfHz:number; lpfEnabled:boolean; lpfHz:number }>;
export type ToneConfig = Readonly<{ bassBoost:number; bassPunch:number; bassFrequencyHz:number; vocalClarity:number; trebleAir:number; analogWarmth:number; deEsser:number; transientAttack:number }>;
export type SpatialConfig = Readonly<{ width:number; centerRetention:number; crossfeed:number; depth:number; bassProtectHz:number; spatialDelayUs:number; rotation:number; balance:number }>;
export type ReverbConfig = Readonly<{ mode:ReverbMode; wet:number; preDelayMs:number; damping:number }>;
export type OutputConfig = Readonly<{ preampDb:number; loudnessGainDb:number; equalLoudnessEnabled:boolean; normalizationEnabled:boolean; limiterEnabled:boolean }>;
export type DspConfig = Readonly<{schemaVersion:2;enabled:boolean;peq:PeqConfig;tone:ToneConfig;spatial:SpatialConfig;reverb:ReverbConfig;output:OutputConfig}>;
export type DspPreset = Readonly<{key:string;name:string;config:DspConfig}>;
export type SlotValue = Readonly<{peq:PeqConfig;preampDb:number}>;
export type DspState = Readonly<{schemaVersion:2;config:DspConfig;presetKey:string;manualConfig:DspConfig;customPresets:readonly DspPreset[];slots:Readonly<Partial<Record<PeqSlot,SlotValue>>>;activeSlot:PeqSlot}>;
export type DspSnapshot = Readonly<{revision:number;config:DspConfig;abBypass:boolean}>;
type RecordValue = Record<string,unknown>;
const record = (x:unknown):RecordValue => x && typeof x==="object"&&!Array.isArray(x) ? x as RecordValue : {};
export const clamp = (x:unknown, fallback:number,min:number,max:number) => typeof x==="number"&&Number.isFinite(x)?Math.min(max,Math.max(min,x)):fallback;
const bool = (x:unknown,fallback=false) => typeof x==="boolean"?x:fallback;
const pick = <T extends string>(x:unknown,options:readonly T[],fallback:T):T => options.includes(x as T)?x as T:fallback;
const strength = (x:unknown) => clamp(x,0,0,1000);
function freeze<T>(x:T):T {
  if(x && typeof x==="object" && !Object.isFrozen(x)){
    Object.values(x).forEach(freeze);
    Object.freeze(x);
  }
  return x;
}
export function normalizePeq(value:unknown):PeqConfig {
  const p=record(value), bands=Array.isArray(p.bands)?p.bands:[];
  return freeze({
    bands:EQUALIZER_FREQUENCIES.map((hz,i)=>{
      const b=record(bands[i]);
      return {frequencyHz:clamp(b.frequencyHz,hz,Math.max(20,hz*.55),Math.min(20000,hz*1.8)),
        gainDb:clamp(b.gainDb,0,-12,12),q:clamp(b.q,1.2,.3,8),enabled:bool(b.enabled,true),
        type:pick(b.type,BAND_TYPES,"peaking")};
    }), hpfEnabled:bool(p.hpfEnabled),hpfHz:clamp(p.hpfHz,20,20,120),
    lpfEnabled:bool(p.lpfEnabled),lpfHz:clamp(p.lpfHz,20000,8000,20000),
  });
}
export function normalizeDspConfig(value:unknown):DspConfig {
  const c=record(value),t=record(c.tone),s=record(c.spatial),r=record(c.reverb),o=record(c.output);
  if(c.schemaVersion!==undefined&&c.schemaVersion!==2) throw new Error("Unsupported DSP schema");
  return freeze({schemaVersion:2,enabled:bool(c.enabled),peq:normalizePeq(c.peq),
    tone:{bassBoost:strength(t.bassBoost),bassPunch:strength(t.bassPunch),bassFrequencyHz:clamp(t.bassFrequencyHz,60,40,110),vocalClarity:strength(t.vocalClarity),trebleAir:strength(t.trebleAir),analogWarmth:strength(t.analogWarmth),deEsser:strength(t.deEsser),transientAttack:strength(t.transientAttack)},
    spatial:{width:strength(s.width),centerRetention:clamp(s.centerRetention,100,70,100),crossfeed:strength(s.crossfeed),depth:strength(s.depth),bassProtectHz:clamp(s.bassProtectHz,0,0,250),spatialDelayUs:clamp(s.spatialDelayUs,0,0,1200),rotation:clamp(s.rotation,0,0,100),balance:clamp(s.balance,0,-1,1)},
    reverb:{mode:pick(r.mode,REVERB_MODES,"none"),wet:strength(r.wet),preDelayMs:clamp(r.preDelayMs,0,0,80),damping:clamp(r.damping,350,50,900)},
    output:{preampDb:clamp(o.preampDb,0,-12,12),loudnessGainDb:clamp(o.loudnessGainDb,0,0,15),equalLoudnessEnabled:bool(o.equalLoudnessEnabled),normalizationEnabled:bool(o.normalizationEnabled),limiterEnabled:bool(o.limiterEnabled,true)}
  });
}
export const DEFAULT_DSP_CONFIG=normalizeDspConfig({});
/** 保留首尾 shelf 与中间 peak 的 V1 实际滤波语义，而非将旧曲线强制转为全 peak。 */
export function migrateLegacyConfig(value:unknown):DspConfig {
  const v=record(value),gains=Array.isArray(v.gains)?v.gains:[];
  return normalizeDspConfig({enabled:v.enabled,peq:{bands:EQUALIZER_FREQUENCIES.map((frequencyHz,i)=>({
    frequencyHz,gainDb:gains[i],q:1.414,type:i===0?"lowshelf":i===9?"highshelf":"peaking"
  }))},output:{preampDb:v.preamp,limiterEnabled:false}});
}
const legacyPresets:readonly [string,string,number,number[]][]=[
  ["flat","平坦",0,[0,0,0,0,0,0,0,0,0,0]],
  ["pop","流行",-1,[-1.5,-1,0,2,4,4,2.5,1,0,-1]],
  ["rock","摇滚",-2,[4.5,3.5,2,.5,-1,-.5,2,3.5,4.5,4.5]],
  ["classical","古典",-1.5,[4,3,2.5,2,-1,-1,0,2,3,3.5]],
  ["jazz","爵士",-1,[3,2,1,2,-1.5,-1.5,0,1.5,2.5,3]],
  ["electronic","电子",-2.5,[5.5,4.5,2,0,-1.5,2,3,4,4.5,3.5]],
  ["vocal","人声",-1,[-2,-2,-1,1.5,3.5,4,3.5,2,0,-1.5]],
  ["bass","重低音",-3,[6,5,4,2.5,1,0,0,0,0,0]],
  ["treble","清脆高音",-2,[0,0,0,0,0,1,2.5,4,5.5,6]],
  ["acoustic","民谣原声",-1.5,[3.5,2.5,1.5,1,1.5,2,3,2.5,2,1.5]],
];
export const DSP_PRESETS:readonly DspPreset[]=freeze([
  ...legacyPresets.map(([key,name,preamp,gains])=>({key,name,config:migrateLegacyConfig({preamp,gains})})),
  {key:"mvp_hifi",name:"清透 HiFi",config:normalizeDspConfig({tone:{bassBoost:160,vocalClarity:230,trebleAir:180,deEsser:120}})},
  {key:"mvp_headphone",name:"耳机自然声场",config:normalizeDspConfig({spatial:{width:200,crossfeed:360,bassProtectHz:120,depth:120}})},
  {key:"mvp_hall",name:"音乐大厅",config:normalizeDspConfig({spatial:{width:280,depth:220,bassProtectHz:180},reverb:{mode:"hall",wet:350,preDelayMs:24,damping:420}})},
  {key:"mvp_warm",name:"温暖模拟",config:normalizeDspConfig({tone:{bassBoost:180,analogWarmth:450,deEsser:220}})},
]);
export function normalizeDspState(value:unknown):DspState {
  const v=record(value);
  if(v.schemaVersion!==2) throw new Error("Unsupported DSP state schema");
  const config=normalizeDspConfig(v.config),slots:Partial<Record<PeqSlot,SlotValue>>={};
  const rawSlots=record(v.slots);
  for(const key of PEQ_SLOTS) if(rawSlots[key]){
    const s=record(rawSlots[key]);
    slots[key]={peq:normalizePeq(s.peq),preampDb:clamp(s.preampDb,0,-12,12)};
  }
  const customPresets:DspPreset[]=[];
  if(Array.isArray(v.customPresets)) for(const item of v.customPresets.slice(0,100)){
    const p=record(item);
    if(typeof p.key!=="string"||!p.key.startsWith("custom_")||typeof p.name!=="string"||!p.name.trim()||customPresets.some(x=>x.key===p.key)) continue;
    customPresets.push({key:p.key,name:p.name.trim().slice(0,64),config:normalizeDspConfig({...record(p.config),enabled:false})});
  }
  const presetKey=typeof v.presetKey==="string"&&[...DSP_PRESETS,...customPresets].some(p=>p.key===v.presetKey)?v.presetKey:"custom";
  return freeze({schemaVersion:2,config,presetKey,manualConfig:normalizeDspConfig({...record(v.manualConfig??config),enabled:false}),customPresets,slots,activeSlot:pick(v.activeSlot,PEQ_SLOTS,"A")});
}
export function migrateLegacyState(value:unknown):DspState {
  const v=record(value);
  const config=value==null?DEFAULT_DSP_CONFIG:migrateLegacyConfig(v);
  return normalizeDspState({schemaVersion:2,config,presetKey:v.presetKey??(value==null?"custom":"flat"),manualConfig:config,slots:{A:{peq:config.peq,preampDb:config.output.preampDb}},activeSlot:"A"});
}
export type DspStorage = Pick<Storage,"getItem"|"setItem">;
export function loadDspState(storage:DspStorage):{state:DspState;writable:boolean}{
  let raw:string|null=null;
  try {
    raw=storage.getItem(DSP_STORAGE_KEY);
    if(raw!==null) return {state:normalizeDspState(JSON.parse(raw)),writable:true};
    const legacy=storage.getItem(LEGACY_EQ_KEY);
    const state=migrateLegacyState(legacy?JSON.parse(legacy):null);
    storage.setItem(DSP_STORAGE_KEY,JSON.stringify(state));
    return {state,writable:true};
  } catch {
    // 未知 schema 或损坏原文不覆盖，降级为旧配置或默认值。
    try {const legacy=storage.getItem(LEGACY_EQ_KEY);return {state:migrateLegacyState(legacy?JSON.parse(legacy):null),writable:false};}
    catch {return {state:migrateLegacyState(null),writable:false};}
  }
}
export function saveDspState(storage:DspStorage,state:DspState,writable=true):boolean{
  if(!writable)return false;
  try {
    const previous=storage.getItem(DSP_STORAGE_KEY);
    if(previous!==null&&JSON.parse(previous).schemaVersion!==2)return false;
    storage.setItem(DSP_STORAGE_KEY,JSON.stringify(state));return true;
  } catch {return false;}
}
export function createDspSnapshot(state:DspState,revision:number,abBypass:boolean):DspSnapshot{
  return freeze({config:state.config,revision,abBypass});
}
export function updateDspConfig(state:DspState,config:DspConfig):DspState{
  return normalizeDspState({...state,config,presetKey:"custom",manualConfig:config});
}
export function selectDspPreset(state:DspState,key:string):DspState{
  const preset=[...DSP_PRESETS,...state.customPresets].find(p=>p.key===key);
  const config=key==="custom"?state.manualConfig:preset?.config;
  return config?normalizeDspState({...state,config:{...config,enabled:state.config.enabled},presetKey:key}):state;
}
export function savePeqSlot(state:DspState,slot:PeqSlot):DspState{
  return normalizeDspState({...state,slots:{...state.slots,[slot]:{peq:state.config.peq,preampDb:state.config.output.preampDb}}});
}
export function switchPeqSlot(state:DspState,slot:PeqSlot):DspState{
  if(slot===state.activeSlot)return state;
  const saved=savePeqSlot(state,state.activeSlot);
  const next=saved.slots[slot]??{peq:DEFAULT_DSP_CONFIG.peq,preampDb:0};
  return normalizeDspState({...saved,activeSlot:slot,config:{...saved.config,peq:next.peq,output:{...saved.config.output,preampDb:next.preampDb}},presetKey:"custom",manualConfig:{...saved.config,peq:next.peq,output:{...saved.config.output,preampDb:next.preampDb}}});
}
export function copyPeqSlot(state:DspState,target:PeqSlot):DspState{
  return savePeqSlot(state,target);
}
