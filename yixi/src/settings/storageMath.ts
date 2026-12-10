export function validBytes(value:unknown):number{return typeof value==="number"&&Number.isFinite(value)&&value>0?Math.min(Number.MAX_SAFE_INTEGER,Math.floor(value)):0;}
export function partitionBytes(total:number,subset:number){const all=validBytes(total),part=Math.min(all,validBytes(subset));return {rest:all-part,part};}
export function storagePercentages(values:readonly number[]){const safe=values.map(validBytes),total=safe.reduce((n,v)=>n+v,0);return {total,percentages:safe.map(v=>total?v/total*100:0)};}
export function formatStorageBytes(bytes:number){let n=validBytes(bytes);const units=["B","KiB","MiB","GiB","TiB"];let i=0;while(n>=1024&&i<units.length-1){n/=1024;i++;}return n.toFixed(i?1:0)+" "+units[i];}
