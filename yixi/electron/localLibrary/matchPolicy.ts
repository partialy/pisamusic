export const normalizeMatchText=(value:string)=>value.normalize("NFKC").toLowerCase().replace(/[\s\p{P}\p{S}]/gu,"");
type MatchTrack={name:string;singer:string;durationMs:number;album?:string};
export function selectExactMediaMatch<T extends MatchTrack>(local:MatchTrack,tracks:T[]):T|undefined{
 const title=normalizeMatchText(local.name),artist=normalizeMatchText(local.singer);
 if(!title||!artist||artist==="未知歌手"||local.durationMs<=0)return;
 const matches=tracks.filter(t=>normalizeMatchText(t.name)===title&&normalizeMatchText(t.singer)===artist&&t.durationMs>0&&Math.abs(t.durationMs-local.durationMs)<=3000);
 if(matches.length===1)return matches[0];
 const album=normalizeMatchText(local.album||"");
 const exact=album?matches.filter(t=>normalizeMatchText(t.album||"")===album):[];
 return exact.length===1?exact[0]:undefined;
}
