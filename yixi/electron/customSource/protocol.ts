import {platforms,qualities} from "./types.ts";
import type {Capability,LxPlatform,LxQuality,ScriptMetadata} from "./types.ts";
export function parseMetadata(script:string):ScriptMetadata {
 const head=script.match(/^\uFEFF?\s*\/\*[*!]?([\s\S]*?)\*\//)?.[1]??"";
 const field=(key:string)=>head.match(new RegExp("^\\s*\\*?\\s*@"+key+"[ \\t]+([^\\r\\n]+)","m"))?.[1].trim().slice(0,1024)??"";
 const name=field("name"); if(!name)throw Error("INVALID_METADATA");
 return {name,description:field("description"),version:field("version"),author:field("author"),homepage:field("homepage")};
}
export function parseCapabilities(payload:unknown):Capability[]{
 if(!payload||typeof payload!=="object")throw Error("INVALID_CAPABILITY");
 const sources=(payload as {sources?:unknown}).sources;
 if(!sources||typeof sources!=="object"||Array.isArray(sources))throw Error("INVALID_CAPABILITY");
 const result:Capability[]=[];
 for(const source of platforms){
   const item=(sources as Record<string,unknown>)[source];
   if(!item||typeof item!=="object")continue;
   const {type,actions,qualitys}=item as {type?:unknown;actions?:unknown;qualitys?:unknown};
   if(type!=="music"||!Array.isArray(actions)||!actions.includes("musicUrl")||!Array.isArray(qualitys))continue;
   const supported=qualities.filter(q=>qualitys.includes(q));
   if(supported.length)result.push({source,qualities:supported});
 }
 if(!result.length)throw Error("NO_SUPPORTED_CAPABILITY");
 return result;
}
export function toLxPlatform(source:string):LxPlatform|undefined {
 switch(source){case "kg":case "wy":case "kw":return source;case "qq":return "tx";case "migu":return "mg";default:return undefined;}
}
export function toLxQuality(tier:string):LxQuality|undefined {
 switch(tier){case "standard":return "128k";case "high":return "320k";case "lossless":return "flac";case "hires":return "flac24bit";default:return undefined;}
}
