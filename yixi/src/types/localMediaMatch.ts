export type MediaMatchTaskState="running"|"paused"|"cancelled"|"completed";
export type MediaMatchItemState="pending"|"running"|"matched"|"skipped"|"review"|"failed"|"cancelled";
export type MediaMatchSource="kg"|"wy"|"qq";
export type MediaMatchCandidate={source:MediaMatchSource;id:string;name:string;singer:string;album:string;durationMs:number;cover:string;score:number};
export type MediaMatchItem={id:string;name:string;singer:string;durationMs:number;album?:string;fingerprint:string;state:MediaMatchItemState;message?:string;candidates?:MediaMatchCandidate[];needLyrics?:boolean;needCover?:boolean};
export type MediaMatchTask={id:string;state:MediaMatchTaskState;createdAt:number;updatedAt:number;scope:"all"|"search"|"selected";concurrency:number;lyrics:boolean;cover:boolean;replaceAuto:boolean;items:MediaMatchItem[]};
export type StartMediaMatchInput={ids:string[];scope:MediaMatchTask["scope"];concurrency:number;lyrics:boolean;cover:boolean;replaceAuto:boolean};
export type MediaMatchAction="pause"|"resume"|"cancel"|"retry";
export type MediaMatchStorageStats={autoLyrics:number;autoCovers:number;manualLyrics:number;manualCovers:number;autoBytes:number};
export type MediaMatchCandidateRequest={taskId:string;itemId:string;source:MediaMatchSource;candidateId:string};
export type MediaMatchCandidatePreview={lyrics:import("./localLyricMatch").LocalLyricPayload|null;cover:string};
export type MediaMatchHistory=Pick<MediaMatchTask,"id"|"state"|"createdAt"|"updatedAt"|"scope"> & {total:number;matched:number;failed:number;review:number;skipped:number};

export type MediaMatchTaskSnapshot={task:MediaMatchTask|null;draining:boolean;busy:boolean;history:MediaMatchHistory[]};
