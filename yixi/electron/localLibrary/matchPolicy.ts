export const normalizeMatchText=(value:string)=>value.normalize("NFKC").toLowerCase().replace(/[\s\p{P}\p{S}]/gu,"");
export type MatchTrack={name:string;singer:string;durationMs:number;album?:string};
export function selectExactMediaMatch<T extends MatchTrack>(local:MatchTrack,tracks:T[]):T|undefined{
 const title=normalizeMatchText(local.name),artist=normalizeMatchText(local.singer);
 if(!title||!artist||artist==="未知歌手"||local.durationMs<=0)return;
 const matches=tracks.filter(t=>normalizeMatchText(t.name)===title&&normalizeMatchText(t.singer)===artist&&t.durationMs>0&&Math.abs(t.durationMs-local.durationMs)<=3000);
 if(matches.length===1)return matches[0];
 const album=normalizeMatchText(local.album||"");
 const exact=album?matches.filter(t=>normalizeMatchText(t.album||"")===album):[];
 return exact.length===1?exact[0]:undefined;
}

const versionMarker=/(live|remix|instrumental|伴奏|现场|翻唱|dj|重制|纯音乐|卡拉ok|cover|acoustic|伴唱|演唱会)/gi;
function versions(value:string){return [...new Set((value.toLowerCase().match(versionMarker)||[]))].sort().join("|");}
export function scoreMediaMatch(local:MatchTrack,track:MatchTrack){
 const title=normalizeMatchText(local.name),otherTitle=normalizeMatchText(track.name);
 const singer=normalizeMatchText(local.singer),otherSinger=normalizeMatchText(track.singer);
 if(!title||!otherTitle||versions(local.name)!==versions(track.name))return 0;
 const titleScore=title===otherTitle?45:(title.includes(otherTitle)||otherTitle.includes(title))?28:0;
 const singerScore=singer&&singer!=="未知歌手"&&singer===otherSinger?30:(singer&&otherSinger&&(singer.includes(otherSinger)||otherSinger.includes(singer)))?15:0;
 const delta=local.durationMs>0&&track.durationMs>0?Math.abs(local.durationMs-track.durationMs):Infinity;
 const durationScore=delta<=3000?20:delta<=8000?10:0;
 const album=normalizeMatchText(local.album||"");
 return titleScore+singerScore+durationScore+(album&&album===normalizeMatchText(track.album||"")?5:0);
}
export function rankMediaMatches<T extends MatchTrack>(local:MatchTrack,tracks:T[]){
 return tracks.map(track=>({...track,score:scoreMediaMatch(local,track)})).filter(track=>track.score>=75).sort((a,b)=>b.score-a.score);
}
export function autoMediaMatch<T extends MatchTrack & {score:number}>(local:MatchTrack,ranked:T[]){
 const top=ranked[0];if(!top||top.score<90||(ranked[1]&&top.score-ranked[1].score<8))return undefined;
 return selectExactMediaMatch(local,[top]);
}
