import type { Song } from "./song";
export type PersonalCloudSource="kg"|"wy";
export type PersonalCloudPage={songs:Song[];total:number;usedBytes:number;maxBytes:number;hasMore:boolean;page:number};
export type PersonalCloudDeleteResult={cancelled:boolean;deleted:number;failed:number;notExecuted:number};
export type PersonalCloudUploadItem={id:string;name:string;size:number;state:"pending"|"uploading"|"uploaded"|"failed"|"cancelled";message?:string};
export type PersonalCloudUploadQueue={id:string;source:PersonalCloudSource;state:"running"|"paused"|"completed"|"cancelled";items:PersonalCloudUploadItem[];draining:boolean};
export type PersonalCloudUploadAction="pause"|"resume"|"cancel"|"retry";
export function isPersonalCloudSongId(id:unknown):boolean{return typeof id==="string"&&/^pc:(kg|wy):/.test(id);}
