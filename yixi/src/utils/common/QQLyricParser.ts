import { LyricParser, type LyricLine, type LyricWord } from "./LyricParser";
export type QQStructuredLyrics = { format: "qrc" | "lrc"; original: string; romanization: string; translation: string };
const maxSize = 2 * 1024 * 1024, maxTime = 86_400_000;
const time = (s: string) => { const n = Number(s); return Number.isSafeInteger(n) && n >= 0 && n <= maxTime ? n : null; };
const rows = (raw: string) => raw.replace(/^\uFEFF/, "").split(/\r?\n/).map(s => s.trim()).filter(Boolean);
const text = (line: LyricLine) => line.words.map(w => w.word).join("");
function qrc(raw: string, requireTimedWord = false): LyricLine[] {
  const result: LyricLine[] = [];
  for (const line of rows(raw)) {
    const h = /^\[(\d+),(\d+)\]/.exec(line);
    if (!h) continue;
    const start = time(h[1]), duration = time(h[2]);
    if (start === null || duration === null || start+duration>maxTime) continue;
    const body = line.slice(h[0].length), words: LyricWord[] = [];
    let cursor = 0;
    for (const m of body.matchAll(/\((\d+),(\d+)\)/g)) {
      const value = body.slice(cursor, m.index!), ws = time(m[1]), wd = time(m[2]);
      cursor = m.index! + m[0].length;
      if (value && ws !== null && wd !== null && ws+wd <= maxTime) words.push({word:value,startTime:ws,endTime:ws+wd});
    }
    if (requireTimedWord && !words.some(w => w.word.trim())) continue;
    const tail = body.slice(cursor);
    if (tail.trim()) {
      const ws = words[words.length-1]?.endTime ?? start;
      words.push({word:tail,startTime:ws,endTime:Math.max(ws,start+duration)});
    }
    if (words.some(w=>w.word.trim())) result.push({words,startTime:start,endTime:words.reduce((end,w)=>Math.max(end,w.endTime),start+duration)});
  }
  return result.sort((a,b)=>a.startTime-b.startTime);
}

export function parseQrcWordLyrics(raw: string): LyricLine[] {
  if (raw.length > maxSize) return [];
  const lines = qrc(raw, true);
  if (lines.length) return lines;
  const legacy = legacyLines(raw);
  return legacy.some(line => line.words.length > 1) ? legacy : [];
}
function stamp(m: RegExpMatchArray): number | null {
  const min=time(m[1]), sec=time(m[2]), ms=Number((m[3]??"").padEnd(3,"0"));
  if(min===null||sec===null||sec>=60||min>1440)return null;
  const t=min*60000+sec*1000+ms;
  return t<=maxTime?t:null;
}
function legacyLines(raw: string): LyricLine[] {
  const result: LyricLine[] = [], seen = new Set<number>();
  for(const line of rows(raw)){
    const tags=[...line.matchAll(/\[(\d+):(\d{1,2})(?:\.(\d{1,3}))?\]/g)];
    if(!tags.length||tags[0].index!==0)continue;
    const start=stamp(tags[0]);
    if(start===null||seen.has(start))continue;
    const words:LyricWord[]=[];
    tags.forEach((tag,i)=>{
      const ws=stamp(tag), next=tags[i+1], end=next?stamp(next):ws;
      const value=line.slice(tag.index!+tag[0].length,next?.index??line.length).replace(/\(\d+,\d+\)/g,"");
      if(value&&ws!==null&&end!==null&&end>=ws)words.push({word:value,startTime:ws,endTime:end});
    });
    if(!words.some(w=>w.word.trim()))continue;
    seen.add(start);
    result.push({words,startTime:start,endTime:words.reduce((end,w)=>Math.max(end,w.endTime),start)});
  }
  result.sort((a,b)=>a.startTime-b.startTime);
  return result.map((row,i)=>{
    const end=row.endTime>row.startTime?row.endTime:(result[i+1]?.startTime??row.startTime+5000);
    return {...row,endTime:end,words:row.words.map(w=>w.endTime===w.startTime?{...w,endTime:Math.max(w.startTime,end)}:w)};
  });
}
export function qqToLrc(lines: LyricLine[]): string {
  return lines.map(l=>{const t=l.startTime;return "["+String(Math.floor(t/60000)).padStart(2,"0")+":"+String(Math.floor(t/1000)%60).padStart(2,"0")+"."+String(t%1000).padStart(3,"0")+"]"+text(l);}).join("\n");
}
function yrc(lines: LyricLine[]): string {
  return lines.map(l=>"["+l.startTime+","+Math.max(1,l.endTime-l.startTime)+"]"+l.words.map(w=>"("+w.startTime+","+Math.max(0,w.endTime-w.startTime)+",0)"+w.word).join("")).join("\n");
}
function track(raw: string): LyricLine[] { const parsed=qrc(raw);return parsed.length?parsed:LyricParser.parseLrc(raw); }
export function parseQQStructured(data: QQStructuredLyrics) {
  if(!data || !["qrc","lrc"].includes(data.format) || [data.original,data.romanization,data.translation].some(v=>typeof v!=="string") || data.original.length+data.romanization.length+data.translation.length>maxSize) throw new Error("QQ 歌词响应格式无效");
  const lines=data.format==="qrc"?track(data.original):LyricParser.parseLrc(data.original);
  if(!lines.length)throw new Error("QQ 暂无有效歌词");
  const timed=data.format==="qrc"&&lines.some(l=>l.words.length>1||l.words.some(w=>w.startTime!==l.startTime||w.endTime!==l.endTime));
  return {krc:timed?yrc(lines):"",lrc:qqToLrc(lines),tlyric:qqToLrc(track(data.translation)),romalrc:qqToLrc(track(data.romanization))};
}
export function parseQQLegacy(raw: string) {
  const lines=raw.length<=maxSize?legacyLines(raw):[];
  return {krc:lines.some(l=>l.words.length>1)?yrc(lines):"",lrc:qqToLrc(lines),tlyric:"",romalrc:""};
}
