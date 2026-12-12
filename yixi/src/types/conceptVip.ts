export type ConceptVipAccountView={userid:string;nickname:string;hasDeviceBinding:boolean;autoCheckinEnabled:boolean};
export type ConceptVipQrView={id:string;state:"waiting"|"confirming"|"expired"|"unknown"|"completed"|"cancelled";qrUrl?:string;expiresAt:number;nextPollAt:number;userid?:string;hasDeviceBinding?:boolean;syncResult?:ConceptVipRenewalResult};
export type ConceptVipVipView={state:"known";entries:{productType:string;active:boolean;endAt:number|null}[];checkedAt:number}|{state:"unknown";checkedAt:number};

export type ConceptContributionConsent={id:string;userid:string;consentText:string;expiresAt:number;updating?:boolean};
export type ConceptContributionResult={decision:string;credentialId?:string;submissionId?:string;revision?:number;enabled:boolean};

export type ConceptVipHistoryView={state:"known"|"unknown";month:string;records:{date:string;received:boolean}[];checkedAt:number};

export type ConceptVipSyncState={credentialId:string;revision:number;enabled:boolean;autoSync:boolean;refreshOwner:"client"|"server";loginMode:"client_login"|"server_login"|"unknown";revokeTicket?:string;pendingSync?:boolean;pendingConflict?:boolean};
export type ConceptVipRenewalResult="synced"|"unchanged"|"skipped"|"unconfirmed"|"conflict";

export type ConceptVipMonitorSettings={startup:boolean;daily:boolean;minute:number;notify:boolean;accounts:string[]};
export type ConceptVipMonitorData={settings:ConceptVipMonitorSettings;records:{uid:string;at:number;state:"checking"|"known"|"unknown"|"error";active?:number;trigger:"startup"|"daily"}[]};

export type ConceptVipReceiptView={day:string;state:"claimed"|"unclaimed"|"unknown"|"conflict";local:"none"|"pending"|"confirmed";checkedAt:number};
