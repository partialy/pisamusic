export type ConceptVipAccountView={userid:string;nickname:string;hasDeviceBinding:boolean;autoCheckinEnabled:boolean};
export type ConceptVipQrView={id:string;state:"waiting"|"confirming"|"expired"|"unknown"|"completed"|"cancelled";qrUrl?:string;expiresAt:number;nextPollAt:number;userid?:string;hasDeviceBinding?:boolean};
export type ConceptVipVipView={state:"known";entries:{productType:string;active:boolean;endAt:number|null}[];checkedAt:number}|{state:"unknown";checkedAt:number};
