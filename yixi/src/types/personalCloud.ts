import type { Song } from "./song";
export type PersonalCloudSource="kg"|"wy";
export type PersonalCloudPage={songs:Song[];total:number;usedBytes:number;maxBytes:number;hasMore:boolean;page:number};
export type PersonalCloudUploadResult={cancelled:boolean;uploaded:number;failed:number};
export function isPersonalCloudSongId(id:unknown):boolean{return typeof id==="string"&&/^pc:(kg|wy):/.test(id);}
