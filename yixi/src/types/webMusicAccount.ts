export type ExtraWebMusicSource="migu"|"fivesing"|"qianqian";
export type WebMusicAccountSource="qq"|ExtraWebMusicSource;
export type WebMusicValidity="valid"|"expired"|"unchecked";
export type WebMusicAccountStatus={source:WebMusicAccountSource;hasCookie:boolean;userId:string;validity:WebMusicValidity;nickname:string;avatar:string;isVip:boolean|null;checkedAt:number;vipExpiresAt?:number};
export type QqWebStatus=WebMusicAccountStatus&{source:"qq"};
export type QqRefreshResult={source:"qq";success:boolean;refreshed:boolean;status:QqWebStatus;message:string;profile?:never;lastRefreshAt?:string};
export function emptyWebMusicStatus<S extends WebMusicAccountSource>(source:S):WebMusicAccountStatus&{source:S}{
 return {source,hasCookie:false,userId:"",validity:"unchecked",nickname:"",avatar:"",isVip:null,checkedAt:0};
}
