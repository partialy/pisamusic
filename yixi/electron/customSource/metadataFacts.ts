import type {LxTrackFacts,LxQualityFact} from "./musicInfoAdapter.ts";
import type {LxQuality} from "./types.ts";
type Row=Record<string,unknown>;
const obj=(v:unknown):Row=>v&&typeof v==="object"&&!Array.isArray(v)?v as Row:{};
const text=(v:unknown):string|undefined=>typeof v==="string"?v.trim()||undefined:typeof v==="number"&&Number.isSafeInteger(v)?String(v):undefined;
const id=(v:unknown)=>{const s=text(v);return s&&/^[1-9]\d{0,19}$/.test(s)?s:undefined;};
const hash=(v:unknown)=>{const s=text(v);return s&&/^[a-f0-9]{32}$/i.test(s)&&!/^0+$/.test(s)?s.toLowerCase():undefined;};
const sizeText=(v:unknown)=>{const s=text(v),n=s&&/^\d+$/.test(s)?Number(s):0;return Number.isSafeInteger(n)&&n>0?(n/1048576).toFixed(2)+"MB":undefined;};
const kgFields=[["128k","FileHash"],["320k","HQFileHash"],["flac","SQFileHash"],["flac24bit","ResFileHash"]] as const;
const wire:Record<string,Record<string,LxQuality>>={
 wy:{standard:"128k",exhigh:"320k",lossless:"flac",hires:"flac24bit"},
 qq:{standard:"128k",high:"320k",lossless:"flac"},
};
export function kgMetadataFacts(input:LxTrackFacts,rows:unknown[]):LxTrackFacts {
 if(input.source!=="kg")throw Error("SOURCE_UNSUPPORTED");
 const expected=hash(input.id);if(!expected)throw Error("METADATA_INCOMPLETE");
 const matches=rows.slice(0,20).map(obj).filter(r=>kgFields.some(([,k])=>hash(r[k])===expected)||hash(r.SuperFileHash)===expected);
 if(matches.length!==1)throw Error("METADATA_INCOMPLETE");
 const r=matches[0],audio=id(r.Audioid),base=hash(r.FileHash);
 if(!audio||!base)throw Error("METADATA_INCOMPLETE");
 const album=id(r.AlbumID),mix=id(r.MixSongID);
 const qualityFacts:LxQualityFact[]=kgFields.flatMap(([type,key])=>{const h=hash(r[key]);return h?[{type,hash:h}]:[];});
 return {...input,id:base,extra:{audio_id:audio,...(album?{album_id:album}:{}),...(mix?{album_audio_id:mix}:{})},qualityFacts};
}
export function dynamicMetadataFacts(input:LxTrackFacts,entries:unknown[]):LxTrackFacts{
 const mapping=wire[input.source];if(!mapping)throw Error("SOURCE_UNSUPPORTED");
 const facts=new Map<LxQuality,Set<string>>();
 for(const item of entries){const r=obj(item),value=text(r.quality),q=value?mapping[value]:undefined,size=sizeText(r.size);
  if(r.exists!==true||!q||!size)continue;
  const set=facts.get(q)??new Set<string>();set.add(size);facts.set(q,set);
 }
 return {...input,qualityFacts:[...facts].flatMap(([type,sizes])=>sizes.size===1?[{type,size:[...sizes][0]}]:[])};
}
export function kwMetadataFacts(input:LxTrackFacts,rows:unknown[]):LxTrackFacts{
 if(input.source!=="kw")throw Error("SOURCE_UNSUPPORTED");
 const matches=rows.slice(0,20).map(obj).filter(r=>text(r.id)===input.id);
 if(matches.length!==1)throw Error("METADATA_INCOMPLETE");
 const row=matches[0],block=obj(row.quality),album=id(row.album_id);
 const mapping=[["standard","128k"],["exhigh","320k"],["lossless","flac"],["hires","flac24bit"]] as const;
 const qualityFacts:LxQualityFact[]=mapping.flatMap(([key,type])=>{
  const size=text(obj(block[key]).size);
  return size&&/^[0-9]+(?:\.[0-9]+)?\s*(?:B|KB|MB|GB)$/i.test(size)&&parseFloat(size)>0?[{type,size}]:[];
 });
 return {...input,extra:album?{album_id:album}:{},qualityFacts};
}
