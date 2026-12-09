import { canMusicSource, getKuwoRouteConfig, getMusicServiceBaseUrl, type BootstrapConfigLike } from "../musicQuality/musicSourceRuntime";
import { LOCAL_LYRIC_SOURCES, type LocalLyricPayload, type LocalLyricSource } from "../types/localLyricMatch";
import { LyricParser } from "../utils/common/LyricParser";
export function resolveLyricMatchSources(bootstrap:BootstrapConfigLike|null|undefined,localMode:boolean):LocalLyricSource[]{
  if(localMode)return [];
  return LOCAL_LYRIC_SOURCES.filter(source=>canMusicSource(source,"search",bootstrap,false)&&canMusicSource(source,"lyrics",bootstrap,false)&&
    (source==="kg"||source==="wy"||Boolean(getMusicServiceBaseUrl(source,bootstrap)))&&(source!=="kw"||getKuwoRouteConfig(bootstrap).musicServiceSearch));
}
export function normalizeLocalPath(value:string){const p=value.replace(/\\/g,"/");return /^[a-z]:\//i.test(p)||p.startsWith("//")?p.toLowerCase():p;}
export function hasDurationMismatch(local:number,remote:number){return local>0&&remote>0&&Math.abs(local-remote)>Math.max(8000,local*.05);}
export function lyricPreview(lyric:LocalLyricPayload){
  const fields=[lyric.krc,lyric.lrc,lyric.tlyric,lyric.romalrc,lyric.ytlrc,lyric.yromalrc];
  if(fields.reduce((n,s)=>n+new TextEncoder().encode(s||"").length,0)>4*1024*1024)return null;
  const format=lyric.krc?(/^\s*\[\d+,\d+\]\(\d+,\d+,\d+\)/m.test(lyric.krc)?"YRC":"KRC"):"LRC";
  let lines=lyric.krc?(format==="YRC"?LyricParser.parseYrc(lyric.krc):LyricParser.parseKrc(lyric.krc)):[];
  const actual=lines.length?format:"LRC";
  if(!lines.length&&lyric.lrc)lines=LyricParser.parseLrc(lyric.lrc);
  const text=lines.map(line=>line.words.map(word=>word.word).join("")).filter(line=>line.trim()).join("\n");
  if(!text)return null;
  const translation=Boolean(lyric.tlyric||lyric.ytlrc||lines.some(l=>l.translatedLyric));
  const romanization=Boolean(lyric.romalrc||lyric.yromalrc||lines.some(l=>l.romanLyric));
  return {text,format:actual,translation,romanization};
}
export function makeLimiter(max:number){
  let active=0;const waiting:(()=>void)[]=[];
  const release=()=>{const next=waiting.shift();if(next)next();else active--;};
  return async function run<T>(work:()=>Promise<T>,stillCurrent:()=>boolean=()=>true):Promise<T>{
    if(active>=max)await new Promise<void>(resolve=>waiting.push(resolve));
    else active++;
    if(!stillCurrent()){release();throw new Error("请求已失效");}
    let timer:ReturnType<typeof setTimeout>|undefined;
    const task=Promise.resolve().then(work);
    task.then(release,release);
    try{return await Promise.race([task,new Promise<never>((_,reject)=>{timer=setTimeout(()=>reject(new Error("请求超时")),15000);})]);}
    finally{if(timer)clearTimeout(timer);}
  };
}
