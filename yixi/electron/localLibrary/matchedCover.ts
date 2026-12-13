import { compressImage } from "../images/imageCompression";
import { diagnosticFetch } from "../clientLogs/diagnosticFetch";
const allowed=["kugou.com","kgimg.com","music.126.net","y.gtimg.cn"];
export function trustedMatchCover(value:string){
 try{const u=new URL(value.replace(/^http:/,"https:"));return u.protocol==="https:"&&!u.port&&!u.username&&!u.password&&allowed.some(host=>u.hostname===host||u.hostname.endsWith("."+host))?u.toString():"";}catch{return "";}
}
export async function fetchMatchedCover(value:string){
 const url=trustedMatchCover(value);if(!url)return "";
 const response=await diagnosticFetch(url,{redirect:"error",signal:AbortSignal.timeout(15000)});
 if(!response.ok||!response.body)throw Object.assign(new Error("封面下载失败"),{status:response.status});
 const limit=8*1024*1024;if(Number(response.headers.get("content-length"))>limit)throw new Error("封面过大");
 const chunks:Buffer[]=[];let size=0;const reader=response.body.getReader();
 try{for(;;){const part=await reader.read();if(part.done)break;size+=part.value.length;if(size>limit)throw new Error("封面过大");chunks.push(Buffer.from(part.value));}}finally{await reader.cancel().catch(()=>{});}
 const compressed=await compressImage(Buffer.concat(chunks),{maxEdge:500,maxBytes:200*1024,format:"webp",allowed:["jpeg","png","webp"]});
 return "data:image/webp;base64,"+compressed.toString("base64");
}
